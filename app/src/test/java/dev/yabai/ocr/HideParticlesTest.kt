package dev.yabai.ocr

import android.content.Context
import android.widget.CheckBox
import dev.yabai.ocr.core.dict.DictionaryEntry
import dev.yabai.ocr.core.dict.TokenMatch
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
 * R80: the particles can be left out of the panel's word list.
 *
 * The rule (what a particle is) lives in `core` and is decided by the dictionary headword; here the
 * policy — one place, [AppSettings.panelWords] — is held down, together with the switch in the
 * behaviour card of the main screen. The panel's word rows, its count and the sentence card for
 * Anki all come from the same list, so a switch that failed to reach one of them would be visible
 * as a particle still listed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
class HideParticlesTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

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
    fun `off by default every word of the sentence is listed`() {
        val settings = AppSettings(context)
        settings.hideParticles = false

        val words = listOf(match("寿司"), match("を"), match("食べる"))

        assertFalse("the switch must start off", settings.hideParticles)
        assertEquals(
            listOf("寿司", "を", "食べる"),
            settings.panelWords(words).map { it.surface },
        )
    }

    @Test
    fun `on, the panel lists the words and the particles are gone`() {
        val settings = AppSettings(context)
        settings.hideParticles = true

        val words = listOf(match("寿司"), match("を"), match("食べる"), match("に"))

        assertEquals(
            listOf("寿司", "食べる"),
            settings.panelWords(words).map { it.surface },
        )
    }

    @Test
    fun `the choice in the main menu is saved`() {
        AppSettings(context).hideParticles = false
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()

        val check = activity.findViewById<CheckBox>(R.id.checkHideParticles)
        assertNotNull("the main screen has no such option", check)
        assertFalse("the option does not show the default", check.isChecked)

        check.isChecked = true

        assertTrue("the option did not save the choice", AppSettings(activity).hideParticles)
    }
}
