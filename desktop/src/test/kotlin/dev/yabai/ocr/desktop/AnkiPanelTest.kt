package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.anki.AnkiFields
import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.anki.AnkiQueue
import dev.yabai.ocr.core.anki.AnkiTsv
import dev.yabai.ocr.core.dict.DictionaryEntry
import dev.yabai.ocr.core.dict.TokenMatch
import dev.yabai.ocr.desktop.i18n.DesktopStrings
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test

/**
 * The per-word buttons of the quick dictionary and the hover card go through the same path as the
 * result window: the card, the queue and the words in the panel.
 *
 * The client is a fake, so these tests send a card with no Anki installed and no collection to
 * touch; the queue is a temporary file.
 */
class AnkiPanelTest {

    /**
     * One design for every «＋ Anki» button, the Android one.
     *
     * Compose is not drawn in the desktop tests, so the check is the wiring: the three windows ask
     * for [AnkiActionButton] and none of them paints a brown or amber button of its own. The
     * colour itself is [ActionButtonBackground] — the Android accent — and every window that used
     * to hardcode a shade now reads the same constant.
     */
    @Test
    fun `every anki button uses the shared android style`() {
        val windows = listOf("ResultWindow.kt", "QuickDictWindow.kt", "HoverTooltipWindow.kt")
        for (name in windows) {
            val source = sequenceOf(
                File("src/main/kotlin/dev/yabai/ocr/desktop/$name"),
                File("desktop/src/main/kotlin/dev/yabai/ocr/desktop/$name"),
            ).first { it.isFile }.readText()

            assertTrue("$name does not use the shared Anki button", source.contains("AnkiActionButton("))
            assertFalse("$name still paints its own Anki button", source.contains("0xFF8C5A2E"))
        }
        assertEquals(
            "the accent has to be the Android one (#3D6BF3)",
            androidx.compose.ui.graphics.Color(0xFF3D6BF3),
            ActionButtonBackground,
        )
    }

    private val dir: File = Files.createTempDirectory("anki-panel-test").toFile()
    private val settings = DesktopSettings(File(dir, "settings.properties"), dir)
    private val queue get() = AnkiQueue(File(dir, "anki-queue.jsonl"))
    private val previousLanguage = DesktopStrings.currentChoice

    private class FakeAnki(var failure: AnkiException? = null) : AnkiClient {
        override fun version(): Int {
            failure?.let { throw it }
            return 6
        }
        override fun ensureDeck(deck: String) = Unit
        override fun ensureModel(model: String, fields: List<String>) = Unit
        override fun addNote(deck: String, model: String, note: AnkiNote): Long {
            failure?.let { throw it }
            return 77L
        }
        override fun deleteNote(noteId: Long) = Unit
    }

    private fun sentenceMatch() = TokenMatch(
        surface = "食べました",
        start = 0,
        end = 5,
        entry = DictionaryEntry(
            term = "食べる",
            reading = "たべる",
            tags = "v1",
            rulesFlags = 0,
            score = 1,
            definition = "comer",
        ),
        dictionaryTitle = "Jitendex",
        reasons = emptyList(),
    )

    private fun sender(anki: FakeAnki) = AnkiSender(settings, queue) { anki }

    @After
    fun cleanUp() {
        DesktopStrings.updateLanguage(previousLanguage)
        dir.deleteRecursively()
    }

    @Test
    fun `a word sent from the hover reaches Anki and can be undone`() {
        DesktopStrings.updateLanguage(DesktopLanguageChoice.PT_BR)
        val anki = FakeAnki()

        val notice = sendToAnki(settings, wordNote(sentenceMatch()), sender(anki))

        assertTrue("the panel did not say it was sent: ${notice.text}", notice.text.contains("Enviado para o Anki"))
        assertEquals("the panel offers no undo for the card it just sent", 77L, notice.undoId)
        assertTrue("the sent card is still queued", queue.pending().isEmpty())
    }

    @Test
    fun `with Anki closed the word waits in the queue and the panel says so`() {
        DesktopStrings.updateLanguage(DesktopLanguageChoice.EN_US)
        val anki = FakeAnki(AnkiException(AnkiFailure.NOT_RUNNING, "AnkiConnect is not answering"))

        val notice = sendToAnki(settings, wordNote(sentenceMatch()), sender(anki)) { null }

        assertTrue("the panel did not say it was saved: ${notice.text}", notice.text.contains("Saved to the Anki queue"))
        assertTrue("a card that never arrived was offered an undo", notice.undoId == null)
        val waiting = queue.pending().single()
        assertTrue("the reason Anki gave was lost: ${waiting.error}", waiting.error.contains("not answering"))
    }

