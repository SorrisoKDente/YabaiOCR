package dev.yabai.ocr.anki

import android.content.Context
import dev.yabai.ocr.AppSettings
import dev.yabai.ocr.R
import dev.yabai.ocr.core.anki.AnkiNote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The one path from an Android panel to AnkiDroid.
 *
 * The result panel and the dictionary panel both send through here, so they cannot disagree about
 * what happened or how it is worded. The overlay calls happen on the main thread; the provider work
 * happens off it.
 */
class AnkiDroidPanel(
    context: Context,
    private val scope: CoroutineScope,
    private val show: (AnkiDroidNotice) -> Unit,
    /** Where the card goes and what it carries (A7); read on every send, never cached. */
    private val settings: AppSettings = AppSettings(context),
    /** The queue and the provider, injected so the destination rules are tested without either. */
    private val sender: AnkiDroidSender = AnkiDroidSender(context.applicationContext),
    /** Hands a card AnkiDroid cannot take to any app that takes text (A8); injected for the test. */
    private val share: (AnkiNote) -> Boolean = { AnkiShare.send(context.applicationContext, it) },
) {
    private val appContext = context.applicationContext

    /**
     * Sends [note] to the deck the settings name, tagged with what the settings add.
     *
     * Both are read on every send: the panel can stay open while the settings change. The extra
     * tags belong to the destination like the deck does, so they are added here, once — both
     * buttons and the dictionary search then carry them without each one remembering to.
     */
    fun send(note: AnkiNote, label: String) {
        val deck = settings.ankiDeck
        val tags = settings.ankiTagList
        val card = if (tags.isEmpty()) note else note.copy(tags = (note.tags + tags).distinct())
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                sender.send(card, deck, settings.ankiModel)
            }
            // A card the direct path could not take still goes out: the chooser opens on it, and the
            // queue keeps it for when AnkiDroid is back.
            val notice = if (outcome.needsFallback) {
                fallback(card, label)
            } else {
                outcome.notice(appContext, label, deck) { noteId -> undo(noteId) }
            }
            show(notice)
        }
    }

    /** [card] as text for whichever app answers, or on the clipboard when none does (A8). */
    private fun fallback(card: AnkiNote, label: String): AnkiDroidNotice {
        val shared = share(card)
        if (!shared) AnkiShare.copy(appContext, card)
        return fallbackNotice(appContext, label, shared)
    }

    /** Retries the queue when a service starts; no notice, because no panel may be open. */
    fun retryQueued() {
        scope.launch(Dispatchers.IO) { sender.retryQueued() }
    }

    private fun undo(noteId: Long) {
        scope.launch {
            val undone = withContext(Dispatchers.IO) { sender.undo(noteId) }
            show(
                AnkiDroidNotice(
                    appContext.getString(
                        if (undone) R.string.anki_undone else R.string.anki_undo_failed,
                    ),
                ),
            )
        }
    }
}
