package dev.yabai.ocr.core.anki

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The TSV the fallback saves (A8).
 *
 * Anki reads the file by columns and lines, so the two things worth holding down are that a row has
 * the five fields in the note type's order and that nothing inside a field can pretend to be a
 * column or a line. The HTML is kept on purpose: the import dialog is told to allow it.
 */
class AnkiTsvTest {

    private fun note(vararg fields: Pair<String, String>) = AnkiNote(linkedMapOf(*fields))

    @Test
    fun `a row is the five fields in the note type's order, whatever order they were built in`() {
        val row = AnkiTsv.row(
            note(
                AnkiFields.SOURCE to "Jitendex · 28/11/2026",
                AnkiFields.WORD to "食べる",
                AnkiFields.MEANING to "comer",
                AnkiFields.SENTENCE to "食べました",
                AnkiFields.READING to "たべる",
            ),
        )

        assertEquals("食べる\tたべる\tcomer\t食べました\tJitendex · 28/11/2026", row)
        assertEquals("four tabs make five columns", 4, row.count { it == '\t' })
    }

    @Test
    fun `an empty field is an empty cell and the columns do not shift`() {
        val row = AnkiTsv.row(
            note(
                AnkiFields.WORD to "食べる",
                AnkiFields.READING to "たべる",
                AnkiFields.MEANING to "comer",
                AnkiFields.SENTENCE to "",
                AnkiFields.SOURCE to "Jitendex · 28/11/2026",
            ),
        )

        assertEquals("食べる\tたべる\tcomer\t\tJitendex · 28/11/2026", row)
        assertEquals("the empty field invented a column", 4, row.count { it == '\t' })
    }

    @Test
    fun `a tab or a newline inside a field does not start a column or a note`() {
        val row = AnkiTsv.row(note(AnkiFields.WORD to "a\tb\r\nc\nd"))

        // The trace of the newline is a <br>, the tag the cards already use: a raw newline would end
        // the note, and a tab would start a column.
        assertEquals("a b<br>c<br>d\t\t\t\t", row)
        assertTrue("a newline survived into the row", !row.contains('\n'))
        assertEquals("a tab survived into the row", 4, row.count { it == '\t' })
    }

    @Test
    fun `the ruby of a card survives, because the import is told to allow HTML`() {
        val card = AnkiNote(
            linkedMapOf(
                AnkiFields.WORD to "<ruby>食<rt>た</rt></ruby>べました",
                AnkiFields.READING to "たべる",
            ),
        )

        assertEquals(
            "<ruby>食<rt>た</rt></ruby>べました\tたべる\t\t\t",
            AnkiTsv.row(card),
        )
    }

    @Test
    fun `a file is one line per card`() {
        val file = AnkiTsv.file(
            listOf(
                note(AnkiFields.WORD to "食べる"),
                note(AnkiFields.WORD to "飲む"),
            ),
        )

        assertEquals("食べる\t\t\t\t\n飲む\t\t\t\t\n", file)
        assertEquals(2, file.count { it == '\n' })
    }
}
