package com.barelybooting.rip.device

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.NativeRip
import com.barelybooting.rip.data.PickedRipFile
import com.barelybooting.rip.data.RipFiles
import com.barelybooting.rip.data.RipFilesStore
import com.barelybooting.rip.ui.RIP_FILES_BUTTON_TAG
import com.barelybooting.rip.ui.RIP_FILES_IN_USE_TAG
import com.barelybooting.rip.ui.RIP_FILE_REMOVE_TAG
import com.barelybooting.rip.ui.RipFilesText
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * #6 on the device: an imported icon passes the native check, is listed, drawn, and gone after Remove. The file picker is
 * another app, so the test puts the file in the store the way the picker's result does. The icon is made here.
 */
class RipFilesDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val store = RipFilesStore(InstrumentationRegistry.getInstrumentation().targetContext)

    /** 8 x 8, all red (colour 4): width and height less one, then planes 3, 2, 1, 0 of each row, then two unused bytes. */
    private val red = byteArrayOf(7, 0, 7, 0) + ByteArray(32) { if (it % 4 == 1) -1 else 0 } + ByteArray(2)

    @Before
    fun start() {
        runBlocking { store.clear() }
        compose.awaitHome()
    }

    @After
    fun clean() = runBlocking { store.clear() }

    /** The top left pixel after a board asks for OWN. Without the file it is the corner of the "no such icon" box. */
    private fun corner(): Int {
        NativeRip.reset()
        NativeRip.feed("!|*|1I000000000OWN\r\n".toByteArray())
        return IntArray(640 * 400).also(NativeRip::snapshot)[641]
    }

    @Test
    fun anImportedIconIsDrawnListedAndRemoved() {
        val without = corner()
        val outcomes = runBlocking {
            store.add(sequenceOf(PickedRipFile("own.icn", red), PickedRipFile("CUT.ICN", red.copyOf(20)), PickedRipFile("OTHER.CHR", red)))
        }
        assertEquals(listOf(RipFiles.Result.ADDED, RipFiles.Result.DAMAGED, RipFiles.Result.UNKNOWN_FONT), outcomes.map { it.result })

        compose.onHomeNode(hasText("About and licenses")).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(RIP_FILES_IN_USE_TAG).fetchSemanticsNodes().isNotEmpty() }
        assertNotEquals(without, corner())
        compose.onNodeWithTag(RIP_FILES_BUTTON_TAG).performScrollTo().performClick()
        compose.awaitText("OWN.ICN")
        compose.onNodeWithTag(RIP_FILE_REMOVE_TAG).performClick()
        compose.awaitText(RipFilesText.EMPTY)
        compose.waitUntil(5_000) { corner() == without }

        compose.awaitText(RipFilesText.REMOVED)
        compose.onNodeWithText(RipFilesText.BACK).performScrollTo().performClick()
        compose.onNodeWithTag(RIP_FILES_BUTTON_TAG).performScrollTo().performClick()
        compose.awaitText(RipFilesText.EMPTY)
        compose.onNodeWithText(RipFilesText.REMOVED).assertDoesNotExist()
    }
}