    @Test
    fun `a word Anki already has says so in both languages`() {
        val anki = FakeAnki(AnkiException(AnkiFailure.DUPLICATE, "duplicate"))

        DesktopStrings.updateLanguage(DesktopLanguageChoice.PT_BR)
        val pt = sendToAnki(settings, wordNote(sentenceMatch()), sender(anki))
        assertTrue("the panel did not say it was already there: ${pt.text}", pt.text.contains("Já está no Anki"))

        DesktopStrings.updateLanguage(DesktopLanguageChoice.EN_US)
        val en = sendToAnki(settings, wordNote(sentenceMatch()), sender(anki))
        assertTrue("the panel did not say it was already there: ${en.text}", en.text.contains("Already in Anki"))

        assertTrue("a duplicate stayed in the queue", queue.pending().isEmpty())
    }

    @Test
    fun `a card that never reached the queue is not called saved in either language`() {
        // The queue's parent is a regular file, so the folder cannot be created: a real write that
        // fails, not an injected one.
        val blocked = File(dir, "not-a-directory")
        assertTrue("the blocking file was not created", blocked.createNewFile())
        val unwritable = AnkiQueue(File(blocked, "anki-queue.jsonl"))
        val anki = FakeAnki()

        DesktopStrings.updateLanguage(DesktopLanguageChoice.PT_BR)
        val pt = sendToAnki(settings, wordNote(sentenceMatch()), AnkiSender(settings, unwritable) { anki })
        assertTrue(
            "the panel did not say the card was not added: ${pt.text}",
            pt.text.contains("Não foi adicionado ao Anki — não foi possível guardar o cartão na fila"),
        )
        assertTrue("a card that was kept nowhere was offered an undo", pt.undoId == null)

        DesktopStrings.updateLanguage(DesktopLanguageChoice.EN_US)
        val en = sendToAnki(settings, wordNote(sentenceMatch()), AnkiSender(settings, unwritable) { anki })
        assertTrue(
            "the panel did not say the card was not added: ${en.text}",
            en.text.contains("Not added to Anki — the card could not be saved to the queue"),
        )
    }

    @Test
    fun `a card Anki could not take is also written as a TSV row the panel names`() {
        DesktopStrings.updateLanguage(DesktopLanguageChoice.PT_BR)
        val anki = FakeAnki(AnkiException(AnkiFailure.NOT_RUNNING, "AnkiConnect is not answering"))
        val note = wordNote(sentenceMatch())

        val notice = sendToAnki(settings, note, sender(anki)) { written ->
            AnkiTsvFile.save(written, dir)?.absolutePath
        }

        val file = File(dir, AnkiTsvFile.FILE_NAME)
        assertTrue("the TSV was not written: ${notice.text}", file.isFile)
        assertEquals("the file is not the card's row", AnkiTsv.row(note) + "\n", file.readText())
        assertEquals(
            "the row does not have the five fields",
            AnkiFields.ORDER.size,
            AnkiTsv.row(note).split('\t').size,
        )
        assertTrue(
            "the panel did not say where the card went: ${notice.text}",
            notice.text.contains(file.absolutePath),
        )
    }

    /**
     * The first version of this fallback put the row on the clipboard on every failed send, wiping
     * whatever the user had copied there — Anki closed for a few minutes meant losing it again and
     * again. The card goes to the file, and to the file only.
     */
    @Test
    fun `a failed send never writes to the clipboard`() {
        assumeFalse("no clipboard without a display", GraphicsEnvironment.isHeadless())
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        val previous = runCatching { clipboard.getData(DataFlavor.stringFlavor)?.toString() }.getOrNull()
        val marker = "yabai clipboard marker"
        try {
            clipboard.setContents(StringSelection(marker), null)
            val anki = FakeAnki(AnkiException(AnkiFailure.NOT_RUNNING, "AnkiConnect is not answering"))

            val notice = sendToAnki(settings, wordNote(sentenceMatch()), sender(anki)) { note ->
                // The production export, with only the folder open silenced.
                AnkiTsvFile.export(note, dir) {}
            }

            assertTrue("the TSV was not written: ${notice.text}", File(dir, AnkiTsvFile.FILE_NAME).isFile)
            assertEquals(
                "a failed send rewrote the clipboard",
                marker,
                clipboard.getData(DataFlavor.stringFlavor)?.toString(),
            )
        } finally {
            previous?.let { runCatching { clipboard.setContents(StringSelection(it), null) } }
        }
    }

    @Test
    fun `the per-word card has no sentence it did not see`() {
        val note = wordNote(sentenceMatch())

        assertEquals("", note.field(AnkiFields.SENTENCE))
        assertEquals("<ruby>食<rt>た</rt></ruby>べました", note.field(AnkiFields.WORD))
        assertEquals("たべる", note.field(AnkiFields.READING))
        assertTrue(
            "the card forgets the dictionary it came from: ${note.field(AnkiFields.SOURCE)}",
            note.field(AnkiFields.SOURCE).startsWith("Jitendex"),
        )
    }
}
