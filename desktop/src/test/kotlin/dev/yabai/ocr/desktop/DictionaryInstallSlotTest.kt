package dev.yabai.ocr.desktop

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R71: «Reinstallar» on a second dictionary used to start while the first was still downloading.
 *
 * The card being installed was disabled, but every other card kept its button, so a second press
 * started a second install in its own coroutine — two progress bars on the window's single bar and
 * two writers in the dictionary folder. The window has one install slot, and that is what the gate
 * says; a Compose window is not drawn in these tests, so the wiring is read from the source, the
 * same way [SettingsTabsTest] guards the settings tabs.
 */
class DictionaryInstallSlotTest {

    private val source: String by lazy { sourceFile("DictionaryManagerWindow.kt").readText() }

    @Test
    fun `only one install runs at a time`() {
        assertTrue("no install is running, so a card may start", installSlotFree(null))
        assertFalse(
            "a card started an install while another download was still running",
            installSlotFree("surusura-ja.yabai"),
        )
    }

    @Test
    fun `every reinstall button asks the install slot`() {
        assertEquals(
            "the reinstall button decides on its own again",
            1,
            Regex("""enabled = installSlotFree\(updatingId\)""").findAll(source).count(),
        )
        assertFalse(
            "the per-card rule is back: only the dictionary being installed is disabled",
            source.contains("enabled = !isUpdating"),
        )
    }

    private fun sourceFile(name: String): File =
        sequenceOf(
            File("src/main/kotlin/dev/yabai/ocr/desktop/$name"),
            File("desktop/src/main/kotlin/dev/yabai/ocr/desktop/$name"),
        ).firstOrNull { it.isFile }
            ?: error("$name not found from ${File(".").absolutePath}")
}
