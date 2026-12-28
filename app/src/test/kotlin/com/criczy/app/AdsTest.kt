package com.criczy.app

import android.app.Activity
import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.criczy.app.ads.AdsBackend
import com.criczy.app.ads.BannerAdSlot
import com.criczy.app.ads.BannerHandle
import com.criczy.app.ads.BannerPhase
import com.criczy.app.ads.NativePool
import com.criczy.app.ads.NoAds
import com.criczy.app.feature.match.FinishedMatchBreak
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollToNode
import com.criczy.app.ads.AdUnit
import com.criczy.app.ads.AdUnitConfig
import com.criczy.app.ads.AdsConfig
import com.criczy.app.ads.AdsHistory
import com.criczy.app.ads.AdsPolicy
import com.criczy.app.ads.AdsState
import com.criczy.app.ads.StickyScreen
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.onRoot
import com.criczy.app.ads.LocalAds
import com.criczy.app.ads.PreviewAds
import com.criczy.app.ads.parseAdsConfig
import com.criczy.app.navigation.CriczyNavHost
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The ad rules, the database configuration, and where ads sit (placeholders of the real size). */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class AdsTest {
    @get:Rule
    val compose = createComposeRule()

    private val hour = 3_600_000L
    private val day = 24 * hour
    private val utc = ZoneOffset.UTC
    private val installed = 1_800_000_000_000L
    private val interstitial = AdUnitConfig.defaults(AdUnit.INTERSTITIAL, "ca-app-pub-1/1", enabled = true)
    private val appOpen = AdUnitConfig.defaults(AdUnit.APP_OPEN, "ca-app-pub-1/2", enabled = true)

    @Before
    fun online() {
        FixtureServer.offline = false
    }

    // ---------------------------------------------------------------- rules

    @Test
    fun `native ads go after the first position, then every interval`() {
        val config = AdUnitConfig.defaults(AdUnit.NATIVE_HOME, "x", true)
        assertEquals(listOf(3, 11, 19), AdsPolicy.nativePositions(20, config))
        assertEquals(emptyList(), AdsPolicy.nativePositions(3, config), "a list of three has no ad")
        assertEquals(listOf(4, 10), AdsPolicy.nativePositions(12, AdUnitConfig.defaults(AdUnit.NATIVE_NEWS, "x", true)))
    }

    @Test
    fun `no interstitial in the first day, right after a link, too soon, or past the daily cap`() {
        val history = AdsHistory(firstOpen = installed)
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial, history, installed + 23 * hour, utc), "grace period")
        val later = installed + 3 * day
        assertTrue(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial, history, later, utc))
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial, history.copy(lastLinkOpen = later - 5 * 60_000), later, utc), "opened from a notification")
        var shown = AdsPolicy.recordShown(AdUnit.INTERSTITIAL, history, later, utc)
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial, shown, later + 3 * 60_000, utc), "four minutes apart")
        shown = AdsPolicy.recordShown(AdUnit.INTERSTITIAL, shown, later + 10 * 60_000, utc)
        shown = AdsPolicy.recordShown(AdUnit.INTERSTITIAL, shown, later + 20 * 60_000, utc)
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial, shown, later + 60 * 60_000, utc), "three a day")
        assertTrue(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial, shown, later + day, utc), "a new day")
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial, history.copy(adFreeUntil = later + hour), later, utc), "rewarded: ad free")
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial.copy(enabled = false), history, later, utc), "switched off")
    }

    @Test
    fun `app open ad only after a long time away, once a day, from the second week`() {
        val now = installed + 8 * day
        val away = AdsHistory(firstOpen = installed, lastBackground = now - 3 * hour)
        assertTrue(AdsPolicy.mayShowFullScreen(AdUnit.APP_OPEN, appOpen, away, now, utc))
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.APP_OPEN, appOpen, away.copy(lastBackground = now - 20 * 60_000), now, utc), "only twenty minutes away")
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.APP_OPEN, appOpen, away.copy(firstOpen = now - 3 * day), now, utc), "first week")
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.APP_OPEN, appOpen, AdsPolicy.recordShown(AdUnit.APP_OPEN, away, now - hour, utc), now, utc), "one a day")
    }

    @Test
    fun `ads are thrown away before Google stops counting them`() {
        assertTrue(AdsPolicy.fresh(com.criczy.app.ads.AdFormat.INTERSTITIAL, 0, 50 * 60_000))
        assertFalse(AdsPolicy.fresh(com.criczy.app.ads.AdFormat.INTERSTITIAL, 0, 56 * 60_000))
        assertTrue(AdsPolicy.fresh(com.criczy.app.ads.AdFormat.APP_OPEN, 0, 3 * hour))
    }

    // ---------------------------------------------------------------- what is requested, and when

    @Test
    fun `a unit with no ad waits longer each time before asking again`() {
        assertEquals(listOf(1L, 2, 4, 8, 15, 15), (1..6).map { AdsPolicy.retryDelay(it) / 60_000 })
    }

    /** A pool of numbered ads: [answers] says whether each request finds one. */
    private inner class Pool(scope: CoroutineScope, private val answers: (Int) -> Boolean = { true }) {
        var clock = 0L
        var requests = 0
        val destroyed = mutableListOf<Int>()
        val pool = NativePool<Int>(scope, { clock }, { destroyed += it }) {
            val n = ++requests
            delay(500)
            n.takeIf(answers)
        }
    }

    @Test
    fun `native slots share one request, and nothing is loaded that no slot asked for`() = runTest {
        val p = Pool(this)
        val hero = async { p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero") }
        val again = async { p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero") }
        assertEquals(1, hero.await())
        assertEquals(1, p.requests, "two callers, one request")
        assertEquals(1, again.await(), "the same slot gets the same ad")
        advanceUntilIdle()
        assertEquals(1, p.requests, "no spare is loaded")
        assertTrue(p.destroyed.isEmpty())
    }

    @Test
    fun `an ad whose slot scrolled away goes to the next slot`() = runTest {
        val p = Pool(this)
        val gone = launch { p.pool.acquire(AdUnit.NATIVE_HOME, "results-3") }
        testScheduler.advanceTimeBy(100)
        gone.cancel()
        advanceUntilIdle()
        assertEquals(1, p.pool.acquire(AdUnit.NATIVE_HOME, "results-11"))
        assertEquals(1, p.requests)
        assertTrue(p.destroyed.isEmpty())
    }

    @Test
    fun `an empty native slot is filled later, not left empty or asked for at once`() = runTest {
        val p = Pool(this) { it > 1 }
        assertEquals(null, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"))
        assertEquals(60_000, p.pool.recheckIn(AdUnit.NATIVE_HOME_HERO, "hero"))
        assertEquals(null, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"))
        assertEquals(1, p.requests, "still waiting")
        p.clock = 60_000
        assertEquals(2, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"))
    }

    @Test
    fun `an expired ad on screen is replaced, and ads off screen are destroyed`() = runTest {
        val p = Pool(this) { it != 2 }
        p.pool.hold("hero")
        assertEquals(1, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"))
        p.clock = AdsPolicy.MAX_AGE_MS
        assertEquals(1, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"), "no new ad yet: the old one stays on screen")
        assertTrue(p.destroyed.isEmpty())
        p.clock += 60_000
        assertEquals(3, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"))
        advanceUntilIdle()
        assertEquals(listOf(1), p.destroyed)
        p.pool.release("hero")
        p.clock += AdsPolicy.MAX_AGE_MS
        p.pool.hold("other")
        p.pool.release("other")
        assertEquals(listOf(1, 3), p.destroyed)
    }

    private class Banner(view: View) {
        var clock = 0L
        var requests = 0
        var paused = false
        val handle = BannerHandle(view, { clock }, { requests++ }, { paused = true }, { paused = false })
    }

    @Test
    fun `a banner is kept while away and asks again only once seen and a minute old`() {
        val b = Banner(View(ApplicationProvider.getApplicationContext()))
        b.handle.attach("a")
        b.handle.detach("a")
        assertTrue(b.paused)
        b.handle.onLoaded()
        b.clock = 5 * 60_000
        b.handle.attach("b")
        assertEquals(1, b.requests, "loaded after its slot left: shown in the next one")
        b.handle.onSeen()
        b.handle.detach("b")
        b.handle.attach("c")
        assertEquals(2, b.requests, "seen, and older than a minute")
        b.handle.onFailed()
        assertEquals(BannerPhase.LOADED, b.handle.phase.value, "the old ad stays")
        b.handle.detach("c")
        b.handle.attach("d")
        assertEquals(2, b.requests, "waiting after no ad")
        b.clock += 60_000
        b.handle.attach("e")
        assertEquals(3, b.requests)
        b.handle.detach("e")
        assertEquals("d", b.handle.owner.value, "a swipe called back: the first slot has it again")
    }

    @Test
    fun `an empty banner on screen asks again by itself after the wait`() {
        val b = Banner(View(ApplicationProvider.getApplicationContext()))
        b.handle.attach("a")
        b.handle.onFailed()
        assertEquals(60_000, b.handle.retryIn())
        b.handle.retry()
        assertEquals(1, b.requests, "too soon")
        b.clock = 60_000
        b.handle.retry()
        b.handle.retry()
        assertEquals(2, b.requests, "one request at a time")
        assertEquals(BannerPhase.EMPTY, b.handle.phase.value, "no space taken while asking again")
        b.handle.onFailed()
        assertEquals(120_000, b.handle.retryIn())
        b.clock += 120_000
        b.handle.detach("a")
        b.handle.retry()
        assertEquals(2, b.requests, "off screen: nothing")
    }

    @Test
    fun `an empty banner slot retries while it is composed`() {
        val b = Banner(View(ApplicationProvider.getApplicationContext()))
        val ads = object : AdsBackend by NoAds {
            override val state = PreviewAds.state
            override fun banner(context: Context, unit: AdUnit, widthDp: Int) = b.handle
        }
        compose.setCriczyContent { CompositionLocalProvider(LocalAds provides ads) { BannerAdSlot(AdUnit.BANNER_STICKY, label = false) } }
        compose.waitForIdle()
        compose.runOnIdle { b.handle.onFailed(); b.clock = 60_000 }
        compose.mainClock.advanceTimeBy(61_000)
        compose.waitForIdle()
        assertEquals(2, b.requests)
    }

    @Test
    fun `coming back to the hero shows its ad at once and replaces one seen five minutes ago`() = runTest {
        val p = Pool(this) { it != 2 }
        val five = 5 * 60_000L
        p.pool.hold("hero")
        val first = p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero")!!
        p.clock = five
        assertEquals(first, p.pool.onReturn("hero", five))
        assertEquals(first, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"), "never seen: kept")
        p.pool.seen(first)
        p.clock += five - 1
        p.pool.onReturn("hero", five)
        p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero")
        assertEquals(1, p.requests, "seen less than five minutes ago")
        p.clock += 1
        assertEquals(first, p.pool.onReturn("hero", five), "shown while the new one loads")
        assertEquals(first, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"), "no new ad: the old one stays")
        assertEquals(60_000, p.pool.recheckIn(AdUnit.NATIVE_HOME_HERO, "hero"))
        p.clock += 60_000
        assertEquals(3, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"))
        assertEquals(3, p.requests)
        p.pool.seen(3)
        p.clock += 2 * five
        p.pool.onReturn("hero", 0)
        assertEquals(3, p.pool.acquire(AdUnit.NATIVE_HOME_HERO, "hero"), "0: only when it expires")
    }

    @Test
    fun `full-screen ads of different units keep their distance`() {
        val now = installed + 9 * day
        val away = AdsHistory(firstOpen = installed, lastBackground = now - 3 * hour)
        for (other in listOf(AdUnit.APP_OPEN, AdUnit.REWARDED)) {
            val shown = AdsPolicy.recordShown(other, away, now, utc)
            assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial, shown, now + 3 * 60_000, utc), "right after $other")
            assertTrue(AdsPolicy.mayShowFullScreen(AdUnit.INTERSTITIAL, interstitial, shown, now + 4 * 60_000, utc))
        }
        val shown = AdsPolicy.recordShown(AdUnit.INTERSTITIAL, away, now - 60_000, utc)
        assertFalse(AdsPolicy.mayShowFullScreen(AdUnit.APP_OPEN, appOpen, shown, now, utc))
    }

    /** Real banner slots around a plain view. */
    @Test
    fun `one banner view moves between slots`() {
        val view = View(ApplicationProvider.getApplicationContext())
        val b = Banner(view)
        b.handle.onLoaded()
        val ads = object : AdsBackend by NoAds {
            override val state = PreviewAds.state
            override fun banner(context: Context, unit: AdUnit, widthDp: Int) = b.handle
        }
        var second by mutableStateOf(false)
        compose.setCriczyContent {
            CompositionLocalProvider(LocalAds provides ads) {
                Column {
                    BannerAdSlot(AdUnit.BANNER_BROWSE)
                    if (second) BannerAdSlot(AdUnit.BANNER_BROWSE)
                }
            }
        }
        compose.waitForIdle()
        val first = view.parent
        assertTrue(first != null)
        second = true
        compose.waitForIdle()
        assertTrue(view.parent != null && view.parent !== first, "the newest slot has it")
        second = false
        compose.waitForIdle()
        assertTrue(view.parent === first, "and gives it back")
    }

    @Test
    fun `the interstitial's moment comes on going back from a finished match, not on moving on`() {
        var breaks = 0
        val ads = object : AdsBackend by NoAds {
            override fun onNaturalBreak(activity: Activity) { breaks++ }
        }
        lateinit var nav: NavHostController
        compose.setCriczyContent {
            nav = rememberNavController()
            CompositionLocalProvider(LocalAds provides ads) {
                NavHost(nav, "home") {
                    composable("home") { Text("home") }
                    composable("match") { FinishedMatchBreak(finished = true); Text("match") }
                    composable("player") { Text("player") }
                }
            }
        }
        compose.runOnIdle { nav.navigate("match") }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate("player") }
        compose.waitForIdle()
        assertEquals(0, breaks, "moving on to a player")
        compose.runOnIdle { nav.popBackStack() }
        compose.waitForIdle()
        assertEquals(0, breaks, "back on the match")
        compose.runOnIdle { nav.popBackStack() }
        compose.waitForIdle()
        assertEquals(1, breaks)
    }

    // ---------------------------------------------------------------- configuration from the database

    private val database: Map<String, Any?> = mapOf(
        "enabled" to true,
        "test_device_ids" to listOf("33BE2250B43518CCDA7DE426D04EE231"),
        "native_home" to mapOf("enabled" to true, "unit_id" to "ca-app-pub-1111/2222", "first_position" to 2L, "interval" to 6L),
        "interstitial" to mapOf("enabled" to true, "unit_id" to "ca-app-pub-1111/3333", "daily_cap" to 2L, "min_interval_minutes" to "five"),
        "banner_match" to mapOf("enabled" to true, "unit_id" to ""),
        "app_open" to mapOf("enabled" to false, "unit_id" to "ca-app-pub-1111/4444"),
    )

    @Test
    fun `each unit is read from its own object, with defaults for anything missing or wrong`() {
        val config = parseAdsConfig(database, debug = false)
        assertTrue(config.enabled)
        assertEquals(listOf("33BE2250B43518CCDA7DE426D04EE231"), config.testDeviceIds)
        assertEquals("ca-app-pub-1111/2222", config.unit(AdUnit.NATIVE_HOME).unitId)
        assertEquals(listOf(2, 8), AdsPolicy.nativePositions(10, config.unit(AdUnit.NATIVE_HOME)))
        assertEquals(2, config.unit(AdUnit.INTERSTITIAL).dailyCap)
        assertEquals(4, config.unit(AdUnit.INTERSTITIAL).minIntervalMinutes, "not a number: default")
        assertFalse(config.usable(AdUnit.BANNER_MATCH), "no unit id: off")
        assertFalse(config.usable(AdUnit.APP_OPEN), "switched off")
        assertFalse(config.usable(AdUnit.REWARDED), "missing: off")
        assertFalse(parseAdsConfig(database + ("enabled" to false), debug = false).usable(AdUnit.NATIVE_HOME), "master switch")
        assertEquals(AdsConfig.Off, parseAdsConfig(null, debug = false), "nothing read: no ads")
    }

    @Test
    fun `the sticky banner shows only on the screens the database lists`() {
        val all = parseAdsConfig(database + ("banner_sticky" to mapOf("enabled" to true, "unit_id" to "ca-app-pub-1111/5555")), debug = false)
        assertEquals(StickyScreen.all, all.unit(AdUnit.BANNER_STICKY).screens, "no list: all five")
        val some = parseAdsConfig(
            database + ("banner_sticky" to mapOf("enabled" to true, "unit_id" to "ca-app-pub-1111/5555", "screens" to listOf("Home", " news "))),
            debug = false,
        )
        val state = AdsState(ready = true, config = some)
        assertTrue(state.showsSticky(StickyScreen.HOME))
        assertTrue(state.showsSticky(StickyScreen.NEWS))
        assertFalse(state.showsSticky(StickyScreen.MORE))
        assertFalse(state.copy(adFreeUntil = Long.MAX_VALUE).showsSticky(StickyScreen.HOME), "rewarded: no banners")
    }

    @Test
    fun `debug builds always use Google's test units`() {
        val config = parseAdsConfig(database, debug = true)
        assertEquals(AdUnit.NATIVE_HOME.testId, config.unit(AdUnit.NATIVE_HOME).unitId)
        assertTrue(config.usable(AdUnit.REWARDED), "missing unit in debug: on, with the test id")
        assertTrue(parseAdsConfig(null, debug = true).usable(AdUnit.INTERSTITIAL))
    }

    // ---------------------------------------------------------------- placements

    private fun launch() = compose.setCriczyContent { CompositionLocalProvider(LocalAds provides PreviewAds) { CriczyNavHost() } }

    @Test
    fun `native ads sit between results, never on the live tab`() {
        launch()
        compose.awaitText("Afghanistan Men")
        assertTrue(compose.onAllNodesWithText("Native ad", substring = true).fetchSemanticsNodes().isEmpty(), "live tab")
        compose.onNodeWithText("Results").performClick()
        compose.awaitText("Melbourne Stars Women win by 6 runs")
        // Below the hero ad, the first list ad is under the fold.
        compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Native ad · native_home"))
        compose.screenshot("ads/home-results-native")
    }

    @Test
    fun `matches opens on the hero ad with no top bar, which returns as the ad scrolls away`() {
        launch()
        compose.awaitText("Afghanistan Men")
        compose.awaitText("Native video ad · native_home_hero")
        compose.awaitText("Banner ad · banner_sticky")
        compose.screenshot("ads/home-hero")
        compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.75f, endY = bottom * 0.25f) }
        compose.waitForIdle()
        compose.screenshot("ads/home-hero-scrolled")
        compose.onRoot().performTouchInput { swipeDown(startY = bottom * 0.3f, endY = bottom * 0.9f) }
        compose.waitForIdle()
        compose.screenshot("ads/home-hero-back")
    }

    @Test
    fun `an opened shot replay has a banner under it, and a finished summary a native card`() {
        launch()
        compose.awaitText("Afghanistan Men")
        compose.onNodeWithText("Results").performClick()
        compose.awaitText("Melbourne Stars Women win by 6 runs")
        compose.onAllNodesWithText("Melbourne Stars Women win by 6 runs").onFirst().performClick()
        compose.awaitText("Scorecard")
        compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Native ad · native_match"))
        compose.screenshot("ads/match-summary-native")
        compose.onNodeWithText("Commentary").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("See shot · WICKET").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(compose.onAllNodesWithText("Banner ad · banner_replay").fetchSemanticsNodes().isEmpty(), "closed replay: no banner")
        compose.onNodeWithText("See shot · WICKET").performClick()
        compose.awaitText("Banner ad · banner_replay")
        compose.screenshot("ads/match-replay-banner")
    }

    @Test
    fun `a finished match has a banner at the end of its scorecard`() {
        launch()
        compose.awaitText("Afghanistan Men")
        compose.onNodeWithText("Results").performClick()
        compose.awaitText("Melbourne Stars Women win by 6 runs")
        compose.onAllNodesWithText("Melbourne Stars Women win by 6 runs").onFirst().performClick()
        compose.awaitText("Scorecard")
        compose.onNodeWithText("Scorecard").performClick()
        compose.awaitText("Amy Jones")
        compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Banner ad", substring = true))
        compose.screenshot("ads/match-scorecard-banner")
    }

    @Test
    fun `a live match has no scorecard banner`() {
        launch()
        compose.awaitText("Afghanistan Men")
        compose.onAllNodesWithText("Afghanistan Men").onFirst().performClick()
        compose.awaitText("Target")
        compose.onNodeWithText("Scorecard").performClick()
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("ad ·", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun `series, news and more`() {
        launch()
        compose.awaitText("Afghanistan Men")
        compose.onAllNodesWithText("Series").onFirst().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("COMING UP", substring = true).fetchSemanticsNodes().isNotEmpty() }
        // The sticky banner replaces the one that ended the list.
        compose.awaitText("Banner ad · banner_sticky")
        assertTrue(compose.onAllNodesWithText("Banner ad · banner_browse").fetchSemanticsNodes().isEmpty())
        compose.screenshot("ads/series-banner")
        compose.onAllNodesWithText("News").onFirst().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("VIDEOS").fetchSemanticsNodes().isNotEmpty() }
        // The news list is the outer scrolling container; the videos row inside it scrolls too.
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(hasText("Native ad · native_news"))
        compose.screenshot("ads/news-native")
        compose.onAllNodesWithText("More").onFirst().performClick()
        compose.onNodeWithText("Hide ads for 24 hours").performScrollTo()
        compose.screenshot("ads/more-rewarded")
        compose.onAllNodesWithText("Favourites").onFirst().performClick()
        compose.awaitText("Banner ad · banner_sticky")
        compose.onNodeWithText("Community").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Banner ad · banner_sticky").fetchSemanticsNodes().isEmpty() }
    }
}
