package com.criczy.app.stats

import android.content.Context
import android.util.Log
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue

/**
 * Adds one to `stats/installs` in Realtime Database the first time a new install is opened. Nothing about the phone or
 * the user is sent. People who had the app before this existed are not counted when they update (the owner enters their
 * number once, from Play Console). A reinstall counts again, and an install never opened is not counted.
 *
 * [add] adds one on the server and calls back with whether it was stored; until then every launch tries again.
 */
class InstallCounter(private val store: Store, private val isNewInstall: () -> Boolean, private val add: ((Boolean) -> Unit) -> Unit) {
    enum class State { UNKNOWN, PENDING, DONE }

    interface Store {
        var state: State
    }

    private var sending = false

    /** The app was opened by the user (not by a widget or a background check). */
    fun onOpened() {
        // Decided once: after an update, a new install that could not be counted yet would look like an old one.
        if (store.state == State.UNKNOWN) store.state = if (isNewInstall()) State.PENDING else State.DONE
        if (store.state != State.PENDING || sending) return
        sending = true
        add { stored ->
            sending = false
            if (stored) store.state = State.DONE
        }
    }

    companion object {
        const val PATH = "stats/installs"

        /** The real counter; does nothing in builds without Firebase (debug, CI). */
        fun firebase(context: Context) = InstallCounter(
            store = object : Store {
                // Not in the backup rules, so a restored phone counts as the new install it is.
                private val prefs = context.getSharedPreferences("criczy_stats", Context.MODE_PRIVATE)
                override var state: State
                    get() = State.entries.firstOrNull { it.name == prefs.getString("install", null) } ?: State.UNKNOWN
                    set(value) = prefs.edit().putString("install", value.name).apply()
            },
            isNewInstall = {
                val info = context.packageManager.getPackageInfo(context.packageName, 0)
                info.firstInstallTime == info.lastUpdateTime
            },
            add = { done ->
                try {
                    FirebaseDatabase.getInstance().getReference(PATH).setValue(ServerValue.increment(1)) { error, _ ->
                        if (error != null) Log.w("CriczyStats", "Install not counted: ${error.message}")
                        done(error == null)
                    }
                } catch (e: Exception) {
                    Log.i("CriczyStats", "No Firebase Realtime Database (${e.message}); install not counted")
                    done(false)
                }
            },
        )
    }
}
