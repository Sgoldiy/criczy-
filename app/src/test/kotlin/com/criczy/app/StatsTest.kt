package com.criczy.app

import com.criczy.app.stats.InstallCounter
import com.criczy.app.stats.InstallCounter.State
import com.criczy.app.stats.UsageAnalytics
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StatsTest {
    private class Phone(var fresh: Boolean) : InstallCounter.Store {
        override var state = State.UNKNOWN
        var total = 0
        var online = true
        val waiting = mutableListOf<(Boolean) -> Unit>()

        /** A new process: only [state] survives. */
        fun launch() = InstallCounter(this, { fresh }) { done -> if (online) { total++; done(true) } else waiting += done }.also { it.onOpened() }
    }

    @Test
    fun `a new install is counted once, however often it is opened or updated`() {
        val phone = Phone(fresh = true)
        repeat(3) { phone.launch() }
        phone.fresh = false
        phone.launch()
        assertEquals(1, phone.total)
    }

    @Test
    fun `someone who already had the app is not counted on updating`() {
        val phone = Phone(fresh = false)
        phone.launch()
        phone.fresh = true
        phone.launch()
        assertEquals(0, phone.total)
    }

    @Test
    fun `a new install offline is counted later, even after an update`() {
        val phone = Phone(fresh = true).apply { online = false }
        val app = phone.launch()
        app.onOpened()
        assertEquals(1, phone.waiting.size, "one try at a time")
        phone.waiting.single()(false)
        assertEquals(State.PENDING, phone.state)
        phone.online = true
        phone.fresh = false
        phone.launch()
        phone.launch()
        assertEquals(1, phone.total)
    }

    @Test
    fun `analytics runs only once consent is settled, and in Europe only if the user agreed`() {
        val google = "0".repeat(754) + "1"
        assertFalse(UsageAnalytics.allowed(consentSettled = false, gdprApplies = 0, purposes = null, vendors = null))
        assertTrue(UsageAnalytics.allowed(true, 0, null, null), "no GDPR")
        assertTrue(UsageAnalytics.allowed(true, 1, "1111111111", google))
        assertFalse(UsageAnalytics.allowed(true, 1, "0000000000", google), "refused")
        assertFalse(UsageAnalytics.allowed(true, 1, "1111111101", google), "no audience statistics")
        assertFalse(UsageAnalytics.allowed(true, 1, "1111111111", "0"), "not for Google")
        assertFalse(UsageAnalytics.allowed(true, 1, null, null), "nothing stored")
    }
}
