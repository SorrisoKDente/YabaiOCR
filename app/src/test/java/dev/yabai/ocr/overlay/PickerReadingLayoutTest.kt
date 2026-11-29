package dev.yabai.ocr.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where a reading is drawn over the page, and where the readable strip of a balloon goes.
 *
 * The two rules come straight from how Japanese typesetting does it, and from what the user asked
 * for: the reading of a **column** is a small stack of kana in the gutter to its right, the reading
 * of a **row** is a small line above it. The numbers are the screen's, not a fixture's: a column of
 * manga text is about 30 px thick on a 1080p phone and a sentence is a few hundred pixels long.
 */
class PickerReadingLayoutTest {

    @Test
    fun `a reading of a column goes to the right, stacked`() {
        val spot = RubyLayout.spot(
            left = 100f, top = 200f, width = 30f, height = 138f,
            vertical = true, from = 0f, to = 0.25f, characters = 2,
        )!!
        // One glyph thick, and a little clear of the column so it does not sit on the glyphs.
        assertEquals(134.5f, spot.x, 0.001f)
        assertEquals(200f, spot.y, 0.001f)
        assertEquals(16.5f, spot.size, 0.001f)
        assertTrue(spot.stacked)
    }

    /**
     * R67: two readings of one column used to be placed on their own, each as long as its kana:
     * のうない over 脳内 ran past the two kanji and せいりょくず started on top of it, cutting the
     * first reading in half. They now share one size and are packed one after the other.
     */
    @Test
    fun `two readings of one column share a size and never step on each other`() {
        val spots = RubyLayout.spots(
            left = 0f, top = 0f, width = 30f, height = 150f,
            vertical = true,
            readings = listOf(
                RubyLayout.LineReading(from = 0f, to = 0.4f, characters = 4),
                RubyLayout.LineReading(from = 0.4f, to = 1f, characters = 6),
            ),
        )

        assertEquals(2, spots.size)
        assertEquals(15f, spots[0].size, 0.001f)
        assertEquals(spots[0].size, spots[1].size, 0.001f)
        assertEquals(0f, spots[0].y, 0.001f)
        // The first stack is four kana of 15 px, so the second starts where it ends, at its anchor.
        assertEquals(60f, spots[1].y, 0.001f)
    }

    /** A line whose kana do not fit at the glyph size shrinks every reading of it together. */
    @Test
    fun `a line with more kana than space shrinks all its readings together`() {
        val spots = RubyLayout.spots(
            left = 0f, top = 0f, width = 30f, height = 120f,
            vertical = true,
            readings = listOf(
                RubyLayout.LineReading(from = 0f, to = 0.5f, characters = 4),
                RubyLayout.LineReading(from = 0.5f, to = 1f, characters = 6),
            ),
        )

        assertEquals(2, spots.size)
        assertEquals(10f, spots[0].size, 0.001f)
        assertEquals(spots[0].size, spots[1].size, 0.001f)
        assertEquals(60f, spots[1].y, 0.001f)
        assertTrue(spots[1].y + spots[1].size * 6 <= 120f)
    }

    /**
     * A line too short for even the smallest legible ruby used to lose all of it. The floor is the
     * legibility size; the strip is allowed to run past the end of the column instead.
     */
    @Test
    fun `a line too short for the smallest reading still draws it past the column`() {
        val spots = RubyLayout.spots(
            left = 0f, top = 0f, width = 30f, height = 60f,
            vertical = true,
            readings = listOf(
                RubyLayout.LineReading(from = 0f, to = 0.5f, characters = 4),
                RubyLayout.LineReading(from = 0.5f, to = 1f, characters = 6),
            ),
        )

        assertEquals(2, spots.size)
        // 7 px is the smallest reading the layout draws; 10 kana of it need 70 px in a 60 px column.
        assertEquals(listOf(7f, 7f), spots.map { it.size })
        assertEquals(30f, spots.last().y, 0.001f)
        assertTrue("a tira tem de passar do fim da coluna", spots.last().y + spots.last().size * 6 > 60f)
    }

    /** The floor is not a vertical rule: a row keeps its ruby too instead of losing the line. */
    @Test
    fun `a row too narrow for the smallest reading still draws it past the row`() {
        val spots = RubyLayout.spots(
            left = 0f, top = 0f, width = 60f, height = 40f,
            vertical = false,
            readings = listOf(
                RubyLayout.LineReading(from = 0f, to = 0.5f, characters = 4),
                RubyLayout.LineReading(from = 0.5f, to = 1f, characters = 6),
            ),
        )

        assertEquals(2, spots.size)
        // 7 px is the smallest reading drawn; the second one ends at 71 px of a 60 px row.
        assertEquals(listOf(7f, 7f), spots.map { it.size })
        assertEquals(15f, spots.first().x, 0.001f)
        assertTrue(
            "a tira tem de passar do fim da linha",
            spots.last().x + spots.last().size * 6 / 2f > 60f,
        )
    }

