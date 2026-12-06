package app.hapi.companion.feature.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import app.hapi.companion.ui.theme.ColorThemePreset
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/**
 * Theme/language pref round-trips against a real temp-file Preferences
 * DataStore (pure JVM), including the cold-start reload path and unknown-value
 * degradation.
 */
class ThemePrefsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun newScope(): CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun storeFile(name: String): File = File(tmp.root, "$name.preferences_pb")

    @Test
    fun `theme settings round-trip and survive a cold start`() = runTest {
        val file = storeFile("theme")

        val firstScope = newScope()
        try {
            val prefs = ThemePrefs(PreferenceDataStoreFactory.create(scope = firstScope) { file })
            assertEquals(ThemeSettings(ThemeMode.SYSTEM, dynamicColor = true), prefs.settings.first())

            prefs.setMode(ThemeMode.OLED)
            prefs.setDynamicColor(false)
            assertEquals(ThemeSettings(ThemeMode.OLED, dynamicColor = false), prefs.settings.first())
        } finally {
            firstScope.coroutineContext[Job]?.cancelAndJoin()
        }

        // "Second process": a fresh DataStore over the same file.
        val secondScope = newScope()
        try {
            val prefs = ThemePrefs(PreferenceDataStoreFactory.create(scope = secondScope) { file })
            assertEquals(ThemeSettings(ThemeMode.OLED, dynamicColor = false), prefs.settings.first())
        } finally {
            secondScope.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun `every theme mode round-trips through its storage key`() = runTest {
        val scope = newScope()
        try {
            val prefs = ThemePrefs(PreferenceDataStoreFactory.create(scope = scope) { storeFile("modes") })
            for (mode in ThemeMode.entries) {
                prefs.setMode(mode)
                assertEquals(mode, prefs.settings.first().mode)
            }
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun `unknown stored values degrade to defaults`() = runTest {
        val scope = newScope()
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { storeFile("junk") }
            dataStore.edit {
                it[ThemePrefs.MODE_KEY] = "amoled-ultra"
                it[LanguagePrefs.LANGUAGE_KEY] = "klingon"
                it[ThemePrefs.PRESET_KEY] = "windows-95"
            }
            assertEquals(ThemeMode.SYSTEM, ThemePrefs(dataStore).settings.first().mode)
            // Unknown language keys degrade to follow-system (B-M5a default).
            assertEquals(AppLanguage.SYSTEM, LanguagePrefs(dataStore).language.first())
            // Unknown preset ids degrade to the built-in schemes.
            assertEquals(
                ColorThemePreset.DEFAULT,
                ThemePrefs(dataStore).settings.first().preset,
            )
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun `color theme preset round-trips and survives a cold start`() = runTest {
        val file = storeFile("preset")

        val firstScope = newScope()
        try {
            val prefs = ThemePrefs(PreferenceDataStoreFactory.create(scope = firstScope) { file })
            prefs.setPreset(ColorThemePreset.NORD)
            assertEquals(
                ColorThemePreset.NORD,
                prefs.settings.first().preset,
            )
            // Switching back stores "default" explicitly: "never configured"
            // and "deliberately default" persist identically on Android,
            // where the key always carries a value.
            prefs.setPreset(ColorThemePreset.DEFAULT)
            assertEquals(
                ColorThemePreset.DEFAULT,
                prefs.settings.first().preset,
            )
            prefs.setPreset(ColorThemePreset.NORD)
        } finally {
            firstScope.coroutineContext[Job]?.cancelAndJoin()
        }

        val secondScope = newScope()
        try {
            val prefs = ThemePrefs(PreferenceDataStoreFactory.create(scope = secondScope) { file })
            assertEquals(
                ColorThemePreset.NORD,
                prefs.settings.first().preset,
            )
        } finally {
            secondScope.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun `display scales and two-pane round-trip and survive a cold start`() = runTest {
        val file = storeFile("display")

        val firstScope = newScope()
        try {
            val prefs = ThemePrefs(PreferenceDataStoreFactory.create(scope = firstScope) { file })
            val defaults = prefs.settings.first()
            assertEquals(1f, defaults.textScale)
            assertEquals(1f, defaults.uiScale)
            assertEquals(true, defaults.twoPane)

            prefs.setTextScale(1.3f)
            prefs.setUiScale(0.9f)
            prefs.setTwoPane(false)
        } finally {
            firstScope.coroutineContext[Job]?.cancelAndJoin()
        }

        val secondScope = newScope()
        try {
            val settings = ThemePrefs(PreferenceDataStoreFactory.create(scope = secondScope) { file }).settings.first()
            assertEquals(1.3f, settings.textScale)
            assertEquals(0.9f, settings.uiScale)
            assertEquals(false, settings.twoPane)
        } finally {
            secondScope.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun `out-of-range or corrupt scales snap to the nearest allowed step`() = runTest {
        val scope = newScope()
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { storeFile("scales") }
            dataStore.edit {
                it[ThemePrefs.TEXT_SCALE_KEY] = 9f
                it[ThemePrefs.UI_SCALE_KEY] = Float.NaN
            }
            val settings = ThemePrefs(dataStore).settings.first()
            assertEquals(DisplayScale.TEXT_STEPS.last(), settings.textScale)
            assertEquals(1f, settings.uiScale)
            assertEquals(1.1f, DisplayScale.snap(1.08f, DisplayScale.TEXT_STEPS))
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }

    @Test
    fun `language choice round-trips and coexists with theme keys`() = runTest {
        val scope = newScope()
        try {
            val dataStore = PreferenceDataStoreFactory.create(scope = scope) { storeFile("lang") }
            val language = LanguagePrefs(dataStore)
            val theme = ThemePrefs(dataStore)

            // Nothing stored yet: follow-system is the B-M5a default.
            assertEquals(AppLanguage.SYSTEM, language.language.first())
            language.setLanguage(AppLanguage.SIMPLIFIED_CHINESE)
            theme.setMode(ThemeMode.DARK)

            assertEquals(AppLanguage.SIMPLIFIED_CHINESE, language.language.first())
            assertEquals(ThemeMode.DARK, theme.settings.first().mode)
        } finally {
            scope.coroutineContext[Job]?.cancelAndJoin()
        }
    }
}
