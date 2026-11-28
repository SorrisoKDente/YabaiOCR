package dev.yabai.ocr.anki

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The four sentences the A5 panel can show, in the user's language.
 *
 * The queue's rules are held down elsewhere; what these tests hold down is the text that actually
 * reaches the panel — that an added card offers «Desfazer» for the card it added, that a kept card
 * says it was saved and why, that a refused card says it was not added and why, and that a card
 * AnkiDroid already had says so without inventing a card to undo. The provider's English exception
 * message never appears: the middle slot is a localized reason.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "pt-rBR")
class AnkiDroidNoticeTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun notice(outcome: AnkiDroidOutcome, onUndo: (Long) -> Unit = {}): AnkiDroidNotice =
        outcome.notice(context, label = "食べる", deck = "Yabai", onUndo = onUndo)

    @Test
    fun `an added card says where it went and offers to undo that card`() {
        var undone = -1L
        val added = notice(AnkiDroidOutcome.Added(noteId = 42)) { undone = it }

        assertEquals("食べる adicionado a “Yabai”", added.text)
        val undo = added.undo
        assertNotNull("an added card offered no «Desfazer»", undo)
        undo!!.invoke()
        assertEquals("«Desfazer» did not point at the card just added", 42L, undone)
    }

    @Test
    fun `a kept card says it was saved and why, with nothing to undo`() {
        val kept = notice(AnkiDroidOutcome.Queued(AnkiDroidFailure.NOT_INSTALLED))

        assertEquals(
            "食べる guardado para enviar quando o AnkiDroid estiver disponível: " +
                "o AnkiDroid não está instalado",
            kept.text,
        )
        assertNull("a card that never arrived offered an undo", kept.undo)
    }

    @Test
    fun `a card AnkiDroid already had says so, with nothing to undo`() {
        val duplicate = notice(AnkiDroidOutcome.Duplicate)

        assertEquals("食べる já está no AnkiDroid", duplicate.text)
        assertNull("a card that was not created offered an undo", duplicate.undo)
    }

    @Test
    fun `a notice prints its sentence, never the closure behind «Desfazer»`() {
        val added = notice(AnkiDroidOutcome.Added(noteId = 42))

        assertEquals("AnkiDroidNotice(text=食べる adicionado a “Yabai”)", added.toString())
    }

    @Test
    fun `a refused card says it was not added and why, with nothing to undo`() {
        val refused = notice(AnkiDroidOutcome.Failed(AnkiDroidFailure.MISSING_FIELD))

        assertEquals(
            "食べる não foi adicionado: o tipo de nota não tem os campos do Yabai",
            refused.text,
        )
        assertNull("a card that never arrived offered an undo", refused.undo)
    }
}