    /** Glyphs too small for a legible reading get none: the floor must not enlarge ruby. */
    @Test
    fun `a line of glyphs too thin for ruby is left without readings`() {
        val spots = RubyLayout.spots(
            left = 0f, top = 0f, width = 10f, height = 120f,
            vertical = true,
            readings = listOf(
                RubyLayout.LineReading(from = 0f, to = 0.5f, characters = 4),
                RubyLayout.LineReading(from = 0.5f, to = 1f, characters = 6),
            ),
        )

        assertTrue(spots.isEmpty())
    }

    @Test
    fun `a reading of a row goes above, centred on its characters`() {
        val spot = RubyLayout.spot(
            left = 100f, top = 300f, width = 200f, height = 40f,
            vertical = false, from = 0.25f, to = 0.75f, characters = 2,
        )!!
        assertEquals(200f, spot.x, 0.001f)
        assertEquals(278f, spot.y, 0.001f)
        assertEquals(22f, spot.size, 0.001f)
        assertTrue(!spot.stacked)
    }

    @Test
    fun `a five-kana reading beside two kanji fits the column instead of the two characters`() {
        val spot = RubyLayout.spot(
            left = 0f, top = 0f, width = 30f, height = 138f,
            vertical = true, from = 0.2f, to = 0.4f, characters = 5,
        )!!
        // Thin as the glyphs, not as the two characters it reads.
        assertEquals(16.5f, spot.size, 0.001f)
        assertEquals(27.6f, spot.y, 0.001f)
    }

    @Test
    fun `a reading near the bottom is pulled up inside the column`() {
        val spot = RubyLayout.spot(
            left = 0f, top = 0f, width = 30f, height = 138f,
            vertical = true, from = 0.9f, to = 1f, characters = 5,
        )!!
        // 5 kana at 16.5 px need 82.5 px, so the top moves up to keep the stack inside the column.
        assertEquals(55.5f, spot.y, 0.001f)
    }

    /**
     * R58: a narrow gutter is not a dead end. The reading shrinks into it instead of disappearing,
     * and stays clear of the next column.
     */
    @Test
    fun `a narrow gutter shrinks the reading instead of dropping it`() {
        val blocked = listOf(RubyBox(141f, 190f, 180f, 350f)) // 11 px of gutter
        val spot = RubyLayout.spot(
            left = 100f, top = 200f, width = 30f, height = 138f,
            vertical = true, from = 0f, to = 0.25f, characters = 2,
            blocked = blocked,
        )!!

        // The 16.5 px reading does not fit, but 9 px do; it hugs the column with 1 px of air.
        assertEquals(9f, spot.size, 0.001f)
        assertEquals(131f, spot.x, 0.001f)
        assertTrue(spot.stacked)
    }

    /**
     * R68: the gap between two columns of a balloon is a printed kana wide — narrower than the
     * reading plus its air, wide enough for the reading itself. It used to be refused, and every
     * column that is not at the edge of a balloon stayed without ruby while the edge ones had it.
     */
    @Test
    fun `a gutter the reading only fits without air still gets it`() {
        val blocked = listOf(RubyBox(138f, 190f, 180f, 350f)) // 8 px of gutter
        val spot = RubyLayout.spot(
            left = 100f, top = 200f, width = 30f, height = 138f,
            vertical = true, from = 0f, to = 0.25f, characters = 2,
            blocked = blocked,
        )!!

        // 16.5 px with 1 px of air needs 18.5 of the 8 available; the reading itself fits.
        assertEquals(8f, spot.size, 0.001f)
        assertEquals(130f, spot.x, 0.001f)
        assertTrue("o rubi encosta na coluna vizinha", spot.x + spot.size <= 138f)
    }

