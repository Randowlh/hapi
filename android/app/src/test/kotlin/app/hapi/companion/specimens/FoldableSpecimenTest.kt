package app.hapi.companion.specimens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import app.hapi.companion.feature.settings.AppLanguage
import app.hapi.companion.feature.settings.HubInfoState
import app.hapi.companion.feature.settings.SettingsGeneralContent
import app.hapi.companion.feature.settings.ThemeSettings
import app.hapi.companion.ui.adaptive.ListDetailLayout
import app.hapi.companion.ui.adaptive.NoSessionSelectedPane
import app.hapi.companion.ui.adaptive.WindowLayout
import app.hapi.companion.ui.adaptive.listPaneWidth
import app.hapi.companion.ui.adaptive.rememberScaledDensity
import app.hapi.companion.ui.theme.HapiTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Foldable / display-scale specimens: the Settings → Display section and the
 * list/detail split at an unfolded inner-screen size (≈ 7.9" book foldable).
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldableSpecimenTest {
    @get:Rule val compose = createComposeRule()

    @Composable
    private fun Settings(theme: ThemeSettings) {
        SettingsGeneralContent(
            theme = theme,
            language = AppLanguage.SIMPLIFIED_CHINESE,
            hubUrl = "https://hub.example.com",
            hubInfo = HubInfoState.Loading,
            onSetThemeMode = {},
            onSetDynamicColor = {},
            onSetPreset = {},
            onSetLanguage = {},
            onRetryHubInfo = {},
            onBack = {},
        )
    }

    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h1400dp-xxhdpi")
    fun displaySettingsPhone() {
        compose.setContent {
            HapiTheme(darkTheme = false, dynamicColor = false) { Settings(ThemeSettings()) }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/specimens/foldable-settings-phone.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h1400dp-xxhdpi")
    fun displaySettingsLargeText() {
        val theme = ThemeSettings(textScale = 1.3f)
        compose.setContent {
            HapiTheme(darkTheme = true, dynamicColor = false) {
                CompositionLocalProvider(
                    LocalDensity provides rememberScaledDensity(theme.uiScale, theme.textScale),
                ) { Settings(theme) }
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/specimens/foldable-settings-text130.png")
    }

    @Composable
    private fun FakeList() {
        Column(Modifier.fillMaxSize()) {
            listOf("修复登录重定向", "折叠屏双栏布局", "升级 Gradle", "重构会话列表").forEach {
                Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(16.dp))
                HorizontalDivider()
            }
        }
    }

    @Composable
    private fun FakeChat() {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Text("聊天", style = MaterialTheme.typography.titleLarge)
            Text("帮我看看这个 PDF 和截图。", modifier = Modifier.padding(top = 16.dp))
        }
    }

    @Composable
    private fun FakePreview() {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            Column(Modifier.padding(16.dp)) {
                Text("预览：设计稿.pdf", style = MaterialTheme.typography.titleMedium)
            }
        }
    }

    private fun splitWithPreview(widthDp: Int) {
        compose.setContent {
            HapiTheme(darkTheme = false, dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    ListDetailLayout(
                        layout = WindowLayout(twoPane = true, listWidth = listPaneWidth(widthDp.dp), width = widthDp.dp),
                        list = { FakeList() },
                        preview = { FakePreview() },
                    ) { FakeChat() }
                }
            }
        }
        compose.waitForIdle()
    }

    /** Unfolded: the list slides away, chat and preview share the screen. */
    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w840dp-h900dp-xhdpi")
    fun unfoldedPreviewOpen() {
        splitWithPreview(840)
        captureScreenRoboImage("build/outputs/roborazzi/specimens/foldable-preview-open.png")
    }

    /** Tablet landscape: list, chat and preview all stay. */
    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w1280dp-h800dp-mdpi")
    fun tabletThreePane() {
        splitWithPreview(1280)
        captureScreenRoboImage("build/outputs/roborazzi/specimens/tablet-three-pane.png")
    }

    /** File card in a chat column: name on its own line once Preview joins Open / Save. */
    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w400dp-h300dp-xxhdpi")
    fun fileCardWithPreview() {
        val file = java.io.File.createTempFile("spec", ".pdf")
        fun block(name: String, mime: String) = app.hapi.protocol.chat.GeneratedImageBlock(
            id = name, localId = null, createdAt = 0, invokedAt = null,
            imageId = name, fileName = name, mimeType = mime, source = null, meta = null,
        )
        compose.setContent {
            HapiTheme(darkTheme = false, dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(
                        app.hapi.companion.feature.preview.LocalPreviewOpener provides
                            app.hapi.companion.feature.preview.PreviewOpener { },
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            app.hapi.companion.feature.chat.blocks.GeneratedFileActions(
                                file, block("设置页示例-第二版终稿.pdf", "application/pdf"),
                            )
                            androidx.compose.foundation.layout.Spacer(Modifier.padding(8.dp))
                            app.hapi.companion.feature.chat.blocks.GeneratedFileActions(
                                file, block("app-debug.apk", "application/vnd.android.package-archive"),
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/specimens/file-card-preview.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "zh-rCN-w720dp-h800dp-xhdpi")
    fun unfoldedTwoPane() {
        compose.setContent {
            HapiTheme(darkTheme = false, dynamicColor = false) {
                Surface(Modifier.fillMaxSize()) {
                    ListDetailLayout(
                        layout = WindowLayout(twoPane = true, listWidth = listPaneWidth(720.dp)),
                        list = {
                            Column(Modifier.fillMaxSize()) {
                                listOf("修复登录重定向", "折叠屏双栏布局", "升级 Gradle", "重构会话列表").forEach {
                                    Text(it, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(16.dp))
                                    HorizontalDivider()
                                }
                            }
                        },
                    ) { NoSessionSelectedPane() }
                }
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/specimens/foldable-two-pane.png")
    }
}
