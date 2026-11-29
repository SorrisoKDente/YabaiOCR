package dev.yabai.ocr.core.lens

import dev.yabai.ocr.core.jp.JapaneseText
import dev.yabai.ocr.core.layout.ReadingOrder

/** Image bytes already encoded for transport, plus the dimensions they really have. */
class EncodedImage(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val mime: String = "image/png",
)

/** Axis-aligned box in pixels, relative to the image that was submitted. */
data class PixelBox(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
}

/**
 * A stretch of a line the page itself already prints a reading over, in characters.
 *
 * The picker draws readings from the dictionary, and a line that already carries a printed reading is
 * left alone — drawing one over it would double the ruby and cover the print. [start] is the first
 * character and [count] how many it spans. The stretch also says which line the page annotates, even
 * when the dictionary only offers readings for other characters of it (R68).
 */
data class PrintedReading(val start: Int, val count: Int)

/**
 * The readings worth drawing for a piece: none at all when the page already prints its furigana.
 *
 * A line the page annotates loses **every** reading the dictionary would draw on it, not only the
 * ones over the printed characters. The recogniser does not always report each printed reading as a
 * line of its own, and there is no second source of truth at this level: on the reported page the
 * print gives こざかしい over 小賢 and やつ over 奴, Lens returned only the first as a line, so 奴 kept
 * its dictionary reading (やつ) and it was drawn on top of the printed one. A line whose furigana the
 * page sets is set by the page; a second reading on it is the duplication the reader reported (R68).
 *
 * The cost is a line printed with ruby on some characters and not others: its remaining dictionary
 * readings are lost. Manga sets the ruby of a whole column, so the page is the better authority
 * whenever it annotates one.
 */
fun <T> List<T>.withoutPrintedReadings(printed: List<PrintedReading>): List<T> =
    if (printed.isEmpty()) this else emptyList()

/** A recognised line as the UI shows it, with the readings the page prints moved onto its text. */
data class NormalizedLine(val text: String, val printed: List<PrintedReading>)

/**
 * The line as it goes to the picker: normalised, trimmed, and with the printed stretches moved onto
 * the characters that were kept.
 *
 * The marks are character offsets into the line as the engine reported it, and the text the UI shows
 * is not the same string: `JapaneseText.normalize` drops the spaces a recogniser puts between two
 * Japanese characters, and the engines trim the line. Either one changes the length, and throwing
 * the marks away whenever that happened — what both engines did before R68 — left the picker with
 * nothing to skip, so it drew its dictionary ruby on top of the print on exactly the lines a
 * recogniser had spaced out.
 *
 * A stretch whose characters were all dropped (a reading placed over a separator) is left out: it
 * no longer covers anything the user can see.
 */
fun normalizedLine(raw: String, printed: List<PrintedReading>): NormalizedLine {
    val trace = JapaneseText.normalizeTrace(raw)
    val first = trace.text.indexOfFirst { !it.isWhitespace() }
    if (first < 0) return NormalizedLine("", emptyList())
    var last = trace.text.length
    while (last > first && trace.text[last - 1].isWhitespace()) last--
    val text = trace.text.substring(first, last)
    if (printed.isEmpty()) return NormalizedLine(text, emptyList())

    val moved = printed.mapNotNull { reading ->
        val end = reading.start + reading.count
        var from = -1
        var to = -1
        for (index in first until last) {
            val character = trace.origin[index]
            if (character < reading.start || character >= end) continue
            if (from < 0) from = index
            to = index
        }
        if (from < 0) null else PrintedReading(from - first, to - from + 1)
    }
    return NormalizedLine(text, moved.distinct())
}

/**
 * For each line, the characters the page itself prints a reading over, found by geometry alone.
 *
 * Lens reports a reading as a line of its own and [RubyGeometry] ties it back to the characters it
 * reads. PP-OCR and ML Kit report the same shape for the lines their detectors find, so the same
 * rule answers for them: an offline page also keeps the picker's ruby off its printed furigana
 * (R64). What no rule can see is a reading merged into the line's own box — there the engine hands
 * over one line and there is nothing to leave unannotated.
 *
 * The value is keyed by the index of the line in [lines]; a line with no reading over it has no
 * entry.
 */
fun printedReadingsOf(lines: List<Pair<String, PixelBox?>>): Map<Int, List<PrintedReading>> =
    RubyGeometry.matches(lines)
        .groupBy({ it.base }, { it.ruby })
        .mapValues { (_, rubies) -> rubies.map { PrintedReading(it.start, it.count) } }

/** A recognised line of text plus where it sits in the submitted image. */
data class LensSegment(
    val text: String,
    val box: PixelBox?,
    /** The stretches of [text] the page already prints a reading over, if any. */
    val printed: List<PrintedReading> = emptyList(),
)

/**
 * One text block — in manga, one speech balloon — plus where it sits.
 *
 * This is what the on-screen picker offers: Lens splits a page down to single columns, and a column
 * is too thin to tap and only a fragment of a sentence. [lines] are those columns as Lens reported
 * them, [pieces] the same columns with their boxes, in reading order, and [text] is them joined back
 * into the sentence they make up.
 */
data class LensBlock(
    val text: String,
    val lines: List<String>,
    val box: PixelBox?,
    /**
     * The columns (or rows) of the block with their boxes, readings excluded and in reading order.
     * Whoever draws a reading where the text is — beside a column, above a row — needs to know where
     * each stretch of the sentence was printed.
     */
    val pieces: List<LensSegment> = emptyList(),
)

data class LensResult(
    /** BCP-47-ish language reported by Lens, e.g. "ja". Empty when unknown. */
    val language: String,
    val segments: List<LensSegment>,
    /** One entry per paragraph, in reading order. */
    val blocks: List<LensBlock>,
    /** Wall-clock duration of the whole round trip, for the UI. */
    val elapsedMs: Long,
) {
    val isEmpty: Boolean get() = segments.none { it.text.isNotBlank() }

    /**
     * Lines joined in reading order.
     *
     * The order comes from the boxes, not from the list: Lens reports the columns of a vertical page
     * in its own arrangement, and the panel printed «え入れる。» *above* «…血の絨毯がまた誰かを迎» — the
     * sentence cut and its second half shown first. [ReadingOrder] is the rule the blocks are built
     * with as well.
     */
    fun joinLines(): String {
        val lines = segments.filter { it.text.isNotBlank() }
        if (lines.size < 2) return lines.joinToString("\n") { it.text }
        return ReadingOrder.order(lines.map { it.box })
            .joinToString("\n") { lines[it].text }
    }
}

class LensException(
    message: String,
    val httpStatus: Int = -1,
    /**
     * Value of the `Retry-After` header in seconds, when the server sent one.
     *
     * Google only sends this on the responses that refuse us (429/403); a successful call carries
     * no rate-limit information at all.
     */
    val retryAfterSeconds: Int? = null,
    override val cause: Throwable? = null,
) : RuntimeException(message, cause)
