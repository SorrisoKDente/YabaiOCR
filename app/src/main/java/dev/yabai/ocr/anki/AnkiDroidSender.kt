package dev.yabai.ocr.anki

import android.content.Context
import dev.yabai.ocr.R
import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.anki.AnkiQueue
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

/** What happened to a card handed to the AnkiDroid sender. */
sealed interface AnkiDroidOutcome {
    data class Added(val noteId: Long) : AnkiDroidOutcome
    data object Duplicate : AnkiDroidOutcome
    data class Queued(val failure: AnkiDroidFailure) : AnkiDroidOutcome
    data class Failed(val failure: AnkiDroidFailure) : AnkiDroidOutcome
}

/**
 * Text for the panel, with the «Desfazer» action when the card can still be removed.
 *
 * Deliberately not a `data class`: the action is a lambda, so the generated `equals`/`toString`
 * would compare and print the closure — two notices with the same sentence would not be equal, and
 * a log line would show a lambda address instead of the text the user read.
 */
class AnkiDroidNotice(val text: String, val undo: (() -> Unit)? = null) {
    override fun toString(): String = "AnkiDroidNotice(text=$text)"
}

/**
 * Sends a card now and, when it cannot, keeps it for later.
 *
 * The queue is written **before** the attempt, so closing the app while AnkiDroid answers does not
 * lose the card; it is removed only after the provider confirmed it. The provider calls are
 * injected, so the delivery rules — dedupe, queue, retry, undo — are tested without AnkiDroid.
 */
class AnkiDroidSender(
    private val queue: AnkiQueue,
    private val deliver: (AnkiNote, String, String) -> AnkiDroidSendResult,
    private val removeNote: (Long) -> Unit,
) {

    constructor(context: Context) : this(
        AnkiQueue(File(context.filesDir, QUEUE_FILE)),
        { note, deck, model -> AnkiDroidGateway(context).send(note, deck, model) },
        { noteId -> AnkiDroidGateway(context).deleteNote(noteId) },
    )

    fun send(
        note: AnkiNote,
        deck: String = AnkiDroidGateway.DEFAULT_DECK,
        model: String = AnkiDroidGateway.DEFAULT_MODEL,
    ): AnkiDroidOutcome {
        val queued = queue.enqueue(deck, model, note)
        // A card that did not reach the file is not kept anywhere: sending it anyway and then
        // telling the user it is saved would promise something the queue cannot keep.
        if (!queued.written) return AnkiDroidOutcome.Failed(AnkiDroidFailure.NOT_SAVED)
        val card = queued.card
        val result = try {
            deliver(card.note, deck, model)
        } catch (e: CancellationException) {
            // A cancelled coroutine is not a card the provider refused: rethrowing keeps the
            // cancellation alive, and the card stays in the queue for the next run.
            throw e
        } catch (e: Exception) {
            val failure = keepOrDrop(card.id, e)
            // Only a note type that can never fit is dropped; anything else is kept for later.
            return if (failure == AnkiDroidFailure.MISSING_FIELD) {
                AnkiDroidOutcome.Failed(failure)
            } else {
                AnkiDroidOutcome.Queued(failure)
            }
        }
        // The card is in AnkiDroid: rewriting the queue cannot un-add it, so it must not turn the
        // result into «guardado», and `remove` reports a failed rewrite instead of throwing. A card
        // left behind costs a duplicate on the next retry, which the provider reports and the queue
        // then drops.
        queue.remove(card.id)
        return if (result.duplicate) AnkiDroidOutcome.Duplicate else AnkiDroidOutcome.Added(result.noteId)
    }

    /** Sends everything that is waiting; returns how many cards arrived. */
    fun retryQueued(): Int = queue.pending().count { entry ->
        val result = try {
            deliver(entry.note, entry.deck, entry.model)
        } catch (e: CancellationException) {
            // Same as `send`: a cancelled retry leaves the card waiting, with no made-up failure.
            throw e
        } catch (e: Exception) {
            keepOrDrop(entry.id, e)
            return@count false
        }
        queue.remove(entry.id)
        !result.duplicate
    }

    /**
     * Applies the queue's policy to a card that did not arrive, and returns why.
     *
     * A missing field is a note type the user has to fix; retrying it unchanged would fail forever,
     * so that card is dropped. Everything else is kept, because the provider may be available next
     * time. Cancellation never reaches here: the callers rethrow it before this point.
     */
    private fun keepOrDrop(cardId: String, e: Exception): AnkiDroidFailure = when {
        e !is AnkiDroidException -> {
            queue.markFailed(cardId, e.message.orEmpty())
            AnkiDroidFailure.INSERT_FAILED
        }
        e.failure == AnkiDroidFailure.MISSING_FIELD -> {
            queue.remove(cardId)
            e.failure
        }
        else -> {
            queue.markFailed(cardId, e.message.orEmpty())
            e.failure
        }
    }

    /** The «Desfazer» of a card that went to AnkiDroid; false when the provider refused. */
    fun undo(noteId: Long): Boolean = try {
        removeNote(noteId)
        true
    } catch (e: CancellationException) {
        // A cancelled coroutine is not a refused card: swallowing it here would keep the work
        // alive after the panel is gone.
        throw e
    } catch (e: Exception) {
        false
    }

    private companion object {
        /** Where the cards wait, beside the settings, so a backup carries both. */
        const val QUEUE_FILE = "anki-queue.jsonl"
    }
}

