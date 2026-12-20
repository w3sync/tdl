package com.tdl.android.data

import android.content.Context
import com.tdl.android.model.UiPreferences

class PreferencesStore(context: Context) {
    private val prefs = context.getSharedPreferences("tdl_ui_prefs", Context.MODE_PRIVATE)

    fun load(): UiPreferences = UiPreferences(
        themeMode = prefs.getString("theme_mode", "system") ?: "system",
        dynamicColor = prefs.getBoolean("dynamic_color", true),
        autoStartService = prefs.getBoolean("auto_start_service", true),
        autoDownloadClipboard = prefs.getBoolean("auto_download_clipboard", false),
        wifiOnly = prefs.getBoolean("wifi_only", false),
        showNotifications = prefs.getBoolean("show_notifications", true)
    )

    fun save(value: UiPreferences) {
        prefs.edit()
            .putString("theme_mode", value.themeMode)
            .putBoolean("dynamic_color", value.dynamicColor)
            .putBoolean("auto_start_service", value.autoStartService)
            .putBoolean("auto_download_clipboard", value.autoDownloadClipboard)
            .putBoolean("wifi_only", value.wifiOnly)
            .putBoolean("show_notifications", value.showNotifications)
            .apply()
    }
}
