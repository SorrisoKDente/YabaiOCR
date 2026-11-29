package dev.yabai.ocr.desktop

import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import kotlin.math.roundToInt

/**
 * Where a reading is drawn when the picker explains the text on screen.
 *
 * Ruby is set the way Japanese typesetting sets it: a small reading **above** a run of horizontal
 * text, centred on the run, and a small column **to the right** of a run of vertical text, one
 * kana under the other (in vertical Japanese the reading is printed in the gutter to the right,
 * which is also the side the eye leaves the column on).
 */
data class RubySpot(
    /** Left of the reading when [stacked], the centre of the run when it is not. */
    val x: Float,
    /** Top of the reading. */
    val y: Float,
    /** Font size in canvas pixels. */
    val size: Float,
    val stacked: Boolean,
)

object PickerRuby {

    /** Below this the reading is a smear: a smear is worse than no reading at all. */
    const val MIN_SIZE_PX = 7f

    /**
     * Ruby stops being ruby and becomes noise above this fraction of the glyph. The mobile picker
     * uses the same ratio, so the desktop and the phone set the same reading the same size.
     */
    const val SIZE_RATIO = 0.55f

    /** Air between the run and its reading, in canvas pixels. */
    const val GAP = 1f

    /** Air kept between the reading and the text it steps away from. */
    private const val AIR = 1f

    /**
     * How much thicker than the page's glyphs a box may be and still be a printed reading.
     *
     * A reading is a thin line of kana set beside its kanji: a glyph thick, no more. A line the
     * recogniser reports without its own geometry arrives with its **paragraph's** box instead (see
     * `LensResultBuilder`), and that box can span a whole balloon — blocking it would take every
     * reading inside the balloon out of the ruby (R68).
     *
     * Measured on the reported page: its printed readings are 9–10 px thick against a 17 px glyph
     * (0.6), and the paragraph box that fell back for one of them is 74 px (4.4×). The limit sits
     * between the two, with room for a page set in a larger ruby than the body text.
     */
    private const val MAX_READING_THICKNESS = 1.6f

    /**
     * The boxes of the printed readings the recogniser saw as lines of their own, for the ruby to
     * stay off.
     *
     * The picker cannot tell a printed reading from another column of text, and it does not need to:
     * every kana line it can see is text on the page, and the dictionary's ruby must step aside
     * there. What it must not block is a box that is not a line — [pieces] give the page's own glyph
     * size (their median thickness), and a kana box much thicker than that is a paragraph box. With
     * no pieces there is nothing to compare against, and every kana line is kept.
     */
    fun readingBoxes(kana: List<Rectangle>, pieces: List<Rectangle>): List<Rectangle> {
        if (kana.isEmpty() || pieces.isEmpty()) return kana
        val glyph = pieces.map { minOf(it.width, it.height) }.sorted()[pieces.size / 2]
        val limit = glyph * MAX_READING_THICKNESS
        return kana.filter { minOf(it.width, it.height) <= limit }
    }

    /**
     * Outline thickness for a reading, in canvas pixels.
     *
     * Fixed at 2.6 px the outline swallowed a shrunk 7–9 px kana, closing counters and turning the
     * reading into a dark blob. Scaled to the font it stays a contrast edge at every size.
     */
    fun outlineWidth(size: Float): Float = (size * 0.10f).coerceIn(1.0f, 2.5f)

