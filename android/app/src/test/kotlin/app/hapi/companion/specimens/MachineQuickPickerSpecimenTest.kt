package app.hapi.companion.specimens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.hapi.companion.feature.sessions.MachineFilterUi
import app.hapi.companion.feature.sessions.MachineQuickPicker
import app.hapi.companion.ui.theme.HapiTheme
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The quick machine picker at phone width, collapsed and expanded. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "zh-rCN-w411dp-h500dp-xxhdpi")
class MachineQuickPickerSpecimenTest {
    @get:Rule val compose = createComposeRule()

    private val machines = listOf(
        MachineFilterUi("1", "4U 测试机", 121), MachineFilterUi("2", "MacBook Air（100.74.12.9）", 2),
        MachineFilterUi("3", "老 Mac", 105), MachineFilterUi("4", "hub 主机（botserver）", 238),
        MachineFilterUi("5", "DESKTOP-IC6IL0R", 4), MachineFilterUi("6", "SDT main 服务器", 178),
        MachineFilterUi("7", "SPR · spr.randow.cn", 5), MachineFilterUi("8", "OCI 甲骨文 ARM", 4),
        MachineFilterUi("9", "4U测试机2· 10.192.7.3", 10), MachineFilterUi("10", "Jetson SDR（.101）", 4),
        MachineFilterUi("11", "Jetson 无 SDR（.251）", 22), MachineFilterUi("12", "4U 演示机", 318),
        MachineFilterUi("13", "Lenovo", 1), MachineFilterUi("14", "GCP Oregon · DTC", 2),
    )

    private fun show() = compose.setContent {
        HapiTheme(darkTheme = false, dynamicColor = false) {
            Surface(Modifier.fillMaxSize()) {
                var active by remember { mutableStateOf<String?>("3") }
                Column { MachineQuickPicker(machines, active, { active = it }) }
            }
        }
    }

    @Test fun collapsed() {
        show(); compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/specimens/machine-picker-collapsed.png")
    }

    @Test fun expanded() {
        show(); compose.onNodeWithTag("machine-picker-expand").performClick(); compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/specimens/machine-picker-expanded.png")
    }
}
