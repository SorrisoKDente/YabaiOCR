package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.anki.AnkiFields
import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.anki.AnkiTsv
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The folder of the TSV cards (A8).
 *
 * A card AnkiConnect could not take is saved and the folder opened — once. While Anki stays closed
 * every send fails, and a file-manager window per card is what the user does not want; the file
 * keeps every card either way, and nothing touches the clipboard.
 */
class AnkiFallbackRevealTest {

    private val dir: File = Files.createTempDirectory("anki-reveal-test").toFile()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun note() = AnkiNote(linkedMapOf(AnkiFields.WORD to "食べる"))

    @Test
    fun `the folder opens on the first card and not on the ones after it`() {
        val opened = mutableListOf<File>()
        val reveal = AnkiFallbackReveal { opened += it }

        reveal.once(File(dir, AnkiTsvFile.FILE_NAME))
        reveal.once(File(dir, AnkiTsvFile.FILE_NAME))

        assertEquals("the folder was opened once per card", 1, opened.size)
    }

    @Test
    fun `every card reaches the file, even after the folder stopped opening`() {
        AnkiTsvFile.save(note(), dir)
        AnkiTsvFile.save(note(), dir)

        assertEquals(
            "a card was dropped from the file",
            AnkiTsv.row(note()) + "\n" + AnkiTsv.row(note()) + "\n",
            File(dir, AnkiTsvFile.FILE_NAME).readText(),
        )
    }
}
