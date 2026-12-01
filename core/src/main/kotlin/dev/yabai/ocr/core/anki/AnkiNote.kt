package dev.yabai.ocr.core.anki

import dev.yabai.ocr.core.dict.TokenMatch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * The fields of the `Yabai` note type, in the order the Anki shows them.
 *
 * The names are part of the note type that the desktop client creates (and that the card template
 * refers to), so they are data here, not strings spread through the two senders.
 */
object AnkiFields {
    const val WORD = "Palavra"
    const val READING = "Leitura"
    const val MEANING = "Significado"
    const val SENTENCE = "Frase"
    const val SOURCE = "Fonte"

    val ORDER = listOf(WORD, READING, MEANING, SENTENCE, SOURCE)
}

/**
 * One card, already rendered, ready to be handed to Anki or AnkiDroid.
 *
 * The card is the same concept on both platforms, so the model lives in `:core`; what differs is
 * only the adapter that submits it. HTML fields are produced here — with the ruby on the word — so
 * the two adapters cannot disagree about what a card looks like.
 */
data class AnkiNote(
    val fields: Map<String, String>,
    val tags: List<String> = emptyList(),
) {
    /**
     * The front field — the word on a word card, the whole sentence on a sentence card.
     *
     * It is also what makes two cards the same card: the queue and the de-duplication key on it.
     */
    val firstField: String get() = fields[AnkiFields.WORD].orEmpty()

    fun field(name: String): String = fields[name].orEmpty()

    companion object {
        private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

        /** The date the card was made, as the `Fonte` field prints it. */
        fun today(): String = LocalDate.now().format(DATE)

        /**
         * A card for one word of a sentence.
         *
         * [sentence] is the recognized text the match came from; [translation] is the translation the
         * panel shows under it, blank when the app has none (the desktop has no translation step).
         * [date] is injected so the test does not depend on the clock.
         */
        fun word(
            match: TokenMatch,
            sentence: String,
            date: String = today(),
            translation: String = "",
        ): AnkiNote {
            val entry = match.entry
            val fields = linkedMapOf(
                AnkiFields.WORD to head(match),
                AnkiFields.READING to AnkiHtml.escape(entry.reading),
                AnkiFields.MEANING to AnkiHtml.definition(entry.definition, entry.tags),
                AnkiFields.SENTENCE to sentenceWithTranslation(
                    AnkiHtml.boldAt(sentence, match.start, match.end),
                    translation,
                ),
                AnkiFields.SOURCE to AnkiHtml.escape(source(match.dictionaryTitle, date)),
            )
            return AnkiNote(fields)
        }

        /**
         * A card for the whole recognized sentence: the sentence on the front, its words on the back.
         *
         * The two cards share one template, whose front is `Palavra`, and that is what the two
         * fields are shaped around here. The front is the sentence itself, with its first matched
         * word in bold: a sentence card is read from the context, and the answers belong to the
         * back. `Frase` carries the translation alone — the Japanese is already the front, and
         * `{{FrontSide}}` prints it again at the top of the back — where a word card, whose front is
         * the word, puts the sentence there with the translation under it.
         *
         * The meaning is the panel's word list written out: each word on a line of its own with
         * **its** meaning under it, in the sentence's order — a list of bare definitions left the
         * reader guessing which meaning belonged to which word.
         */
        fun sentence(
            text: String,
            matches: List<TokenMatch>,
            date: String = today(),
            translation: String = "",
        ): AnkiNote {
            val ordered = matches.sortedBy { it.start }
            val first = ordered.firstOrNull()
            val meaning = ordered
                .filter { it.entry.definition.isNotBlank() }
                .distinctBy { it.surface to it.entry.definition }
                .joinToString("<br><br>") { meaningPair(it) }
            val dictionaries = ordered
                .map { it.dictionaryTitle }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(", ")

            val fields = linkedMapOf(
                AnkiFields.WORD to AnkiHtml.boldAt(text, first?.start ?: -1, first?.end ?: -1),
                AnkiFields.READING to AnkiHtml.escape(first?.entry?.reading.orEmpty()),
                AnkiFields.MEANING to meaning,
                AnkiFields.SENTENCE to AnkiHtml.lines(translation),
                AnkiFields.SOURCE to AnkiHtml.escape(source(dictionaries, date)),
            )
            return AnkiNote(fields)
        }

        /**
         * The word as the sentence prints it, with the reading over the kanji when they line up.
         *
         * Shared by the two cards so a card's `Palavra` and the word at the head of a meaning pair
         * cannot disagree about the ruby.
         */
        private fun head(match: TokenMatch): String {
            val surface = match.surface.ifBlank { match.entry.term }
            return AnkiHtml.ruby(surface, match.entry.term, match.entry.reading)
                ?: AnkiHtml.escape(surface)
        }

        /** One word above its meaning, as the panel's word list reads: the head, then the senses. */
        private fun meaningPair(match: TokenMatch): String =
            "<b>" + head(match) + "</b><br>" + AnkiHtml.lines(match.entry.definition)

        /**
         * The word card's `Frase`: the sentence with the translation under it.
         *
         * A translation without a sentence is dropped: it belongs to a sentence, and a card with no
         * recognized text (a search, the quick dictionary) has nothing for it to translate.
         */
        private fun sentenceWithTranslation(sentence: String, translation: String): String {
            val line = AnkiHtml.lines(translation)
            return if (sentence.isBlank() || line.isBlank()) sentence else "$sentence<br>$line"
        }

        private fun source(dictionary: String, date: String): String =
            listOf(dictionary.trim(), date).filter { it.isNotBlank() }.joinToString(" · ")
    }
}