    /** R68: the same gap, in a line whose kana share one strip. */
    @Test
    fun `a line in a tight gutter still draws all its readings in it`() {
        val spots = RubyLayout.spots(
            left = 0f, top = 0f, width = 30f, height = 150f,
            vertical = true,
            readings = listOf(
                RubyLayout.LineReading(from = 0f, to = 0.4f, characters = 4),
                RubyLayout.LineReading(from = 0.4f, to = 1f, characters = 6),
            ),
            blocked = listOf(RubyBox(38f, 0f, 200f, 400f)), // 8 px of gutter
        )

        assertEquals(2, spots.size)
        assertEquals(listOf(8f, 8f), spots.map { it.size })
        for (spot in spots) {
            assertEquals(30f, spot.x, 0.001f)
            assertTrue("o rubi encosta na coluna vizinha", spot.x + spot.size <= 38f)
        }
        // Each stack starts at the character it reads; the shared size keeps them in the gap.
        assertEquals(60f, spots[1].y, 0.001f)
    }

    /**
     * R60: a column's ruby keeps its size whatever the length of the reading.
     *
     * The size was `min(width × 0.55, height / kana)`: a single kanji whose reading has three kana
     * came out at a third of the size of a two-kana reading in the same gutter, which the reader
     * saw as «the same column, the same space, much smaller».
     */
    @Test
    fun `a long reading of a short column keeps the ruby size`() {
        val spot = RubyLayout.spot(
            left = 0f, top = 0f, width = 30f, height = 34f,
            vertical = true, from = 0f, to = 1f, characters = 3,
        )!!

        assertEquals(16.5f, spot.size, 0.001f)
    }

    /** The pushed-up placement at the end of a column still uses the measured band. */
    @Test
    fun `a reading at the end of a column shrinks and stays inside it`() {
        val blocked = listOf(RubyBox(141f, 0f, 200f, 200f)) // 11 px of gutter, whole column height
        val spot = RubyLayout.spot(
            left = 100f, top = 0f, width = 30f, height = 138f,
            vertical = true, from = 0.9f, to = 1f, characters = 2,
            blocked = blocked,
        )!!

        assertEquals(9f, spot.size, 0.001f)
        assertEquals(120f, spot.y, 0.001f) // 138 − 9 × 2, not the requested 0.9 × 138
        assertEquals(131f, spot.x, 0.001f)
    }

    /** A full-size reading may sit closer than the usual 15% offset to avoid the next column. */
    @Test
    fun `a full-size reading hugs the column when the usual offset does not fit`() {
        val blocked = listOf(RubyBox(149f, 190f, 200f, 350f))
        val spot = RubyLayout.spot(
            left = 100f, top = 200f, width = 30f, height = 138f,
            vertical = true, from = 0f, to = 0.25f, characters = 2,
            blocked = blocked,
        )!!

        assertEquals(16.5f, spot.size, 0.001f)
        assertEquals(131f, spot.x, 0.001f)
    }

    @Test
    fun `a row shrinks upward when the line above is close`() {
        val blocked = listOf(RubyBox(100f, 250f, 300f, 290f)) // 10 px above the row
        val spot = RubyLayout.spot(
            left = 100f, top = 300f, width = 200f, height = 40f,
            vertical = false, from = 0.25f, to = 0.75f, characters = 2,
            blocked = blocked,
        )!!

        assertEquals(8f, spot.size, 0.001f)
        assertEquals(292f, spot.y, 0.001f)
    }

    /** Only when neither gutter has room for a legible reading is none drawn. */
    @Test
    fun `a reading disappears only when both gutters are too narrow`() {
        val blocked = listOf(
            RubyBox(130f, 190f, 136f, 350f),
            RubyBox(82f, 190f, 95f, 350f),
        )
        assertNull(
            RubyLayout.spot(
                left = 100f, top = 200f, width = 30f, height = 138f,
                vertical = true, from = 0f, to = 0.25f, characters = 2,
                blocked = blocked,
            ),
        )
    }

    /** R57: a reading does not cover the column beside the one it belongs to. */
    @Test
    fun `a reading steps to the left gutter when the right one is another column`() {
        val blocked = listOf(RubyBox(134.5f, 190f, 170f, 340f))
        val spot = RubyLayout.spot(
            left = 100f, top = 200f, width = 30f, height = 138f,
            vertical = true, from = 0f, to = 0.25f, characters = 2,
            blocked = blocked,
        )!!

        assertEquals(100f - 30f * 0.15f - 16.5f, spot.x, 0.001f)
        assertEquals(200f, spot.y, 0.001f)
    }

    @Test
    fun `a reading of a row goes below when the line above is taken`() {
        val blocked = listOf(RubyBox(178f, 270f, 240f, 300f))
        val spot = RubyLayout.spot(
            left = 100f, top = 300f, width = 200f, height = 40f,
            vertical = false, from = 0.25f, to = 0.75f, characters = 2,
            blocked = blocked,
        )!!

        assertEquals(340f, spot.y, 0.001f)
    }

