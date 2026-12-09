package dev.yabai.ocr

import android.widget.CheckBox
import dev.yabai.ocr.core.dict.DictionaryEntry
import dev.yabai.ocr.core.dict.TokenMatch
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * R81: the wiring of the particle filter, and the dictionary's own switch.
 *
 * [HideParticlesTest] holds the rule and the policy down; what was missing was proof that the panel
 * and the dictionary answer *use* them. The panel's list is built inside the floating service and
 * dies with it, so the two calls are read from their source — the way this repository already pins
 * wiring that no unit test can reach (`CameraCaptureTest` does the same for the camera).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
class ParticleWiringTest {

    private fun source(relative: String): String =
        sequenceOf(relative, "app/$relative")
            .map(::File)
            .first { it.exists() }
            .readText()
            .replace("\r\n", "\n")

    private fun match(surface: String, term: String = surface) =
        TokenMatch(
            surface = surface,
            start = 0,
            end = surface.length,
            entry = DictionaryEntry(
                term = term,
                reading = term,
                tags = "",
                rulesFlags = 0,
                score = 0,
                definition = "definição de $term",
            ),
            dictionaryTitle = "Jitendex",
            reasons = emptyList(),
        )

    @Test
    fun `the panel of the phone lists the words through panelWords`() {
        val service = source("src/main/java/dev/yabai/ocr/service/FloatingOcrService.kt")

        assertTrue(
            "the panel's rows come straight from the lookup, so the switch cannot reach them",
            service.contains("settings.panelWords(engine.lookup(text, only = only))"),
        )
    }

    @Test
    fun `the dictionary answer goes through dictionaryWords`() {
        val search = source("src/main/java/dev/yabai/ocr/dict/DictionarySearch.kt")

        assertTrue(
            "a typed word query ignores the dictionary switch",
            search.contains("settings.dictionaryWords(engine.search(text, only = only))"),
        )
        assertTrue(
            "a typed meaning query ignores the dictionary switch",
            search.contains("settings.dictionaryWords(engine.searchTranslation(text, only = only))"),
        )
    }

    @Test
    fun `the dictionary switch starts off and drops a particle from a typed answer`() {
        val settings = AppSettings(RuntimeEnvironment.getApplication())
        settings.hideParticlesInDictionary = false

        val words = listOf(match("寿司"), match("を"))

        assertFalse("the switch must start off", settings.hideParticlesInDictionary)
        assertEquals(
            listOf("寿司", "を"),
            settings.dictionaryWords(words).map { it.surface },
        )

        settings.hideParticlesInDictionary = true

        assertEquals(
            listOf("寿司"),
            settings.dictionaryWords(words).map { it.surface },
        )
        assertFalse(
            "the panel's switch must not follow the dictionary one",
            settings.hideParticles,
        )
    }

    @Test
    fun `the dictionary switch is saved from the main screen`() {
        AppSettings(RuntimeEnvironment.getApplication()).hideParticlesInDictionary = false
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        val check = activity.findViewById<CheckBox>(R.id.checkHideParticlesInDictionary)
        assertNotNull("the main screen has no such option", check)
        assertFalse("the option does not show the default", check.isChecked)

        check.isChecked = true

        assertTrue("the option did not save the choice", AppSettings(activity).hideParticlesInDictionary)
    }
}