/**
 * The sentence for [AnkiDroidOutcome], in the user's language.
 *
 * The failure is mapped to a localized reason instead of printing the provider's English exception
 * message: the panel is in Portuguese or English, and a raw message would switch language mid-card.
 */
fun AnkiDroidOutcome.notice(
    context: Context,
    label: String,
    deck: String,
    onUndo: (Long) -> Unit,
): AnkiDroidNotice = when (this) {
    is AnkiDroidOutcome.Added -> AnkiDroidNotice(
        context.getString(R.string.anki_added, label, deck),
        undo = { onUndo(noteId) },
    )

    AnkiDroidOutcome.Duplicate -> AnkiDroidNotice(
        context.getString(R.string.anki_already, label),
    )

    is AnkiDroidOutcome.Queued -> AnkiDroidNotice(
        context.getString(R.string.anki_queued, label, reason(context, failure)),
    )

    is AnkiDroidOutcome.Failed -> AnkiDroidNotice(
        context.getString(R.string.anki_failed, label, reason(context, failure)),
    )
}

/**
 * Whether the direct path is missing, rather than the card being refused (A8).
 *
 * These three are the states where AnkiDroid has no opinion about the card — it is not installed, the
 * permission was not given, or its API is switched off — so handing the card to any app as text is a
 * way out. A duplicate, a missing field or a failed insert is AnkiDroid answering, and there the
 * queue and the notice are the answer.
 */
val AnkiDroidOutcome.needsFallback: Boolean
    get() = this is AnkiDroidOutcome.Queued && when (failure) {
        AnkiDroidFailure.NOT_INSTALLED,
        AnkiDroidFailure.PERMISSION,
        AnkiDroidFailure.API_DISABLED,
        -> true
        else -> false
    }

/** The notice for a card that left as text (A8): through the chooser, or onto the clipboard. */
fun fallbackNotice(context: Context, label: String, shared: Boolean): AnkiDroidNotice = AnkiDroidNotice(
    context.getString(if (shared) R.string.anki_shared else R.string.anki_copied, label),
)

private fun reason(context: Context, failure: AnkiDroidFailure): String = context.getString(
    when (failure) {
        AnkiDroidFailure.NOT_INSTALLED -> R.string.anki_reason_not_installed
        AnkiDroidFailure.PERMISSION -> R.string.anki_reason_permission
        AnkiDroidFailure.API_DISABLED -> R.string.anki_reason_api
        AnkiDroidFailure.MISSING_FIELD -> R.string.anki_reason_fields
        AnkiDroidFailure.INSERT_FAILED -> R.string.anki_reason_insert
        AnkiDroidFailure.DELETE_FAILED -> R.string.anki_reason_delete
        AnkiDroidFailure.NOT_SAVED -> R.string.anki_reason_not_saved
    },
)