    /**
     * The places for every reading of one line, laid out as one strip with **one size**.
     *
     * Placing each reading on its own let two readings of the same column collide: a compound read
     * by four kana beside two kanji is taller than the space those kanji take, so it ran into the
     * next compound's reading and the page's own kanji cut it (脳内 のうない over 威力図 せいりょくず).
     * The kana of the whole line are packed one after the other from the character each reading
     * belongs to, so a short reading gives back the space a long neighbour needs.
     *
     * The size is the glyph's own, shrunk when the kana would not fit the line, but never below
     * [MIN_SIZE_PX]: a line whose kana do not fit even then still draws, with the strip running past
     * the end of the line — the bottom of a column, the right of a row — because losing the reading
     * is worse. Empty only when there is nothing to place or the glyphs themselves are too small to
     * read. A single reading keeps [spot]'s rule, with no neighbour to share the line with.
     */
    fun spots(
        spans: List<Rectangle>,
        vertical: Boolean,
        characters: List<Int>,
        blocked: List<Rectangle> = emptyList(),
        pageWidth: Float = Float.POSITIVE_INFINITY,
        pageHeight: Float = Float.POSITIVE_INFINITY,
    ): List<RubySpot> {
        if (spans.isEmpty()) return emptyList()
        if (spans.size == 1) {
            return listOfNotNull(
                spot(spans.first(), vertical, characters.firstOrNull() ?: 0, blocked, pageWidth, pageHeight),
            )
        }
        if (spans.size != characters.size) return emptyList()
        if (characters.any { it <= 0 }) return emptyList()

        val full = if (vertical) spans.minOf { it.width } * SIZE_RATIO else spans.minOf { it.height } * SIZE_RATIO
        if (full < MIN_SIZE_PX) return emptyList()

        val lineStart = if (vertical) spans.minOf { it.y }.toFloat() else spans.minOf { it.x }.toFloat()
        val lineEnd = if (vertical) {
            spans.maxOf { it.y + it.height }.toFloat()
        } else {
            spans.maxOf { it.x + it.width }.toFloat()
        }
        val anchors = spans.map { if (vertical) it.y.toFloat() else it.x.toFloat() }
        val suffix = IntArray(spans.size + 1)
        for (index in spans.indices.reversed()) suffix[index] = suffix[index + 1] + characters[index]
        // The room the kana from this reading on have left, per kana: the tightest one wins.
        val room = spans.indices.minOf { (lineEnd - anchors[it]) / suffix[it] }
        // A line whose kana do not fit even at the smallest legible size still draws: the strip may
        // run past the end of the line — the bottom of a column, the right of a row — which is
        // better than the whole line losing its reading.
        val size = minOf(full, room).coerceAtLeast(MIN_SIZE_PX)

        /** Where each reading starts along the line at [at], packed in order and never overlapping. */
        fun positions(at: Float): FloatArray {
            val out = FloatArray(spans.size)
            var cursor = lineStart
            for (index in spans.indices) {
                val span = spans[index]
                val desired = if (vertical) {
                    anchors[index]
                } else {
                    span.x + span.width / 2f - at * characters[index] / 2f
                }
                val start = maxOf(desired, cursor)
                out[index] = start
                cursor = start + at * characters[index]
            }
            return out
        }

        fun band(at: Float): Pair<Float, Float> {
            val starts = positions(at)
            return starts.first() to starts.last() + at * characters.last()
        }

        if (vertical) {
            fun attempt(at: Float, x: Float): List<RubySpot>? {
                val starts = positions(at)
                val clampedX = x.coerceIn(0f, (pageWidth - at).coerceAtLeast(0f))
                val out = starts.indices.map {
                    RubySpot(x = clampedX, y = starts[it], size = at, stacked = true)
                }
                return out.takeIf { spots ->
                    spots.indices.all { spots[it].isFree(characters[it], blocked) }
                }
            }

            val right = spans.maxOf { it.x + it.width }.toFloat()
            val (bandTop, bandBottom) = band(size)
            attempt(size, right + spans.first().width * 0.15f)?.let { return it }
            shrunkToFit(size, freeWidth(blocked, right, toRight = true, bandTop, bandBottom))
                ?.let { fitted -> attempt(fitted, right + AIR)?.let { return it } }
            flushToFit(size, freeWidth(blocked, right, toRight = true, bandTop, bandBottom))
                ?.let { fitted -> attempt(fitted, right)?.let { return it } }

            val left = spans.minOf { it.x }.toFloat()
            attempt(size, left - spans.first().width * 0.15f - size)?.let { return it }
            shrunkToFit(size, freeWidth(blocked, left, toRight = false, bandTop, bandBottom))
                ?.let { fitted -> attempt(fitted, left - AIR - fitted)?.let { return it } }
            flushToFit(size, freeWidth(blocked, left, toRight = false, bandTop, bandBottom))
                ?.let { fitted -> attempt(fitted, left - fitted)?.let { return it } }
            return emptyList()
        }

        fun attempt(at: Float, y: Float): List<RubySpot>? {
            val starts = positions(at)
            val clampedY = y.coerceIn(0f, (pageHeight - at).coerceAtLeast(0f))
            val out = starts.indices.map {
                val width = at * characters[it]
                RubySpot(
                    x = (starts[it] + width / 2f).coerceIn(
                        width / 2f,
                        (pageWidth - width / 2f).coerceAtLeast(width / 2f),
                    ),
                    y = clampedY,
                    size = at,
                    stacked = false,
                )
            }
            return out.takeIf { spots ->
                spots.indices.all { spots[it].isFree(characters[it], blocked) }
            }
        }

        val (bandLeft, bandRight) = band(size)
        attempt(size, spans.first().y - size - GAP)?.let { return it }
        shrunkToFit(size, freeHeight(blocked, spans.minOf { it.y }.toFloat(), toBottom = false, bandLeft, bandRight))
            ?.let { fitted -> attempt(fitted, spans.first().y - fitted - GAP)?.let { return it } }
        flushToFit(size, freeHeight(blocked, spans.minOf { it.y }.toFloat(), toBottom = false, bandLeft, bandRight))
            ?.let { fitted -> attempt(fitted, spans.first().y.toFloat() - fitted)?.let { return it } }
        attempt(size, spans.first().y + spans.first().height + GAP)?.let { return it }
        shrunkToFit(
            size,
            freeHeight(blocked, spans.maxOf { it.y + it.height }.toFloat(), toBottom = true, bandLeft, bandRight),
        )?.let { fitted -> attempt(fitted, spans.first().y + spans.first().height + GAP)?.let { return it } }
        flushToFit(
            size,
            freeHeight(blocked, spans.maxOf { it.y + it.height }.toFloat(), toBottom = true, bandLeft, bandRight),
        )?.let { fitted -> attempt(fitted, (spans.first().y + spans.first().height).toFloat())?.let { return it } }
        return emptyList()
    }

