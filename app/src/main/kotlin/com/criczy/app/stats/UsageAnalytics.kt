package com.criczy.app.stats

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics

/**
 * Google Analytics for Firebase. Off in the manifest until consent is settled, then on where the law asks for no
 * consent or the user gave it. Only its automatic events (first open, sessions, app version, country) are collected.
 */
object UsageAnalytics {
    /** Google's number in the IAB list of vendors. */
    private const val GOOGLE_VENDOR = 755

    /**
     * Whether Analytics may run. [consentSettled]: the consent SDK needs nothing more from the user. The rest is what it
     * stored, in the IAB TCF format: one character per purpose or vendor, `1` for consent. Where GDPR applies, the user
     * must have agreed, for Google, to storage on the device (purpose 1) and audience statistics (purpose 9).
     */
    fun allowed(consentSettled: Boolean, gdprApplies: Int, purposes: String?, vendors: String?): Boolean {
        fun String?.agreed(number: Int) = this?.getOrNull(number - 1) == '1'
        if (!consentSettled) return false
        return gdprApplies != 1 || (purposes.agreed(1) && purposes.agreed(9) && vendors.agreed(GOOGLE_VENDOR))
    }

    fun update(context: Context, consentSettled: Boolean) {
        // Builds without a Firebase client (debug, CI) have no app to report to.
        if (FirebaseApp.getApps(context).isEmpty()) return
        val tcf = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
        val gdpr = runCatching { tcf.getInt("IABTCF_gdprApplies", 0) }.getOrDefault(1)
        val allowed = allowed(consentSettled, gdpr, tcf.getString("IABTCF_PurposeConsents", null), tcf.getString("IABTCF_VendorConsents", null))
        FirebaseAnalytics.getInstance(context).setAnalyticsCollectionEnabled(allowed)
    }
}
