package com.criczy.app.ads

import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Native ads, requested only when a slot asks. One request at a time per unit, shared by every slot waiting for it. An
 * ad whose slot went away before it arrived is kept for the unit's next slot instead of being thrown away. After "no
 * ad" the unit waits ([AdsPolicy.retryDelay]) before asking again. All calls on the main thread.
 */
class NativePool<T : Any>(
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val destroy: (T) -> Unit,
    private val load: suspend (AdUnit) -> T?,
) {
    private class Held<T>(val ad: T, val at: Long) {
        var seenAt = 0L
        /** Seen long enough ago to be replaced by a new ad; still shown until there is one. */
        var stale = false
    }

    private val bySlot = LinkedHashMap<String, Held<T>>()
    private val users = HashMap<String, Int>()
    private val spare = HashMap<AdUnit, Held<T>>()
    private val loading = HashMap<AdUnit, Deferred<Unit>>()
    private val failures = HashMap<AdUnit, Int>()
    private val retryAt = HashMap<AdUnit, Long>()

    private fun Held<T>.expired() = !AdsPolicy.fresh(AdFormat.NATIVE, at, now())
    private fun Held<T>.fresh() = !stale && !expired()

    /** The slot is on screen: its ad must not be destroyed. */
    fun hold(slot: String) {
        users[slot] = (users[slot] ?: 0) + 1
    }

    fun release(slot: String) {
        val left = (users[slot] ?: 0) - 1
        if (left > 0) users[slot] = left else users.remove(slot)
        trim()
    }

    /** The ad was counted as seen. */
    fun seen(ad: T) {
        bySlot.values.firstOrNull { it.ad == ad }?.let { if (it.seenAt == 0L) it.seenAt = now() }
    }

    /** The user came back to the slot: its ad, now marked for replacement if seen at least [refreshMs] ago (0: never). */
    fun onReturn(slot: String, refreshMs: Long): T? {
        val held = bySlot[slot]?.takeIf { !it.expired() } ?: return null
        if (refreshMs > 0 && held.seenAt > 0 && now() - held.seenAt >= refreshMs) held.stale = true
        return held.ad
    }

    /** The slot's ad: the one it has, one already loaded, or a new one. An expired ad on screen stays until replaced. */
    suspend fun acquire(unit: AdUnit, slot: String): T? {
        trim()
        while (true) {
            // Checked again after every wait: another caller for the same slot may have filled it.
            bySlot[slot]?.let { if (it.fresh()) return it.ad }
            spare.remove(unit)?.let { held ->
                if (held.fresh()) {
                    val old = bySlot.remove(slot)
                    bySlot[slot] = held
                    // Destroyed a moment later, once the new ad is on screen in its place.
                    if (old != null) scope.launch { delay(1_000); destroy(old.ad) }
                    trim()
                    return held.ad
                }
                destroy(held.ad)
            }
            if (now() < (retryAt[unit] ?: 0)) return bySlot[slot]?.ad
            (loading[unit] ?: request(unit)).await()
        }
    }

    private fun request(unit: AdUnit): Deferred<Unit> {
        // Runs in the app's scope: a slot scrolled away does not waste the request it started.
        val job = scope.async<Unit>(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val ad = load(unit)
            loading.remove(unit)
            if (ad != null) {
                failures.remove(unit)
                retryAt.remove(unit)
                spare.put(unit, Held(ad, now()))?.let { destroy(it.ad) }
            } else {
                val count = (failures[unit] ?: 0) + 1
                failures[unit] = count
                retryAt[unit] = now() + AdsPolicy.retryDelay(count)
            }
        }
        loading[unit] = job
        job.start()
        return job
    }

    /** How long a slot on screen should wait before asking again: until its ad expires, or the unit may retry. */
    fun recheckIn(unit: AdUnit, slot: String): Long {
        val held = bySlot[slot]?.takeIf { it.fresh() }
        val at = if (held != null) held.at + AdsPolicy.MAX_AGE_MS else retryAt[unit] ?: (now() + AdsPolicy.MIN_GAP_MS)
        return (at - now()).coerceAtLeast(1_000)
    }

    /** Destroys ads nobody is looking at once they expire, and all but the latest [MAX_IDLE]: native ads hold images. */
    private fun trim() {
        val idle = bySlot.keys.filter { it !in users }
        val expired = idle.filter { bySlot.getValue(it).expired() }
        val extra = (idle - expired.toSet()).dropLast(MAX_IDLE)
        (expired + extra).forEach { slot -> bySlot.remove(slot)?.let { destroy(it.ad) } }
    }

    private companion object {
        const val MAX_IDLE = 6
    }
}

enum class BannerPhase { LOADING, LOADED, EMPTY }

/**
 * One banner view, kept while its screen is away and used again by the next slot of the same unit and width, so a
 * loaded ad is not destroyed unseen. A new ad is requested only when the last one was seen and is at least a minute
 * old, has expired, or none came and the waiting time is over. (AdMob's own refresh, set per unit in its console, runs
 * as well while the banner is visible.) While two slots exist at once (a transition, a swipe between tabs), the newest
 * has the view, and the older gets it back if it stays. All calls on the main thread.
 */
class BannerHandle(
    val view: View,
    private val now: () -> Long,
    private val load: () -> Unit,
    private val pause: () -> Unit,
    private val resume: () -> Unit,
) {
    private val _phase = MutableStateFlow(BannerPhase.LOADING)
    val phase: StateFlow<BannerPhase> = _phase
    private val _owner = MutableStateFlow<Any?>(null)
    /** The slot that shows the view now. */
    val owner: StateFlow<Any?> = _owner

    private val slots = ArrayList<Any>()
    private var requested = false
    private var waiting = false
    private var loadedAt = 0L
    private var seen = false
    private var failures = 0
    private var retryAt = 0L

    fun attach(slot: Any) {
        slots += slot
        _owner.value = slot
        resume()
        if (!waiting && due()) {
            requested = true
            waiting = true
            if (_phase.value == BannerPhase.EMPTY) _phase.value = BannerPhase.LOADING
            load()
        }
    }

    /** For a slot left empty on screen: when to call [retry]. */
    fun retryIn(): Long = (if (waiting) AdsPolicy.MIN_GAP_MS else retryAt - now()).coerceAtLeast(1_000)

    /** Asks again for an empty slot still on screen. It stays empty meanwhile, so nothing on the page moves. */
    fun retry() {
        if (slots.isEmpty() || waiting || _phase.value != BannerPhase.EMPTY || !due()) return
        waiting = true
        load()
    }

    fun detach(slot: Any) {
        slots -= slot
        _owner.value = slots.lastOrNull()
        if (slots.isEmpty()) pause()
    }

    private fun due(): Boolean = when {
        !requested -> true
        now() < retryAt -> false
        _phase.value != BannerPhase.LOADED -> true
        !AdsPolicy.fresh(AdFormat.BANNER, loadedAt, now()) -> true
        else -> seen && now() - loadedAt >= AdsPolicy.MIN_GAP_MS
    }

    fun onLoaded() {
        waiting = false
        failures = 0
        retryAt = 0
        loadedAt = now()
        seen = false
        _phase.value = BannerPhase.LOADED
    }

    fun onSeen() {
        seen = true
    }

    /** No ad. One already showing stays on screen. */
    fun onFailed() {
        waiting = false
        failures++
        retryAt = now() + AdsPolicy.retryDelay(failures)
        if (_phase.value != BannerPhase.LOADED) _phase.value = BannerPhase.EMPTY
    }
}
