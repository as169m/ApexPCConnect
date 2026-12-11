package com.example.core.database

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ApexThemePreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.apexDataStore by preferencesDataStore(name = "apex_connect_prefs")

data class ApexUserPreferences(
    val themePreset: ApexThemePreset = ApexThemePreset.CYBER_BLUE,
    val discoverableOnLan: Boolean = true,
    val emergencyStopActive: Boolean = false,
    val wifiOnlyTransfers: Boolean = true,
    val clipboardHistoryEnabled: Boolean = true,
    val autoRedactSensitiveClipboard: Boolean = true,
    val notificationMirrorEnabled: Boolean = false,
    val onboardingCompleted: Boolean = false,
    val conflictPolicy: String = "ASK"
)

class ApexPreferencesStore(private val context: Context) {
    private object Keys {
        val THEME_ID = stringPreferencesKey("theme_id")
        val DISCOVERABLE = booleanPreferencesKey("discoverable_on_lan")
        val EMERGENCY_STOP = booleanPreferencesKey("emergency_stop_active")
        val WIFI_ONLY = booleanPreferencesKey("wifi_only_transfers")
        val CLIPBOARD_HISTORY = booleanPreferencesKey("clipboard_history_enabled")
        val AUTO_REDACT = booleanPreferencesKey("auto_redact_clipboard")
        val NOTIFICATION_MIRROR = booleanPreferencesKey("notification_mirror_enabled")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_completed")
        val CONFLICT_POLICY = stringPreferencesKey("conflict_policy")
    }

    val preferences: Flow<ApexUserPreferences> = context.apexDataStore.data.map { prefs ->
        ApexUserPreferences(
            themePreset = ApexThemePreset.fromId(prefs[Keys.THEME_ID]),
            discoverableOnLan = prefs[Keys.DISCOVERABLE] ?: true,
            emergencyStopActive = prefs[Keys.EMERGENCY_STOP] ?: false,
            wifiOnlyTransfers = prefs[Keys.WIFI_ONLY] ?: true,
            clipboardHistoryEnabled = prefs[Keys.CLIPBOARD_HISTORY] ?: true,
            autoRedactSensitiveClipboard = prefs[Keys.AUTO_REDACT] ?: true,
            notificationMirrorEnabled = prefs[Keys.NOTIFICATION_MIRROR] ?: false,
            onboardingCompleted = prefs[Keys.ONBOARDING_DONE] ?: false,
            conflictPolicy = prefs[Keys.CONFLICT_POLICY] ?: "ASK"
        )
    }

    suspend fun setTheme(preset: ApexThemePreset) {
        context.apexDataStore.edit { it[Keys.THEME_ID] = preset.id }
    }

    suspend fun setDiscoverable(enabled: Boolean) {
        context.apexDataStore.edit { it[Keys.DISCOVERABLE] = enabled }
    }

    suspend fun setEmergencyStop(active: Boolean) {
        context.apexDataStore.edit { it[Keys.EMERGENCY_STOP] = active }
    }

    suspend fun setWifiOnlyTransfers(enabled: Boolean) {
        context.apexDataStore.edit { it[Keys.WIFI_ONLY] = enabled }
    }

    suspend fun setClipboardHistoryEnabled(enabled: Boolean) {
        context.apexDataStore.edit { it[Keys.CLIPBOARD_HISTORY] = enabled }
    }

    suspend fun setAutoRedactClipboard(enabled: Boolean) {
        context.apexDataStore.edit { it[Keys.AUTO_REDACT] = enabled }
    }

    suspend fun setNotificationMirrorEnabled(enabled: Boolean) {
        context.apexDataStore.edit { it[Keys.NOTIFICATION_MIRROR] = enabled }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.apexDataStore.edit { it[Keys.ONBOARDING_DONE] = completed }
    }

    suspend fun setConflictPolicy(policy: String) {
        context.apexDataStore.edit { it[Keys.CONFLICT_POLICY] = policy }
    }
}