    /**
     * Where to draw [characters] kana for a run, or null when there is no room for even a small
     * reading on either side.
     *
     * [span] is the part of the line the reading covers, already in canvas coordinates; [vertical]
     * says which side the reading goes to; [blocked] are the boxes of every other piece of text on
     * the page. The reading never covers them: it tries its full size on the ruby side, then the
     * same size on the other side, and when a gutter is narrower it **shrinks** into whatever room
     * is left, down to [MIN_SIZE_PX] (R57, R58).
     */
    fun spot(
        span: Rectangle,
        vertical: Boolean,
        characters: Int,
        blocked: List<Rectangle> = emptyList(),
        pageWidth: Float = Float.POSITIVE_INFINITY,
        pageHeight: Float = Float.POSITIVE_INFINITY,
    ): RubySpot? {
        if (characters <= 0 || span.width <= 0 || span.height <= 0) return null

        if (vertical) {
            // As thick as the run's glyphs. Dividing by the number of kana made a short run with a
            // long reading a third of the size of a two-kana reading in the same gutter — the
            // «same space, much smaller» readers saw (R60, R63). The stack may run past the run's
            // own stretch; the blocked boxes still keep it off the neighbouring text.
            val size = span.width * SIZE_RATIO
            if (size < MIN_SIZE_PX) return null
            fun placed(at: Float, x: Float): RubySpot? {
                val stackHeight = at * characters
                val clampedX = x.coerceIn(0f, (pageWidth - at).coerceAtLeast(0f))
                val clampedY = span.y.toFloat().coerceIn(0f, (pageHeight - stackHeight).coerceAtLeast(0f))
                return RubySpot(x = clampedX, y = clampedY, size = at, stacked = true)
                    .takeIf { it.isFree(characters, blocked) }
            }

            val right = span.x + span.width
            val bandTop = span.y.toFloat().coerceIn(0f, (pageHeight - size * characters).coerceAtLeast(0f))
            val bandBottom = bandTop + size * characters
            placed(size, right + span.width * 0.15f)?.let { return it }
            shrunkToFit(size, freeWidth(blocked, right.toFloat(), toRight = true, bandTop, bandBottom))
                ?.let { fitted -> placed(fitted, right + AIR)?.let { return it } }
            flushToFit(size, freeWidth(blocked, right.toFloat(), toRight = true, bandTop, bandBottom))
                ?.let { fitted -> placed(fitted, right.toFloat())?.let { return it } }

            placed(size, span.x - span.width * 0.15f - size)?.let { return it }
            shrunkToFit(size, freeWidth(blocked, span.x.toFloat(), toRight = false, bandTop, bandBottom))
                ?.let { fitted -> placed(fitted, span.x - AIR - fitted)?.let { return it } }
            flushToFit(size, freeWidth(blocked, span.x.toFloat(), toRight = false, bandTop, bandBottom))
                ?.let { fitted -> placed(fitted, span.x - fitted)?.let { return it } }
            return null
        }

        val size = span.height * SIZE_RATIO
        if (size < MIN_SIZE_PX) return null
        val centre = span.x + span.width / 2f
        fun placed(at: Float, y: Float): RubySpot? {
            val stackWidth = at * characters
            val clampedX = centre.coerceIn(stackWidth / 2f, (pageWidth - stackWidth / 2f).coerceAtLeast(stackWidth / 2f))
            val clampedY = y.coerceIn(0f, (pageHeight - at).coerceAtLeast(0f))
            return RubySpot(x = clampedX, y = clampedY, size = at, stacked = false)
                .takeIf { it.isFree(characters, blocked) }
        }
        val bandLeft = centre - size * characters / 2f
        val bandRight = centre + size * characters / 2f

        placed(size, span.y - size - GAP)?.let { return it }
        shrunkToFit(size, freeHeight(blocked, span.y.toFloat(), toBottom = false, bandLeft, bandRight))
            ?.let { fitted -> placed(fitted, span.y - fitted - GAP)?.let { return it } }
        flushToFit(size, freeHeight(blocked, span.y.toFloat(), toBottom = false, bandLeft, bandRight))
            ?.let { fitted -> placed(fitted, span.y.toFloat() - fitted)?.let { return it } }
        placed(size, span.y + span.height + GAP)?.let { return it }
        shrunkToFit(size, freeHeight(blocked, (span.y + span.height).toFloat(), toBottom = true, bandLeft, bandRight))
            ?.let { fitted -> placed(fitted, span.y + span.height + GAP)?.let { return it } }
        flushToFit(size, freeHeight(blocked, (span.y + span.height).toFloat(), toBottom = true, bandLeft, bandRight)        )?.let { fitted -> placed(fitted, (span.y + span.height).toFloat())?.let { return it } }
        return null
    }

