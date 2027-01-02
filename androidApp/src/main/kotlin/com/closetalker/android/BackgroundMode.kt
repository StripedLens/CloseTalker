package com.closetalker.android

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.core.content.edit

/** What the screens show about staying reachable while the app isn't open. */
data class BackgroundModeState(
    val supported: Boolean,
    val enabled: Boolean,
    val offerAnswered: Boolean,
    val notificationsOn: Boolean,
    val batteryUnrestricted: Boolean,
) {
    val showOffer: Boolean get() = supported && !enabled && !offerAnswered
}

/** The saved "Stay reachable in the background" choice. Off until the user turns it on. */
class BackgroundMode(private val context: Context) {
    private val prefs = context.getSharedPreferences("closetalker_background", Context.MODE_PRIVATE)

    val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    var enabled: Boolean
        get() = supported && prefs.getBoolean(KEY_ENABLED, false)
        set(value) = prefs.edit {
            putBoolean(KEY_ENABLED, value)
            putBoolean(KEY_OFFER_ANSWERED, true)
        }

    fun dismissOffer() = prefs.edit { putBoolean(KEY_OFFER_ANSWERED, true) }

    fun state(): BackgroundModeState = BackgroundModeState(
        supported = supported,
        enabled = enabled,
        offerAnswered = prefs.getBoolean(KEY_OFFER_ANSWERED, false),
        notificationsOn = AppNotifications.canShowMessages(context),
        batteryUnrestricted = context.getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(context.packageName),
    )

    private companion object {
        const val KEY_ENABLED = "enabled"
        const val KEY_OFFER_ANSWERED = "offer_answered"
    }
}
