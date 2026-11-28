package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.dict.TokenMatch
import dev.yabai.ocr.desktop.i18n.DesktopStrings

/** What a panel says after a card went to Anki, and the note its «Desfazer» removes. */
internal data class AnkiPanelNotice(val text: String, val undoId: Long? = null)

/**
 * The one path from a panel to Anki.
 *
 * The result window, the quick dictionary and the hover card all send through here, so the three
 * buttons cannot disagree about what happened or how it is worded — the deck comes back from the
 * sender, so the message names the one the card really went to.
 *
 * The sender is a parameter so a test drives the whole path with a fake client, with no Anki
 * installed.
 */
internal fun sendToAnki(
    settings: DesktopSettings,
    note: AnkiNote,
    sender: AnkiSender = AnkiSender(settings),
    /**
     * The TSV way out of an AnkiConnect that is not answering (A8): the path the card was written to,
     * or null when the file could not be written. Injected so the tests write a temporary file
     * instead of the user's folder and a file manager.
     */
    fallback: (AnkiNote) -> String? = { AnkiTsvFile.export(it) },
): AnkiPanelNotice {
    val result = sender.send(note)
    return when (result.status) {
        AnkiSendStatus.ADDED -> AnkiPanelNotice(DesktopStrings.ankiAdded(result.deck), result.noteId)
        AnkiSendStatus.ALREADY_IN_ANKI -> AnkiPanelNotice(DesktopStrings.ankiAlreadyThere)
        // AnkiConnect is the direct path and it is not there: the card waits in the queue **and**
        // the same card is written where any Anki can import it, in one step. The good case is not
        // turned into two steps, and the failure is not a dead end.
        AnkiSendStatus.QUEUED -> AnkiPanelNotice(DesktopStrings.ankiQueued(result.detail) + written(fallback(note)))
        // The queue could not be written at all: the TSV lives in the same folder, so it could not be
        // written either. Trying anyway only promised a file that is not there.
        AnkiSendStatus.NOT_SAVED -> AnkiPanelNotice(DesktopStrings.ankiNotSaved)
    }
}

/** The second half of the notice, when the card also went into the `.txt`; nothing when it did not. */
private fun written(path: String?): String =
    if (path.isNullOrBlank()) "" else "\n" + DesktopStrings.ankiTsvSaved(path)

/**
 * The card a per-word button makes.
 *
 * The quick dictionary and the hover card have no recognized sentence to keep — the word is all the
 * context there is — so the sentence field stays empty instead of repeating the word as if it were
 * its own example.
 */
internal fun wordNote(match: TokenMatch): AnkiNote = AnkiNote.word(match, sentence = "")
