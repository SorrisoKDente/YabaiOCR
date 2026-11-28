package dev.yabai.ocr.desktop

import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.anki.AnkiTsv
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

/**
 * The way out when AnkiConnect is not answering (A8).
 *
 * The card is appended to a `.txt` in the app's folder — the same folder the queue and the settings
 * live in, so a backup of one carries all three — the line is put on the clipboard, and the folder
 * is opened so the file is found without a search. Nothing here talks to Anki: the import
 * (tabs as the separator, «Allow HTML in fields») is the user's step, and it is the same file every
 * time, so a batch of cards imports in one go.
 *
 * Every step fails softly: a folder that cannot be written or a file manager that is not there must
 * not turn the notice into a crash, and the card is still in the queue either way.
 */
internal object AnkiTsvFile {
    const val FILE_NAME = "yabai-anki.txt"

    /** Appends [note] as one row; null when the folder or the file could not be written. */
    fun save(note: AnkiNote, folder: File = defaultDesktopHome()): File? = runCatching {
        folder.mkdirs()
        val file = File(folder, FILE_NAME)
        file.appendText(AnkiTsv.row(note) + "\n")
        file
    }.getOrNull()

    /** The same row on the clipboard, so it can be pasted without importing the file. */
    fun copy(note: AnkiNote) {
        runCatching {
            val selection = StringSelection(AnkiTsv.row(note))
            Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
        }
    }

    /** Opens the folder the file is in; a machine with no file manager is not an error. */
    fun reveal(file: File) {
        runCatching { Desktop.getDesktop().open(file.parentFile) }
    }

    /**
     * Everything the fallback promises, in one call: the row appended, the text copied and the
     * folder opened. Returns the path for the notice, or null when the file could not be written.
     */
    fun export(note: AnkiNote, folder: File = defaultDesktopHome()): String? {
        val file = save(note, folder) ?: return null
        copy(note)
        reveal(file)
        return file.absolutePath
    }
}