    @Test
    fun `a reading with both sides covered is not drawn at all`() {
        val blocked = listOf(RubyBox(0f, 0f, 600f, 900f))
        assertNull(
            RubyLayout.spot(
                left = 100f, top = 200f, width = 30f, height = 138f,
                vertical = true, from = 0f, to = 0.25f, characters = 2,
                blocked = blocked,
            ),
        )
    }

    @Test
    fun `a column too thin for a legible reading gets none`() {
        assertNull(
            RubyLayout.spot(
                left = 0f, top = 0f, width = 10f, height = 138f,
                vertical = true, from = 0f, to = 1f, characters = 2,
            ),
        )
    }

    @Test
    fun `a reading with nothing to sit on gets no spot`() {
        assertNull(
            RubyLayout.spot(
                left = 0f, top = 0f, width = 30f, height = 0f,
                vertical = true, from = 0f, to = 1f, characters = 2,
            ),
        )
    }

    @Test
    fun `the strip goes to the right of the balloon when there is room`() {
        val chip = LabelLayout.chip(
            boxLeft = 100, boxTop = 300, boxRight = 200, boxBottom = 500,
            width = 220, height = 90, screenWidth = 600, screenHeight = 900,
        )
        assertEquals(Chip(left = 206, top = 300), chip)
    }

    @Test
    fun `the strip goes to the left when the right is off screen`() {
        val chip = LabelLayout.chip(
            boxLeft = 400, boxTop = 300, boxRight = 500, boxBottom = 500,
            width = 220, height = 90, screenWidth = 600, screenHeight = 900,
        )
        assertEquals(Chip(left = 174, top = 300), chip)
    }

    @Test
    fun `the strip goes below when neither side fits`() {
        val chip = LabelLayout.chip(
            boxLeft = 40, boxTop = 300, boxRight = 540, boxBottom = 500,
            width = 220, height = 90, screenWidth = 600, screenHeight = 900,
        )
        assertEquals(Chip(left = 40, top = 506), chip)
    }

    @Test
    fun `the strip never leaves the screen`() {
        val chip = LabelLayout.chip(
            boxLeft = 40, boxTop = 10, boxRight = 540, boxBottom = 60,
            width = 220, height = 90, screenWidth = 200, screenHeight = 100,
        )
        assertTrue(chip.left in 0..0)
        assertTrue(chip.top in 0..10)
    }

    /** Two balloons one above the other both want the gutter on their right (R12). */
    @Test
    fun `a strip does not land on the strip already placed`() {
        val first = LabelLayout.chip(
            boxLeft = 100, boxTop = 300, boxRight = 200, boxBottom = 340,
            width = 220, height = 90, screenWidth = 600, screenHeight = 900,
        )
        val taken = listOf(Strip(first.left, first.top, first.left + 220, first.top + 90))

        val second = LabelLayout.chip(
            boxLeft = 100, boxTop = 320, boxRight = 200, boxBottom = 360,
            width = 220, height = 90, screenWidth = 600, screenHeight = 900,
            taken = taken,
        )

        assertTrue(
            "the second strip lands on the first: $first and $second",
            !Strip(second.left, second.top, second.left + 220, second.top + 90).intersects(taken.first()),
        )
        assertEquals("the strip left the gutter it belongs to", first.left, second.left)
    }

    /** A page of balloons in one column: every strip on screen, no two on top of each other. */
    @Test
    fun `a crowded page still gets every strip on screen`() {
        val placed = ArrayList<Strip>()
        // The balloons are closer together (30 px) than the strips are tall (40 px), so every strip
        // after the first has to move out of the way to fit.
        val tops = listOf(20, 50, 80, 110, 140, 170)

        for (top in tops) {
            val chip = LabelLayout.chip(
                boxLeft = 60, boxTop = top, boxRight = 160, boxBottom = top + 30,
                width = 220, height = 40, screenWidth = 600, screenHeight = 900,
                taken = placed,
            )
            placed += Strip(chip.left, chip.top, chip.left + 220, chip.top + 40)
        }

        for (i in placed.indices) {
            assertTrue(
                "strip $i is off screen: ${placed[i]}",
                placed[i].left >= 0 && placed[i].top >= 0 &&
                    placed[i].right <= 600 && placed[i].bottom <= 900,
            )
            for (j in i + 1 until placed.size) {
                assertTrue(
                    "strips $i and $j are on top of each other: ${placed[i]} and ${placed[j]}",
                    !placed[i].intersects(placed[j]),
                )
            }
        }
    }
}