    /**
     * The reading shrunk to [free] room, leaving [AIR] of clear space on each side, or null when not
     * even [MIN_SIZE_PX] fits there. Unlimited room keeps the full [size].
     *
     * The room is measured across the reading's **full-size** box: every smaller reading sits inside
     * it (a narrower line stays centred on the same characters), so one measurement covers them all.
     */
    private fun shrunkToFit(size: Float, free: Float): Float? =
        if (!free.isFinite()) size else minOf(size, free - 2f * AIR).takeIf { it >= MIN_SIZE_PX }

    /**
     * The reading squeezed into [free] room with no air at all, when the air is all that keeps it
     * out, or null when that is not the case (or no longer legible).
     *
     * A middle column of a balloon has the page's own layout to fit into: the gap between two
     * columns is as wide as the furigana a Japanese editor sets there — narrower than the reading
     * plus its air, wide enough for the reading itself. Refusing that gap left every column that is
     * not at the edge of a balloon without ruby (R68).
     */
    private fun flushToFit(size: Float, free: Float): Float? =
        if (!free.isFinite()) null else minOf(size, free).takeIf { it < size && it >= MIN_SIZE_PX }

    /** Room from [edge] to the nearest box on that side, across [bandTop, bandBottom). */
    private fun freeWidth(
        blocked: List<Rectangle>,
        edge: Float,
        toRight: Boolean,
        bandTop: Float,
        bandBottom: Float,
    ): Float {
        var nearest = if (toRight) Float.POSITIVE_INFINITY else Float.NEGATIVE_INFINITY
        for (box in blocked) {
            if (box.y + box.height <= bandTop || box.y >= bandBottom) continue
            if (toRight) {
                if (box.x >= edge) nearest = minOf(nearest, box.x.toFloat())
            } else {
                if (box.x + box.width <= edge) nearest = maxOf(nearest, (box.x + box.width).toFloat())
            }
        }
        if (!nearest.isFinite()) return Float.POSITIVE_INFINITY
        return if (toRight) nearest - edge else edge - nearest
    }

