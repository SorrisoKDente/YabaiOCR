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
 * R80/R81: the particles can be left out of the desktop's word lists, and out of a typed query.
 *
 * The rule itself lives in `core` (`Particles`, decided by the dictionary headword) and the switch
 * lives in the behaviour card of the Reading tab; what this holds down is the desktop half of the
 * wiring: the preference round-trips, every list reads [DesktopSettings.panelWords] so the switch
 * cannot half-apply, and the switch has a name in both interface languages.
 */
class ParticleSettingsTest {

    private fun tempSettings(): File =
        File.createTempFile("yabai-particles", ".properties").apply { deleteOnExit() }

    private fun source(relative: String): String =
        sequenceOf(relative, "desktop/$relative")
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
    fun `the dictionary switch drops a particle from a typed query`() {
        val file = tempSettings()
        val settings = DesktopSettings(file)

        assertFalse("the switch must start off", settings.hideParticlesInDictionary)
        assertEquals(
            listOf("寿司", "を"),
            settings.dictionaryWords(listOf(match("寿司"), match("を"))).map { it.surface },
        )

        settings.hideParticlesInDictionary = true

        assertEquals(
            listOf("寿司"),
            settings.dictionaryWords(listOf(match("寿司"), match("を"))).map { it.surface },
        )
        assertTrue("the choice was not saved", DesktopSettings(file).hideParticlesInDictionary)
        assertEquals(
            "true",
            Properties().apply { file.inputStream().use { load(it) } }.getProperty("hide_particles_in_dictionary"),
        )
        assertFalse("the panel's switch must not follow the dictionary one", DesktopSettings(file).hideParticles)
    }

    @Test
    fun `turning a switch on reaches a window that is already open`() {
        val file = tempSettings()
        // The window read the file when it opened, before the switch existed.
        val window = DesktopSettings(file)
        val words = listOf(match("寿司"), match("を"))

        val before = DesktopSettings.revision
        DesktopSettings(file).hideParticles = true

        assertNotEquals(
            "a window already on screen has no way to know the file changed",
            before,
            DesktopSettings.revision,
        )
        assertEquals(
            "a window that re-reads the file still sees the particle",
            listOf("寿司", "を"),
            window.panelWords(words).map { it.surface },
        )
        assertEquals(
            "the value the settings saved does not reach the window's own copy",
            listOf("寿司"),
            DesktopSettings(file).panelWords(words).map { it.surface },
        )
    }

    @Test
    fun `the result window derives its list from the switch and the revision`() {
        val result = source("src/main/kotlin/dev/yabai/ocr/desktop/ResultWindow.kt")

        assertTrue(
            "the window keeps the list it built, so a switch turned on later never reaches it",
            result.contains("val matches = remember(found, DesktopSettings.revision)"),
        )
        assertTrue(
            "the window filters with its own copy of the file, which is as old as the window",
            result.contains("DesktopSettings().panelWords(found)"),
        )
    }

    @Test
    fun `the typed search windows answer through dictionaryWords`() {
        for (name in listOf("QuickDictWindow.kt", "DictionaryManagerWindow.kt")) {
            val window = source("src/main/kotlin/dev/yabai/ocr/desktop/$name")
            assertTrue(
                "$name does not apply the dictionary switch",
                window.contains("DesktopSettings().dictionaryWords(found)"),
            )
        }
    }

    @Test
    fun `the switch is named in both languages`() {
        val previous = DesktopStrings.currentChoice
        try {
            DesktopStrings.updateLanguage(DesktopLanguageChoice.PT_BR)
            val portuguese = DesktopStrings.hideParticles
            val portugueseDescription = DesktopStrings.hideParticlesDesc
            val portugueseDictionary = DesktopStrings.hideParticlesInDictionary
            val portugueseDictionaryDescription = DesktopStrings.hideParticlesInDictionaryDesc

            DesktopStrings.updateLanguage(DesktopLanguageChoice.EN_US)
            val english = DesktopStrings.hideParticles
            val englishDescription = DesktopStrings.hideParticlesDesc
            val englishDictionary = DesktopStrings.hideParticlesInDictionary
            val englishDictionaryDescription = DesktopStrings.hideParticlesInDictionaryDesc

            assertTrue("the Portuguese title is empty", portuguese.isNotBlank())
            assertTrue("the English title is empty", english.isNotBlank())
            assertTrue("the Portuguese description is empty", portugueseDescription.isNotBlank())
            assertTrue("the English description is empty", englishDescription.isNotBlank())
            assertNotEquals("the switch says the same in both languages", portuguese, english)
            assertTrue("the dictionary title is empty", portugueseDictionary.isNotBlank() && englishDictionary.isNotBlank())
            assertTrue(
                "the dictionary description is empty",
                portugueseDictionaryDescription.isNotBlank() && englishDictionaryDescription.isNotBlank(),
            )
            assertNotEquals("the dictionary switch says the same in both languages", portugueseDictionary, englishDictionary)
            assertNotEquals("the dictionary switch and the panel one share a name", portuguese, portugueseDictionary)
        } finally {
            DesktopStrings.updateLanguage(previous)
        }
    }
}
