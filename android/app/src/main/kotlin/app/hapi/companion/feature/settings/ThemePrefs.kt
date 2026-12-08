package app.hapi.companion.feature.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.hapi.companion.ui.theme.ColorThemePreset
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Theme choice (web `ThemeMode` twin plus the Android-only Material You
 * switch). [OLED] is the pure-black variant — it implies dark and disables
 * dynamic color at the [app.hapi.companion.ui.theme.HapiTheme] call site.
 */
enum class ThemeMode(val storageKey: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    OLED("oled");

    companion object {
        /** Unknown/corrupt stored values degrade to [SYSTEM]. */
        fun fromStorageKey(raw: String?): ThemeMode =
            entries.firstOrNull { it.storageKey == raw } ?: SYSTEM
    }
}

/**
 * The persisted appearance choice, defaults = follow system + Material You.
 * [preset] is the web-parity color theme; the default keeps the built-in
 * schemes in charge.
 */
data class ThemeSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    /** Material You wallpaper color (effective only on API 31+, non-OLED, no preset). */
    val dynamicColor: Boolean = true,
    val preset: ColorThemePreset = ColorThemePreset.DEFAULT,
    /** Text-only multiplier on top of the system font scale (see [DisplayScale]). */
    val textScale: Float = 1f,
    /** Whole-UI multiplier (dp and text together), like Android's "display size". */
    val uiScale: Float = 1f,
    /** Session list + chat side by side when the window is wide (unfolded foldables, tablets). */
    val twoPane: Boolean = true,
    /** Agent status in the status bar / ColorOS 流体云 while agents run. */
    val liveStatus: Boolean = true,
)

/**
 * Allowed steps for the in-app scale sliders. Persisted values are snapped to
 * the nearest step, so a corrupt or out-of-range float can never blow up the
 * layout.
 */
object DisplayScale {
    val TEXT_STEPS: List<Float> = listOf(0.85f, 0.9f, 1f, 1.1f, 1.2f, 1.3f, 1.4f, 1.5f)
    val UI_STEPS: List<Float> = listOf(0.8f, 0.85f, 0.9f, 0.95f, 1f, 1.05f, 1.1f, 1.15f, 1.2f, 1.3f)

    fun snap(value: Float?, steps: List<Float>): Float {
        if (value == null || value.isNaN()) return 1f
        return steps.minBy { kotlin.math.abs(it - value) }
    }
}

/**
 * Appearance persistence over the app-wide `hapi_prefs` DataStore. Read at
 * `MainActivity.setContent` to drive `HapiTheme`, written by the settings
 * screen; unreadable prefs degrade to defaults (roster storage precedent).
 * The preset key is stored explicitly (including `"default"`) so "never
 * configured" and "deliberately back on default" persist identically —
 * the web client deletes its key instead, which DataStore keys cannot
 * express without conflating the two states.
 */
class ThemePrefs(private val dataStore: DataStore<Preferences>) {

    /** Current settings; emits again on every change. */
    val settings: Flow<ThemeSettings> = dataStore.data
        .catch { error -> if (error is IOException) emit(emptyPreferences()) else throw error }
        .map { prefs ->
            ThemeSettings(
                mode = ThemeMode.fromStorageKey(prefs[MODE_KEY]),
                dynamicColor = prefs[DYNAMIC_COLOR_KEY] ?: true,
                preset = ColorThemePreset.fromStorageKey(prefs[PRESET_KEY]),
                textScale = DisplayScale.snap(prefs[TEXT_SCALE_KEY], DisplayScale.TEXT_STEPS),
                uiScale = DisplayScale.snap(prefs[UI_SCALE_KEY], DisplayScale.UI_STEPS),
                twoPane = prefs[TWO_PANE_KEY] ?: true,
                liveStatus = prefs[LIVE_STATUS_KEY] ?: true,
            )
        }
        .distinctUntilChanged()

    suspend fun setMode(mode: ThemeMode) {
        dataStore.edit { it[MODE_KEY] = mode.storageKey }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        dataStore.edit { it[DYNAMIC_COLOR_KEY] = enabled }
    }

    suspend fun setPreset(preset: ColorThemePreset) {
        dataStore.edit { it[PRESET_KEY] = preset.storageKey }
    }

    suspend fun setTextScale(scale: Float) {
        dataStore.edit { it[TEXT_SCALE_KEY] = DisplayScale.snap(scale, DisplayScale.TEXT_STEPS) }
    }

    suspend fun setUiScale(scale: Float) {
        dataStore.edit { it[UI_SCALE_KEY] = DisplayScale.snap(scale, DisplayScale.UI_STEPS) }
    }

    suspend fun setTwoPane(enabled: Boolean) {
        dataStore.edit { it[TWO_PANE_KEY] = enabled }
    }

    suspend fun setLiveStatus(enabled: Boolean) {
        dataStore.edit { it[LIVE_STATUS_KEY] = enabled }
    }

    companion object {
        val MODE_KEY: Preferences.Key<String> = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR_KEY: Preferences.Key<Boolean> = booleanPreferencesKey("theme_dynamic_color")
        val PRESET_KEY: Preferences.Key<String> = stringPreferencesKey("theme_preset")
        val TEXT_SCALE_KEY: Preferences.Key<Float> = floatPreferencesKey("display_text_scale")
        val UI_SCALE_KEY: Preferences.Key<Float> = floatPreferencesKey("display_ui_scale")
        val TWO_PANE_KEY: Preferences.Key<Boolean> = booleanPreferencesKey("display_two_pane")
        val LIVE_STATUS_KEY: Preferences.Key<Boolean> = booleanPreferencesKey("live_agent_status")
    }
}