    /** Room from [edge] to the nearest box above or below, across [bandLeft, bandRight). */
    private fun freeHeight(
        blocked: List<Rectangle>,
        edge: Float,
        toBottom: Boolean,
        bandLeft: Float,
        bandRight: Float,
    ): Float {
        var nearest = if (toBottom) Float.POSITIVE_INFINITY else Float.NEGATIVE_INFINITY
        for (box in blocked) {
            if (box.x + box.width <= bandLeft || box.x >= bandRight) continue
            if (toBottom) {
                if (box.y >= edge) nearest = minOf(nearest, box.y.toFloat())
            } else {
                if (box.y + box.height <= edge) nearest = maxOf(nearest, (box.y + box.height).toFloat())
            }
        }
        if (!nearest.isFinite()) return Float.POSITIVE_INFINITY
        return if (toBottom) nearest - edge else edge - nearest
    }

    /** The room the reading will take: as thick as one glyph, as long as its kana. */
    private fun RubySpot.area(characters: Int): Rectangle = if (stacked) {
        Rectangle(
            x.roundToInt(),
            y.roundToInt(),
            size.roundToInt().coerceAtLeast(1),
            (size * characters).roundToInt().coerceAtLeast(1),
        )
    } else {
        val width = (size * characters).roundToInt().coerceAtLeast(1)
        Rectangle(
            (x - width / 2f).roundToInt(),
            y.roundToInt(),
            width,
            size.roundToInt().coerceAtLeast(1),
        )
    }

    private fun RubySpot.isFree(characters: Int, blocked: List<Rectangle>): Boolean {
        val area = area(characters)
        return blocked.none { it.intersects(area) }
    }
}

object PickerLabels {

    /** Room between the box and the strip, and between two strips. */
    const val GAP = 6

    /** How many strips away from its box a crowded strip may go before trying the next side. */
    private const val MAX_STEPS = 24

    /**
     * Where the readable strip of a block goes, given the room on screen.
     *
     * To the **right** of the box when it fits — the side the eye leaves a column of vertical text
     * on —, then to the left, then below, then above, clamped to the screen in every case. A strip
     * that overlaps another block is worse than one pushed along its side, and a strip drawn half
     * off-screen is worse than both, so a crowded strip first steps away from its own box and only
     * then gives up the side.
     */
    fun place(
        box: Rectangle,
        strip: Dimension,
        screen: Dimension,
        taken: List<Rectangle> = emptyList(),
    ): Point {
        val width = strip.width.coerceAtLeast(1)
        val height = strip.height.coerceAtLeast(1)

        // Anchored corner of each side, and whether crowding moves the strip sideways.
        val sides = listOf(
            Side(box.x + box.width + GAP, box.y, sideways = false),
            Side(box.x - GAP - width, box.y, sideways = false),
            Side(box.x, box.y + box.height + GAP, sideways = true),
            Side(box.x, box.y - GAP - height, sideways = true),
        )

        for (side in sides) {
            for (offset in offsets()) {
                val step = if (side.sideways) width + GAP else height + GAP
                val left = side.left + if (side.sideways) offset * step else 0
                val top = side.top + if (side.sideways) 0 else offset * step
                if (left < 0 || top < 0 || left + width > screen.width || top + height > screen.height) {
                    continue
                }
                val rect = Rectangle(left, top, width, height)
                if (taken.any { it.intersects(rect) }) continue
                return Point(left, top)
            }
        }

        // Crowded everywhere: the plain rule, clamped, so a strip is never lost.
        val left = when {
            box.x + box.width + GAP + width <= screen.width -> box.x + box.width + GAP
            box.x - GAP - width >= 0 -> box.x - GAP - width
            else -> box.x
        }
        val top = when {
            box.x + box.width + GAP + width <= screen.width || box.x - GAP - width >= 0 -> box.y
            box.y + box.height + GAP + height <= screen.height -> box.y + box.height + GAP
            else -> box.y - GAP - height
        }
        return Point(
            left.coerceIn(0, (screen.width - width).coerceAtLeast(0)),
            top.coerceIn(0, (screen.height - height).coerceAtLeast(0)),
        )
    }

    /** 0, +1, −1, +2, −2… — strips stack downwards first, which is how a list reads. */
    private fun offsets(): IntArray {
        val steps = IntArray(MAX_STEPS * 2 + 1)
        steps[0] = 0
        for (step in 1..MAX_STEPS) {
            steps[step * 2 - 1] = step
            steps[step * 2] = -step
        }
        return steps
    }

    private data class Side(val left: Int, val top: Int, val sideways: Boolean)
}
