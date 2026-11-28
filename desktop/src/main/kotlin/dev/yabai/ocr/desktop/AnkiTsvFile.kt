package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.anki.AnkiTsv
import java.awt.Desktop
import java.io.File

/**
 * The way out when AnkiConnect is not answering (A8).
 *
 * The card is appended to a `.txt` in the app's folder — the same folder the queue and the settings
 * live in, so a backup of one carries all three. Nothing here talks to Anki: the import (tabs as the
 * separator, «Allow HTML in fields») is the user's step, and it is the same file every time, so a
 * batch of cards imports in one go.
 *
 * The folder is opened for the first card of the session only ([AnkiFallbackReveal]): while Anki
 * stays closed every send fails, and a file-manager window per card would pile up on the screen —
 * the file and the queue already guarantee the card. Nothing goes on the clipboard: the text the
 * user had copied is theirs.
 *
 * Every step fails softly: a folder that cannot be written or a file manager that is not there must
 * not turn the notice into a crash, and the card is still in the queue either way.
 */
internal object AnkiTsvFile {
    const val FILE_NAME = "yabai-anki.txt"

    private val reveal = AnkiFallbackReveal { file ->
        runCatching { Desktop.getDesktop().open(file.parentFile) }
    }

    /** Appends [note] as one row; null when the folder or the file could not be written. */
    fun save(note: AnkiNote, folder: File = defaultDesktopHome()): File? = runCatching {
        folder.mkdirs()
        val file = File(folder, FILE_NAME)
        file.appendText(AnkiTsv.row(note) + "\n")
        file
    }.getOrNull()

    /**
     * The row appended and, on the first failure of the session, the folder opened.
     *
     * [announce] is the one gesture of this fallback, and it is a parameter so a test can prove the
     * rest of the path — that nothing goes on the clipboard — without a file-manager window.
     */
    fun export(
        note: AnkiNote,
        folder: File = defaultDesktopHome(),
        announce: (File) -> Unit = reveal::once,
    ): String? {
        val file = save(note, folder) ?: return null
        announce(file)
        return file.absolutePath
    }
}

/**
 * Opens the card's folder on the first failed send, and only on the first (A8).
 *
 * Opening it is how the user learns where `yabai-anki.txt` is without a search. Repeating that on
 * every card Anki could not take adds a window on top of a notice that already names the path.
 */
internal class AnkiFallbackReveal(private val reveal: (File) -> Unit) {
    private var revealed = false

    fun once(file: File) {
        if (revealed) return
        revealed = true
        reveal(file)
    }
}
