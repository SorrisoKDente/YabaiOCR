package dev.yabai.ocr.core.anki

import dev.yabai.ocr.core.dict.DictionaryEntry
import dev.yabai.ocr.core.dict.JitendexSample
import dev.yabai.ocr.core.dict.TokenMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The card keeps the text the user saw, not the dictionary's spelling: the ruby goes over the
 * surface, and a reading that does not line up is left out instead of being pinned to a character
 * that is not in the sentence.
 */
class AnkiNoteTest {

    private fun match(
        surface: String,
        start: Int = 0,
        term: String = surface,
        reading: String = "たべる",
        definition: String = "comer",
        tags: String = "v1",
        dictionary: String = "Jitendex",
    ) = TokenMatch(
        surface = surface,
        start = start,
        end = start + surface.length,
        entry = DictionaryEntry(
            term = term,
            reading = reading,
            tags = tags,
            rulesFlags = 0,
            score = 1,
            definition = definition,
        ),
        dictionaryTitle = dictionary,
        reasons = emptyList(),
    )

    @Test
    fun `the word field rubies the kanji of the surface, not of the dictionary form`() {
        val note = AnkiNote.word(
            match("食べました", start = 2, term = "食べる"),
            "私は食べました。",
            "27/11/2026",
        )

        assertEquals(
            "<ruby>食<rt>た</rt></ruby>べました",
            note.field(AnkiFields.WORD),
        )
        assertEquals("たべる", note.field(AnkiFields.READING))
        assertTrue(
            "the sentence does not bold the word as it was read",
            note.field(AnkiFields.SENTENCE).contains("<b>食べました</b>"),
        )
        assertEquals("Jitendex · 27/11/2026", note.field(AnkiFields.SOURCE))
    }

    @Test
    fun `a definition with markup characters is escaped`() {
        val note = AnkiNote.word(
            match("食べる", definition = "comer <verbo> & « comer»"),
            "食べる",
            "27/11/2026",
        )

        assertEquals(
            "comer &lt;verbo&gt; &amp; « comer»<br><i>v1</i>",
            note.field(AnkiFields.MEANING),
        )
    }

    @Test
    fun `a word with no reading is written without ruby`() {
        val note = AnkiNote.word(match("食べる", reading = ""), "食べる", "27/11/2026")

        assertEquals("食べる", note.field(AnkiFields.WORD))
        assertEquals("", note.field(AnkiFields.READING))
    }

    @Test
    fun `an old form whose kanji are not in the surface gets no ruby`() {
        // The entry is 両膝; the sentence printed 兩膝 (R46e). Pinning りょうひざ to 兩 would teach
        // a reading for a character that is not the one in the entry.
        val note = AnkiNote.word(
            match("兩膝", term = "両膝", reading = "りょうひざ"),
            "兩膝が痛い。",
            "27/11/2026",
        )

        assertEquals("兩膝", note.field(AnkiFields.WORD))
    }

    @Test
    fun `the sentence card puts the whole sentence on the front`() {
        val text = "私は食べました。"
        val note = AnkiNote.sentence(
            text,
            listOf(match("食べました", start = 2, term = "食べる")),
            "27/11/2026",
        )

        // The front is `Palavra`; it used to carry only the first matched word, so the card asked
        // the reader a word instead of the sentence it was made from.
        assertEquals("私は<b>食べました</b>。", note.field(AnkiFields.WORD))
        assertEquals("", note.field(AnkiFields.SENTENCE))
        assertEquals("<b><ruby>食<rt>た</rt></ruby>べました</b><br>comer", note.field(AnkiFields.MEANING))
        assertEquals("Jitendex · 27/11/2026", note.field(AnkiFields.SOURCE))
    }

    /**
     * The sentence card's back is the panel's word list, not a pile of definitions: every meaning
     * sits under the word it belongs to, in the order the sentence prints them.
     */
    @Test
    fun `the sentence card puts every meaning under its own word`() {
        val note = AnkiNote.sentence(
            "私は食べました。職員さんに聞きました。",
            listOf(
                match("食べました", start = 2, term = "食べる", definition = "comer"),
                match("聞きました", start = 11, term = "聞く", reading = "きく", definition = "ouvir"),
            ),
            "27/11/2026",
        )

        assertEquals(
            "<b><ruby>食<rt>た</rt></ruby>べました</b><br>comer<br><br>" +
                "<b><ruby>聞<rt>き</rt></ruby>きました</b><br>ouvir",
            note.field(AnkiFields.MEANING),
        )
    }

