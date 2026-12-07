package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.dict.DictionaryEntry
import dev.yabai.ocr.core.dict.TokenMatch
import dev.yabai.ocr.desktop.i18n.DesktopStrings
import java.io.File
import java.util.Properties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R80: the particles can be left out of the desktop's word lists.
 *
 * The rule itself lives in `core` (`Particles`, decided by the dictionary headword) and the switch
 * lives in the behaviour card of the Reading tab; what this holds down is the desktop half of the
 * wiring: the preference round-trips, every list reads [DesktopSettings.panelWords] so the switch
 * cannot half-apply, and the switch has a name in both interface languages.
 */
class ParticleSettingsTest {

    private fun tempSettings(): File =
        File.createTempFile("yabai-particles", ".properties").apply { deleteOnExit() }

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
    fun `the switch is off by default and round-trips`() {
        val file = tempSettings()
        val settings = DesktopSettings(file)

        assertFalse("the switch must start off", settings.hideParticles)
        assertEquals(
            listOf("寿司", "を"),
            settings.panelWords(listOf(match("寿司"), match("を"))).map { it.surface },
        )

        settings.hideParticles = true

        assertTrue("the choice was not saved", DesktopSettings(file).hideParticles)
        assertEquals("true", Properties().apply { file.inputStream().use { load(it) } }.getProperty("hide_particles"))
    }

    @Test
    fun `on, the lists keep the words and drop the particles`() {
        val settings = DesktopSettings(tempSettings())
        settings.hideParticles = true

        val words = listOf(
            match("彼"),
            match("は"),
            match("寿司"),
            match("を"),
            match("食べる"),
            match("に"),
        )

        assertEquals(
            listOf("彼", "寿司", "食べる"),
            settings.panelWords(words).map { it.surface },
        )
    }

    @Test
    fun `the switch is named in both languages`() {
        val previous = DesktopStrings.currentChoice
        try {
            DesktopStrings.updateLanguage(DesktopLanguageChoice.PT_BR)
            val portuguese = DesktopStrings.hideParticles
            val portugueseDescription = DesktopStrings.hideParticlesDesc

            DesktopStrings.updateLanguage(DesktopLanguageChoice.EN_US)
            val english = DesktopStrings.hideParticles
            val englishDescription = DesktopStrings.hideParticlesDesc

            assertTrue("the Portuguese title is empty", portuguese.isNotBlank())
            assertTrue("the English title is empty", english.isNotBlank())
            assertTrue("the Portuguese description is empty", portugueseDescription.isNotBlank())
            assertTrue("the English description is empty", englishDescription.isNotBlank())
            assertNotEquals("the switch says the same in both languages", portuguese, english)
        } finally {
            DesktopStrings.updateLanguage(previous)
        }
    }
}
