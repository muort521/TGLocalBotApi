package com.muort.localbotapi.ui

import android.content.Context
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

data class AppearanceSettings(
    val scale: Float = 1f,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false
)

class AppearanceStore(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("local_bot_api_appearance", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppearanceSettings> = _settings

    fun setScale(scale: Float) {
        val normalized = scale.takeIf { it in SUPPORTED_SCALES } ?: 1f
        if (normalized == _settings.value.scale) return
        update(_settings.value.copy(scale = normalized))
    }

    fun setThemeMode(mode: ThemeMode) {
        if (mode == _settings.value.themeMode) return
        update(_settings.value.copy(themeMode = mode))
    }

    fun setDynamicColor(enabled: Boolean) {
        if (!supportsDynamicColor()) return
        if (enabled == _settings.value.dynamicColor) return
        update(_settings.value.copy(dynamicColor = enabled))
    }

    private fun update(next: AppearanceSettings) {
        _settings.value = next
        prefs.edit()
            .putFloat(KEY_SCALE, next.scale)
            .putString(KEY_THEME_MODE, next.themeMode.name)
            .putBoolean(KEY_DYNAMIC_COLOR, next.dynamicColor)
            .apply()
    }

    private fun load(): AppearanceSettings {
        val storedScale = prefs.getFloat(KEY_SCALE, 1f)
        val scale = if (storedScale in SUPPORTED_SCALES) {
            storedScale
        } else {
            SUPPORTED_SCALES.minByOrNull { kotlin.math.abs(it - storedScale) } ?: 1f
        }
        val rawMode = prefs.getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name).orEmpty()
        val legacyDynamic = rawMode == LEGACY_DYNAMIC
        val mode = if (legacyDynamic) {
            ThemeMode.SYSTEM
        } else {
            runCatching { ThemeMode.valueOf(rawMode) }.getOrDefault(ThemeMode.SYSTEM)
        }
        val dynamic = supportsDynamicColor() && (
            prefs.getBoolean(KEY_DYNAMIC_COLOR, false) || legacyDynamic
        )
        return AppearanceSettings(scale, mode, dynamic)
    }

    private fun supportsDynamicColor(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    companion object {
        val SUPPORTED_SCALES = listOf(0.85f, 1.0f, 1.15f)
        private const val KEY_SCALE = "ui_scale"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_DYNAMIC_COLOR = "dynamic_color"
        private const val LEGACY_DYNAMIC = "DYNAMIC"
    }
}