    /** A word the panel matched twice in one sentence is written once, not once per occurrence. */
    @Test
    fun `the same word twice in a sentence is one meaning`() {
        val note = AnkiNote.sentence(
            "食べました。また食べました。",
            listOf(
                match("食べました", start = 0, term = "食べる"),
                match("食べました", start = 6, term = "食べる"),
            ),
            "27/11/2026",
        )

        assertEquals("<b><ruby>食<rt>た</rt></ruby>べました</b><br>comer", note.field(AnkiFields.MEANING))
    }

    /**
     * The translation the panel shows under the sentence travels with the card, under the Japanese
     * text: it used to be left behind, and a card with the example and no translation cannot be
     * studied.
     */
    @Test
    fun `the card carries the sentence translation under the Japanese text`() {
        val word = AnkiNote.word(
            match("食べました", start = 2, term = "食べる"),
            "私は食べました。",
            "27/11/2026",
            translation = "Eu comi.",
        )
        assertEquals("私は<b>食べました</b>。<br>Eu comi.", word.field(AnkiFields.SENTENCE))

        val sentence = AnkiNote.sentence(
            "私は食べました。",
            listOf(match("食べました", start = 2, term = "食べる")),
            "27/11/2026",
            translation = "Eu comi.\nObrigado.",
        )
        // The sentence is the front of the card, and `{{FrontSide}}` already prints it on the back:
        // `Frase` carries the translation alone, instead of the sentence a second time.
        assertEquals("私は<b>食べました</b>。", sentence.field(AnkiFields.WORD))
        assertEquals("Eu comi.<br>Obrigado.", sentence.field(AnkiFields.SENTENCE))
    }

    /** A card with no recognized sentence gets no translation: it belongs to a sentence. */
    @Test
    fun `a translation without a sentence is not written on the card`() {
        val note = AnkiNote.word(
            match("食べる"),
            "",
            "27/11/2026",
            translation = "comer",
        )

        assertEquals("", note.field(AnkiFields.SENTENCE))
    }

    /**
     * The Jitendex example and its translation, as the real entry renders them, reach the card whole.
     *
     * The two cards carry the meaning by different paths — the word card escapes the stored
     * definition line by line, the sentence card writes the pair — and the `→` line used to be the
     * part a card could lose without anyone noticing.
     */
    @Test
    fun `a jitendex example keeps its translation on both cards`() {
        val sample = JitendexSample.DEFINITION
        val spoken = match(
            "呼ばれる",
            term = "呼ばれる",
            reading = "よばれる",
            definition = sample,
        )
        val word = AnkiNote.word(spoken, "私の名前が暗闇の中で二度呼ばれるのが聞こえた。", "27/11/2026")
        val sentence = AnkiNote.sentence(
            "私の名前が暗闇の中で二度呼ばれるのが聞こえた。",
            listOf(spoken),
            "27/11/2026",
        )

        for (note in listOf(word, sentence)) {
            val meaning = note.field(AnkiFields.MEANING)
            assertTrue(
                "the example sentence is not on the card: $meaning",
                meaning.contains("例 私の名前が暗闇の中で二度呼ばれるのが聞こえた。"),
            )
            assertTrue(
                "the translation of the example is not on the card: $meaning",
                meaning.contains("<br>→ I heard my name called twice in the dark."),
            )
        }
    }

    @Test
    fun `the plain text twin drops the markup and the empty fields`() {
        val note = AnkiNote.word(match("食べました", term = "食べる"), "私は食べました。", "27/11/2026")
        val plain = AnkiHtml.plain(note)

        // The word is written as the sentence prints it, once: the reading of a <rt> must not be
        // spliced into it («食たべました»), which is what a note field would otherwise receive.
        assertTrue("the plain word kept its reading inside it: $plain", plain.startsWith("食べました"))
        assertTrue("the plain word was doubled: $plain", !plain.contains("食たべました"))
        assertTrue("the ruby markup survived the plain text", !plain.contains("<ruby>"))
        assertTrue("the bold markup survived the plain text", !plain.contains("<b>"))
        assertTrue(plain.contains("私は食べました。"))
        assertTrue("an empty field was printed", !plain.contains("\n\n"))
    }
}
