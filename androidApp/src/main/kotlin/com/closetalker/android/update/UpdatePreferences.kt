package com.closetalker.android.update

import android.content.Context
import android.content.SharedPreferences

/**
 * Persistence abstraction for update check throttling and dismissed release tags.
 */
interface UpdatePreferenceStore {
    fun getLastAutoCheckEpochMs(): Long
    fun setLastAutoCheckEpochMs(epochMs: Long)
    fun getDismissedTag(): String?
    fun setDismissedTag(tag: String?)
}

class SharedPreferencesUpdateStore(context: Context) : UpdatePreferenceStore {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_FILE_NAME,
        Context.MODE_PRIVATE,
    )

    override fun getLastAutoCheckEpochMs(): Long = prefs.getLong(PREF_LAST_AUTO_CHECK_MS, 0L)

    override fun setLastAutoCheckEpochMs(epochMs: Long) {
        prefs.edit().putLong(PREF_LAST_AUTO_CHECK_MS, epochMs).apply()
    }

    override fun getDismissedTag(): String? = prefs.getString(PREF_DISMISSED_TAG, null)

    override fun setDismissedTag(tag: String?) {
        prefs.edit().putString(PREF_DISMISSED_TAG, tag).apply()
    }

    companion object {
        private const val PREFS_FILE_NAME = "closetalker_app_updates"
        private const val PREF_LAST_AUTO_CHECK_MS = "last_auto_check_ms"
        private const val PREF_DISMISSED_TAG = "dismissed_release_tag"
    }
}

/**
 * Enforces the 24-hour background auto-check window and tracks dismissed release versions.
 */
class UpdateCheckThrottle(
    private val store: UpdatePreferenceStore,
    private val intervalMs: Long = DEFAULT_AUTO_CHECK_INTERVAL_MS,
) {
    fun shouldAutoCheck(nowEpochMs: Long): Boolean {
        val lastCheck = store.getLastAutoCheckEpochMs()
        if (lastCheck <= 0L) return true
        // Guard against clock jumping backwards so updates don't stall indefinitely.
        if (nowEpochMs < lastCheck) return true
        return (nowEpochMs - lastCheck) >= intervalMs
    }

    fun recordAutoCheck(nowEpochMs: Long) {
        store.setLastAutoCheckEpochMs(nowEpochMs)
    }

    fun shouldPromptForRelease(tagName: String): Boolean {
        val dismissed = store.getDismissedTag()
        return dismissed == null || !dismissed.equals(tagName, ignoreCase = true)
    }

    fun dismissRelease(tagName: String) {
        store.setDismissedTag(tagName)
    }

    companion object {
        const val DEFAULT_AUTO_CHECK_INTERVAL_MS: Long = 24L * 60L * 60L * 1000L
    }
}
