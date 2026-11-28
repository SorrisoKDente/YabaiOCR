package dev.yabai.ocr.core.anki

/**
 * The card as a TSV line, for the Anki import dialog (A8).
 *
 * The fields keep their HTML — a `<ruby>` survives the import when the dialog is told to allow HTML
 * in the fields — so a card that went this way looks like the one AnkiConnect would have created.
 * What cannot survive a tab-separated line is the line itself: a tab inside a field would start a
 * new column and a newline would start a new note, so the first becomes a space and the second a
 * `<br>`, which the import turns back into a line break. A field with nothing in it is an empty
 * cell, never a placeholder, because a made-up value would land in the note.
 */
object AnkiTsv {

    /** One card: the five fields of the note type, in the order Anki shows them, one per column. */
    fun row(note: AnkiNote): String =
        AnkiFields.ORDER.joinToString("\t") { name -> cell(note.field(name)) }

    /** One row per card, each on its own line: what the `.txt` holds. */
    fun file(notes: List<AnkiNote>): String = notes.joinToString("") { row(it) + "\n" }

    /**
     * A field as one cell: no tab, no raw newline, and nothing added to what the card says.
     *
     * A line break inside a field becomes `<br>` — the same tag the card already uses — because a raw
     * newline would end the note and the rest of the card would import as the next one. A tab becomes
     * a space, for the same reason on the other axis: it would start a new column.
     */
    fun cell(field: String): String = field
        .trim()
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace("\n", "<br>")
        .replace('\t', ' ')
}
