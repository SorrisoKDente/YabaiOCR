package dev.yabai.ocr.anki

import dev.yabai.ocr.core.anki.AnkiFields
import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.anki.AnkiQueue
import dev.yabai.ocr.core.anki.AnkiQueueState
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The rules around the AnkiDroid provider, without a provider.
 *
 * The provider is a lambda, so the send can fail, refuse a duplicate or succeed without AnkiDroid.
 * The queue is a real file in a temporary folder: a card that cannot be written there is a real disk
 * failure (its folder is a regular file), not an injected one. What it holds down is the queue's
 * policy: written before the attempt, removed after confirmation, kept with a reason when the
 * provider is unavailable, dropped when the note type cannot fit the card, and never called
 * «guardado» when the line did not reach the file.
 */
class AnkiDroidSenderTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private fun newQueue(): AnkiQueue = AnkiQueue(File(temporary.root, "anki-queue.jsonl"))

    /** A queue whose folder cannot exist, because the "folder" is a regular file. */
    private fun unwritableQueue(): AnkiQueue {
        val blocked = File(temporary.root, "not-a-directory")
        assertTrue("the blocking file was not created", blocked.createNewFile())
        return AnkiQueue(File(blocked, "anki-queue.jsonl"))
    }

    private val note = AnkiNote(mapOf(AnkiFields.WORD to "食べる"))

    @Test
    fun `only a missing direct path offers the text fallback`() {
        assertTrue(AnkiDroidOutcome.Queued(AnkiDroidFailure.NOT_INSTALLED).needsFallback)
        assertTrue(AnkiDroidOutcome.Queued(AnkiDroidFailure.PERMISSION).needsFallback)
        assertTrue(AnkiDroidOutcome.Queued(AnkiDroidFailure.API_DISABLED).needsFallback)
        assertFalse("a duplicate is AnkiDroid answering", AnkiDroidOutcome.Duplicate.needsFallback)
        assertFalse("a card that arrived needs no way out", AnkiDroidOutcome.Added(1).needsFallback)
        assertFalse(
            "a failed insert is the provider answering",
            AnkiDroidOutcome.Queued(AnkiDroidFailure.INSERT_FAILED).needsFallback,
        )
    }

    @Test
    fun `a card that arrived leaves the queue`() {
        val queue = newQueue()
        val sender = AnkiDroidSender(
            queue,
            { _, _, _ -> AnkiDroidSendResult(noteId = 42, duplicate = false) },
            {},
        )

        val outcome = sender.send(note)

        assertTrue("the card was not reported as added", outcome is AnkiDroidOutcome.Added)
        assertEquals(42L, (outcome as AnkiDroidOutcome.Added).noteId)
        assertTrue("the sent card stayed in the queue", queue.pending().isEmpty())
    }

    @Test
    fun `a card the queue cannot keep is not called saved and is not sent`() {
        var delivered = false
        val queue = unwritableQueue()
        val sender = AnkiDroidSender(
            queue,
            { _, _, _ ->
                delivered = true
                AnkiDroidSendResult(noteId = 42, duplicate = false)
            },
            {},
        )

        val outcome = sender.send(note)

        assertTrue("the card was reported as added or saved", outcome is AnkiDroidOutcome.Failed)
        assertEquals(
            "the failure does not say the card could not be kept",
            AnkiDroidFailure.NOT_SAVED,
            (outcome as AnkiDroidOutcome.Failed).failure,
        )
        assertFalse("the card was sent without a line in the queue", delivered)
        assertTrue(queue.pending().isEmpty())
    }

    @Test
    fun `a duplicate is reported and does not stay queued`() {
        val queue = newQueue()
        val sender = AnkiDroidSender(
            queue,
            { _, _, _ -> AnkiDroidSendResult(noteId = -1, duplicate = true) },
            {},
        )

        val outcome = sender.send(note)

        assertTrue("the duplicate was not reported as such", outcome is AnkiDroidOutcome.Duplicate)
        assertTrue("a duplicate stayed queued and would fail forever", queue.pending().isEmpty())
    }

    @Test
    fun `a card the note type cannot fit is not kept`() {
        val queue = newQueue()
        val sender = AnkiDroidSender(
            queue,
            { _, _, _ -> throw AnkiDroidException(AnkiDroidFailure.MISSING_FIELD, "no field") },
            {},
        )

        val outcome = sender.send(note)

        assertTrue("the refusal was not reported", outcome is AnkiDroidOutcome.Failed)
        assertEquals(
            AnkiDroidFailure.MISSING_FIELD,
            (outcome as AnkiDroidOutcome.Failed).failure,
        )
        assertTrue("a card that can never fit stayed queued", queue.pending().isEmpty())
    }

    @Test
    fun `an unavailable provider keeps the card and a retry sends it`() {
        val queue = newQueue()
        var available = false
        val sender = AnkiDroidSender(
            queue,
            { _, _, _ ->
                if (!available) throw AnkiDroidException(AnkiDroidFailure.NOT_INSTALLED, "absent")
                AnkiDroidSendResult(noteId = 7, duplicate = false)
            },
            {},
        )

        val first = sender.send(note)
        assertTrue("the card was not kept for later", first is AnkiDroidOutcome.Queued)
        assertEquals(AnkiDroidFailure.NOT_INSTALLED, (first as AnkiDroidOutcome.Queued).failure)
        assertEquals(1, queue.pending().size)

        available = true
        assertEquals("the queued card did not arrive on retry", 1, sender.retryQueued())
        assertTrue("the retried card stayed in the queue", queue.pending().isEmpty())
    }

    @Test
    fun `undo reaches the provider and reports its refusal`() {
        var removed = -1L
        val sender = AnkiDroidSender(newQueue(), { _, _, _ -> error("not used") }, { removed = it })

        assertTrue(sender.undo(9))
        assertEquals(9L, removed)

        val refusing = AnkiDroidSender(
            newQueue(),
            { _, _, _ -> error("not used") },
            { throw AnkiDroidException(AnkiDroidFailure.DELETE_FAILED, "no") },
        )
        assertFalse(refusing.undo(9))
    }

    @Test
    fun `a cancelled send keeps the card waiting instead of inventing a failure`() {
        val queue = newQueue()
        val sender = AnkiDroidSender(
            queue,
            { _, _, _ -> throw CancellationException("cancelled") },
            {},
        )

        val thrown = runCatching { sender.send(note) }.exceptionOrNull()

        assertTrue(
            "cancellation was swallowed and turned into an outcome: $thrown",
            thrown is CancellationException,
        )
        assertEquals("the cancelled card left the queue", 1, queue.pending().size)
        assertEquals(
            "the cancelled card was marked as a provider failure",
            AnkiQueueState.PENDING,
            queue.pending().single().state,
        )
    }

    @Test
    fun `a cancelled retry keeps the card waiting instead of inventing a failure`() {
        val queue = newQueue()
        queue.enqueue("Yabai", "Yabai Basic", note)
        val sender = AnkiDroidSender(
            queue,
            { _, _, _ -> throw CancellationException("cancelled") },
            {},
        )

        val thrown = runCatching { sender.retryQueued() }.exceptionOrNull()

        assertTrue(
            "cancellation was swallowed and turned into a count: $thrown",
            thrown is CancellationException,
        )
        assertEquals("the cancelled card left the queue", 1, queue.pending().size)
        assertEquals(
            "the cancelled card was marked as a provider failure",
            AnkiQueueState.PENDING,
            queue.pending().single().state,
        )
    }

    @Test
    fun `a cancelled undo is not reported as a refused card`() {
        val sender = AnkiDroidSender(
            newQueue(),
            { _, _, _ -> error("not used") },
            { throw CancellationException("cancelled") },
        )

        val thrown = runCatching { sender.undo(9) }.exceptionOrNull()

        assertTrue(
            "cancellation was swallowed and turned into a provider refusal: $thrown",
            thrown is CancellationException,
        )
    }
}
