package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.anki.AnkiFields
import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.anki.AnkiQueue
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Talks to the Anki the user has open, through AnkiConnect. Skipped by default; run with
 * `gradle :desktop:test -Plive=1 --tests '*AnkiConnectLiveTest*'`.
 *
 * This is what the fakes cannot show: that the add-on accepts the deck, the note type and the card
 * the app builds, and that Anki itself calls the second copy a duplicate. The word is a made-up one
 * and every note it creates is deleted at the end, so the collection is left as it was.
 */
class AnkiConnectLiveTest {

    private val dir: File = Files.createTempDirectory("anki-live").toFile()
    private val settings = DesktopSettings(File(dir, "settings.properties"), dir)
    private val queue get() = AnkiQueue(File(dir, "anki-queue.jsonl"))
    private val client = AnkiConnect(AnkiSender.DEFAULT_URL)
    private val created = mutableListOf<Long>()

    /** A word nobody has as a card, so a leftover from an interrupted run is visible by name. */
    private val word = "やばい検証語"

    private fun note() = AnkiNote(
        linkedMapOf(
            AnkiFields.WORD to word,
            AnkiFields.READING to "やばいけんしょうご",
            AnkiFields.MEANING to "palavra de teste do E2E",
            AnkiFields.SENTENCE to "<b>$word</b>",
            AnkiFields.SOURCE to "E2E",
        ),
        tags = listOf("yabai-e2e"),
    )

    private fun live() {
        assumeTrue("set -Plive=1 to enable", System.getProperty("yabai.live") == "1")
        assumeTrue("AnkiConnect is not answering", runCatching { client.version() }.isSuccess)
    }

    /**
     * The A8 fallback over the real path: AnkiConnect unreachable, the card written where any Anki can
     * import it. Pointing the endpoint at a closed port is what a closed Anki looks like; the folder
     * open is silenced, and the file is written into the build folder — the user's own resolution
     * would put a card in their next import without them asking for it.
     *
     * The file is left there on purpose: it is what the import is done against.
     */
    @Test
    fun `a card Anki cannot take lands in the file the import reads`() {
        live()
        val folder = File("build/anki-e2e").apply { deleteRecursively() }
        val offline = AnkiSender(settings, queue) { AnkiConnect("http://127.0.0.1:9") }

        val notice = sendToAnki(settings, note(), offline) { AnkiTsvFile.export(it, folder) {} }

        assertTrue("the notice does not name the file: ${notice.text}", notice.text.contains(AnkiTsvFile.FILE_NAME))
        val file = File(folder, AnkiTsvFile.FILE_NAME)
        assertEquals("the card is not in the file", 1, file.readLines().count { it.isNotBlank() })
        println("A8: import ${file.absoluteFile} into Anki")
    }

    @After
    fun cleanUp() {
        created.forEach { runCatching { client.deleteNote(it) } }
        dir.deleteRecursively()
    }

    @Test
    fun `the settings button gets the version the add-on answers`() {
        live()

        assertEquals(6, AnkiSender(settings, queue) { client }.testConnection().getOrThrow())
    }

    @Test
    fun `a live card arrives, Anki calls the copy a duplicate, and the deleted card can come again`() {
        live()
        val sender = AnkiSender(settings, queue) { client }

        val first = sender.send(note())
        assertEquals(AnkiSendStatus.ADDED, first.status)
        assertTrue("no note id came back", first.noteId > 0)
        assertTrue("the sent card is still queued", queue.pending().isEmpty())
        created += first.noteId

        val second = sender.send(note())
        assertEquals(AnkiSendStatus.ALREADY_IN_ANKI, second.status)

        client.deleteNote(first.noteId)
        created -= first.noteId

        val third = sender.send(note())
        assertEquals("a deleted card cannot come back", AnkiSendStatus.ADDED, third.status)
        created += third.noteId
    }
}
