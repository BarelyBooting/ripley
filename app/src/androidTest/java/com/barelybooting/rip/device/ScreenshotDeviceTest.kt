package com.barelybooting.rip.device

import android.app.UiAutomation
import android.graphics.Bitmap
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.data.BbsProfileStore
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.session.GraphicsMode
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Screenshots for the UX report, not a check. Runs only with `-e screenshots 1`. Seeds three example profiles
 * (example.org hosts only), then captures home and the offline demo in portrait and landscape to
 * files/ux-shots/ (pull with `adb exec-out run-as com.barelybooting.rip cat files/ux-shots/<name>.png`).
 */
class ScreenshotDeviceTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val ui: UiAutomation get() = InstrumentationRegistry.getInstrumentation().uiAutomation

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(1_500)
        val bmp = ui.takeScreenshot() ?: return
        val dir = File(appContext.filesDir, "ux-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        log("screenshot $name ${bmp.width}x${bmp.height}")
    }

    private fun rotate(r: Int) {
        ui.setRotation(r)
        Thread.sleep(2_500)
        compose.waitForIdle()
    }

    @Test
    fun captureHomeAndTerminal() {
        assumeTrue("screenshots not requested", InstrumentationRegistry.getArguments().getString("screenshots") == "1")
        runBlocking {
            BbsProfileStore(appContext).update {
                listOf(
                    SavedBbs("s1", "Example RIP board", "rip.example.org", 22, true, GraphicsMode.RIP_154,
                        sshUser = "guest", bbsHandle = "Sysop Fan", favourite = true),
                    SavedBbs("s2", "Example ANSI board", "ansi.example.org", 2323, false, GraphicsMode.ANSI_ONLY,
                        lastConnectedMs = System.currentTimeMillis() - 3_600_000),
                    SavedBbs("s3", "", "new.example.net", 22, true, GraphicsMode.RIP_20, sshUser = "new"),
                )
            }
        }
        try {
            rotate(UiAutomation.ROTATION_FREEZE_0)
            compose.awaitHome() // 0.9.1: accepts the terms on a fresh install.
            compose.awaitText("Example RIP board")
            shot("home-portrait")
            rotate(UiAutomation.ROTATION_FREEZE_90)
            shot("home-landscape")
            rotate(UiAutomation.ROTATION_FREEZE_0)
            compose.onHomeNode(hasText("Offline graphics demo")).performClick()
            compose.awaitText("Offline demo", substring = true)
            shot("terminal-portrait")
            rotate(UiAutomation.ROTATION_FREEZE_90)
            shot("terminal-landscape")
            compose.onNodeWithText("Hide controls ›").performClick()
            shot("terminal-landscape-fullscreen")
        } finally {
            ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }

    /**
     * 0.9.0 public screenshots: home in light and dark, the Add BBS form with Advanced open, and the unknown-key
     * dialog against the local lab BBS (its throwaway test key, never a real board's). Synthetic data only.
     * Runs only with `-e screenshots 1`; the host-key shot also needs the lab (python tools/lab/lab.py).
     */
    @Test
    fun captureThemesFormAndHostKeyDialog() {
        assumeTrue("screenshots not requested", InstrumentationRegistry.getArguments().getString("screenshots") == "1")
        runBlocking {
            BbsProfileStore(appContext).update {
                listOf(
                    SavedBbs("s1", "Example RIP board", "rip.example.org", 22, true, GraphicsMode.RIP_154,
                        sshUser = "guest", favourite = true),
                    SavedBbs("s2", "Example ANSI board", "ansi.example.org", 2323, false, GraphicsMode.ANSI_ONLY),
                )
            }
        }
        fun night(on: Boolean) {
            shellOut("cmd uimode night " + if (on) "yes" else "no")
            Thread.sleep(2_500)
            compose.waitForIdle()
        }
        try {
            ui.setRotation(UiAutomation.ROTATION_FREEZE_0)
            night(false)
            compose.awaitHome() // 0.9.1: accepts the terms on a fresh install.
            compose.awaitText("Example RIP board")
            shot("home-light")
            night(true)
            compose.awaitText("Example RIP board")
            shot("home-dark")
            compose.openAddBbs()
            shot("add-bbs-dark")
            compose.onNodeWithTag(com.barelybooting.rip.ui.ADVANCED_TAG).performScrollTo().performClick()
            shot("add-bbs-advanced-dark")
            compose.fillConnectForm(com.barelybooting.rip.device.lab.LabArgs.host,
                com.barelybooting.rip.device.lab.LabArgs.sshPort, "guest", "")
            compose.pressConnect()
            compose.awaitText("Verify SSH server identity", timeoutMs = 30_000)
            shot("hostkey-unknown-dark")
            compose.onNodeWithText("Reject").performClick()
        } finally {
            night(false)
            ui.setRotation(UiAutomation.ROTATION_UNFREEZE)
        }
    }
}
