package dev.yabai.ocr.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.io.File

/**
 * Where the picker draws a reading and where it puts the readable strip.
 *
 * Both rules are the mobile ones, and both are silent when wrong: a reading a few pixels off sits
 * on the next kanji, and a strip that leaves the screen is simply not read. The tests pin the side
 * chosen, the size of the ruby and the clamping.
 */
class PickerReadingsTest {

    @Test
    fun `ruby sits above a horizontal run, centred on it`() {
        val spot = PickerRuby.spot(Rectangle(100, 100, 60, 40), vertical = false, characters = 2)!!

        assertEquals(130f, spot.x, 0.01f)              // centre of the run
        assertEquals(40 * 0.55f, spot.size, 0.01f)     // no taller than the glyphs
        assertEquals(100f - spot.size - PickerRuby.GAP, spot.y, 0.01f)
        assertEquals(false, spot.stacked)
    }

    /**
     * R67: two readings of one column used to be placed on their own, each as long as its kana:
     * のうない over 脳内 ran past the two kanji and せいりょくず started on top of it, cutting the
     * first reading in half. They now share one size and are packed one after the other.
     */
    @Test
    fun `two readings of one column share a size and never step on each other`() {
        val spots = PickerRuby.spots(
            spans = listOf(Rectangle(0, 0, 30, 60), Rectangle(0, 60, 30, 90)),
            vertical = true,
            characters = listOf(4, 6),
        )

        assertEquals(2, spots.size)
        assertEquals(15f, spots[0].size, 0.01f)
        assertEquals(spots[0].size, spots[1].size, 0.01f)
        assertEquals(0f, spots[0].y, 0.01f)
        // The first stack is four kana of 15 px, so the second starts where it ends, at its anchor.
        assertEquals(60f, spots[1].y, 0.01f)
    }

    /** A line whose kana do not fit at the glyph size shrinks every reading of it together. */
    @Test
    fun `a line with more kana than space shrinks all its readings together`() {
        val spots = PickerRuby.spots(
            spans = listOf(Rectangle(0, 0, 30, 60), Rectangle(0, 60, 30, 60)),
            vertical = true,
            characters = listOf(4, 6),
        )

        assertEquals(2, spots.size)
        assertEquals(10f, spots[0].size, 0.01f)
        assertEquals(spots[0].size, spots[1].size, 0.01f)
        assertEquals(60f, spots[1].y, 0.01f)
        assertTrue(spots[1].y + spots[1].size * 6 <= 120f)
    }

    /**
     * A line too short for even the smallest legible ruby used to lose all of it. The floor is the
     * legibility size; the strip is allowed to run past the end of the column instead.
     */
    @Test
    fun `a line too short for the smallest reading still draws it past the column`() {
        val spots = PickerRuby.spots(
            spans = listOf(Rectangle(0, 0, 30, 30), Rectangle(0, 30, 30, 30)),
            vertical = true,
            characters = listOf(4, 6),
        )

        assertEquals(2, spots.size)
        // 7 px is the smallest reading the layout draws; 10 kana of it need 70 px in a 60 px column.
        assertEquals(listOf(7f, 7f), spots.map { it.size })
        assertEquals(30f, spots.last().y, 0.01f)
        assertTrue("a tira tem de passar do fim da coluna", spots.last().y + spots.last().size * 6 > 60f)
    }

    /** The floor is not a vertical rule: a row keeps its ruby too instead of losing the line. */
    @Test
    fun `a row too narrow for the smallest reading still draws it past the row`() {
        val spots = PickerRuby.spots(
            spans = listOf(Rectangle(0, 0, 30, 40), Rectangle(30, 0, 30, 40)),
            vertical = false,
            characters = listOf(4, 6),
        )

        assertEquals(2, spots.size)
        // 7 px is the smallest reading drawn; the second one ends at 71 px of a 60 px row.
        assertEquals(listOf(7f, 7f), spots.map { it.size })
        assertEquals(15f, spots.first().x, 0.01f)
        assertTrue(
            "a tira tem de passar do fim da linha",
            spots.last().x + spots.last().size * 6 / 2f > 60f,
        )
    }

    /** Glyphs too small for a legible reading get none: the floor must not enlarge ruby. */
    @Test
    fun `a line of glyphs too thin for ruby is left without readings`() {
        val spots = PickerRuby.spots(
            spans = listOf(Rectangle(0, 0, 10, 60), Rectangle(0, 60, 10, 60)),
            vertical = true,
            characters = listOf(4, 6),
        )

        assertTrue(spots.isEmpty())
    }

    @Test
    fun `ruby of vertical text goes to the right gutter, stacked`() {
        val spot = PickerRuby.spot(Rectangle(100, 100, 30, 120), vertical = true, characters = 3)!!

        assertTrue(spot.stacked)
        assertEquals((100 + 30) + 30 * 0.15f, spot.x, 0.01f)
        assertEquals(100f, spot.y, 0.01f)
        // The run is tall and narrow, so the width is what limits the reading here.
        assertEquals(16.5f, spot.size, 0.01f)
    }

    /**
     * R63: the desktop used to divide the size by the number of kana, so a short run with a long
     * reading shrank to a third of the same reading beside a tall run. The mobile picker dropped
     * that cap in R60; the desktop now matches it, and the stack may run past the run instead.
     */
    @Test
    fun `a short run keeps the reading size instead of squeezing it by the run height`() {
        val spot = PickerRuby.spot(Rectangle(0, 0, 60, 30), vertical = true, characters = 3)!!

        assertEquals(60f * PickerRuby.SIZE_RATIO, spot.size, 0.01f)
    }

    /**
     * R63 edge: the taller stack must still step aside for the line below instead of covering it.
     * The reading does not fit the right gutter, but the left one is free.
     */
    @Test
    fun `a reading taller than its run steps aside instead of covering the line below`() {
        val spot = PickerRuby.spot(
            Rectangle(100, 100, 30, 30),
            vertical = true,
            characters = 3,
            blocked = listOf(Rectangle(130, 140, 50, 40)),
        )!!

        assertEquals(100f - 30f * 0.15f - 16.5f, spot.x, 0.01f)
    }

    /**
     * R63 edge: a reading at the page edge no longer spills outside the canvas.
     */
    @Test
    fun `a reading at the page edge stays inside the canvas`() {
        val spot = PickerRuby.spot(
            Rectangle(100, 280, 30, 30),
            vertical = true,
            characters = 3,
            pageWidth = 200f,
            pageHeight = 300f,
        )!!

        assertEquals(134.5f, spot.x, 0.01f)
        assertEquals(250.5f, spot.y, 0.01f)
    }

    /** R63: a fixed outline swallowed small readings; it now follows the font size. */
    @Test
    fun `the reading outline follows the font size`() {
        assertTrue(
            "a small reading gets an outline as thick as the glyph: ${PickerRuby.outlineWidth(4f)}",
            PickerRuby.outlineWidth(4f) < 2f,
        )
        assertEquals(1.65f, PickerRuby.outlineWidth(16.5f), 0.001f)
    }

    /**
     * R58: a narrow gutter is not a dead end. The reading shrinks into it instead of disappearing,
     * and stays clear of the next column.
     */
    @Test
    fun `a narrow gutter shrinks the reading instead of dropping it`() {
        val spot = PickerRuby.spot(
            Rectangle(100, 100, 30, 120),
            vertical = true,
            characters = 3,
            blocked = listOf(Rectangle(141, 95, 40, 130)), // 11 px of gutter
        )!!

        // The 16.5 px reading does not fit, but 9 px do; it hugs the run with 1 px of air.
        assertEquals(9f, spot.size, 0.01f)
        assertEquals(131f, spot.x, 0.01f)
        assertTrue(spot.stacked)
    }

    /**
     * R68: the gap between two columns of a balloon is a printed kana wide — narrower than the
     * reading plus its air, wide enough for the reading itself. It used to be refused, and every
     * column that is not at the edge of a balloon stayed without ruby.
     */
    @Test
    fun `a gutter the reading only fits without air still gets it`() {
        val spot = PickerRuby.spot(
            Rectangle(100, 100, 30, 120),
            vertical = true,
            characters = 3,
            blocked = listOf(Rectangle(138, 95, 50, 130)), // 8 px of gutter
        )!!

        // 16.5 px with 1 px of air needs 18.5 of the 8 available; the reading itself fits.
        assertEquals(8f, spot.size, 0.01f)
        assertEquals(130f, spot.x, 0.01f)
        assertTrue("o rubi encosta na coluna vizinha", spot.x + spot.size <= 138f)
    }

    /** R68: the same gap, in a line whose kana share one strip. */
    @Test
    fun `a line in a tight gutter still draws all its readings in it`() {
        val spots = PickerRuby.spots(
            spans = listOf(Rectangle(0, 0, 30, 60), Rectangle(0, 60, 30, 90)),
            vertical = true,
            characters = listOf(4, 6),
            blocked = listOf(Rectangle(38, 0, 200, 400)), // 8 px of gutter
        )

        assertEquals(2, spots.size)
        assertEquals(listOf(8f, 8f), spots.map { it.size })
        for (spot in spots) {
            assertEquals(30f, spot.x, 0.01f)
            assertTrue("o rubi encosta na coluna vizinha", spot.x + spot.size <= 38f)
        }
        // Each stack starts at the character it reads; the shared size keeps them in the gap.
        assertEquals(60f, spots[1].y, 0.01f)
    }

    /** A full-size reading may sit closer than the usual 15% offset to avoid the next column. */
    @Test
    fun `a full-size reading hugs the run when the usual offset does not fit`() {
        val spot = PickerRuby.spot(
            Rectangle(100, 100, 30, 120),
            vertical = true,
            characters = 3,
            blocked = listOf(Rectangle(149, 95, 50, 130)),
        )!!

        assertEquals(16.5f, spot.size, 0.01f)
        assertEquals(131f, spot.x, 0.01f)
    }

    /**
     * R68, on the reported page's own numbers: 接触を図るとは with the page's せっしょく / はか printed
     * to its left. Lens reported that reading as a line but the geometry did not attach it — the
     * piece carries no mark — so the printed kana themselves are what keeps the dictionary ruby off
     * it: the right gutter is the next column (4 px), the left one is the print.
     */
    @Test
    fun `ruby keeps off a printed reading the marks could not attach`() {
        val spots = PickerRuby.spots(
            spans = listOf(Rectangle(311, 374, 14, 30), Rectangle(311, 419, 14, 16)),
            vertical = true,
            characters = listOf(5, 2),
            blocked = listOf(
                Rectangle(259, 434, 17, 104), // 小賢しい奴め
                Rectangle(297, 373, 9, 60), // せっしょくはか, the page's own furigana
                Rectangle(329, 374, 15, 62), // 見る前に
            ),
        )

        assertTrue("o rubi caiu sobre a leitura impressa: $spots", spots.isEmpty())
        // Not vacuous: with the print out of the way the same line does get its ruby.
        assertTrue(
            "a caixa impressa não é o que segura o rubi: sem ela também não desenha",
            PickerRuby.spots(
                spans = listOf(Rectangle(311, 374, 14, 30), Rectangle(311, 419, 14, 16)),
                vertical = true,
                characters = listOf(5, 2),
                blocked = listOf(Rectangle(259, 434, 17, 104), Rectangle(329, 374, 15, 62)),
            ).isNotEmpty(),
        )
    }

    /**
     * R68: a kana line reported without its own geometry carries its paragraph's box, which can
     * span the whole balloon. Blocking that would take every reading of the balloon out of the ruby,
     * so a box much thicker than the page's glyphs is not a printed reading.
     */
    @Test
    fun `a kana paragraph box does not take the balloon out of the ruby`() {
        val glyph = Rectangle(259, 434, 17, 104) // 小賢しい奴め: one glyph thick
        val reading = Rectangle(278, 426, 10, 43) // こざかさか, the page's printed reading
        val narrow = Rectangle(297, 373, 9, 60) // せっしょくはか
        val paragraph = Rectangle(311, 369, 74, 112) // the paragraph the box fell back to

        assertEquals(
            listOf(reading, narrow),
            PickerRuby.readingBoxes(listOf(reading, narrow, paragraph), listOf(glyph)),
        )
    }

    @Test
    fun `a row shrinks upward when the line above is close`() {
        val spot = PickerRuby.spot(
            Rectangle(100, 100, 60, 40),
            vertical = false,
            characters = 2,
            blocked = listOf(Rectangle(100, 50, 60, 40)), // 10 px above the run
        )!!

        assertEquals(8f, spot.size, 0.01f)
        assertEquals(91f, spot.y, 0.01f)
    }

    /** Only when neither gutter has room for a legible reading is none drawn. */
    @Test
    fun `a reading disappears only when both gutters are too narrow`() {
        assertNull(
            PickerRuby.spot(
                Rectangle(100, 100, 30, 120),
                vertical = true,
                characters = 3,
                blocked = listOf(Rectangle(130, 95, 20, 130), Rectangle(82, 95, 18, 130)),
            ),
        )
    }

    /** R57: a reading does not cover the column beside the one it belongs to. */
    @Test
    fun `ruby steps to the left gutter when the right one is another column`() {
        val spot = PickerRuby.spot(
            Rectangle(100, 100, 30, 120),
            vertical = true,
            characters = 3,
            blocked = listOf(Rectangle(134, 95, 30, 130)),
        )!!

        assertEquals(100f - 30f * 0.15f - 16.5f, spot.x, 0.01f)
        assertEquals(100f, spot.y, 0.01f)
    }

    @Test
    fun `ruby of a row goes below when the line above is taken`() {
        val spot = PickerRuby.spot(
            Rectangle(100, 100, 60, 40),
            vertical = false,
            characters = 2,
            blocked = listOf(Rectangle(100, 60, 60, 40)),
        )!!

        assertEquals(100f + 40f + PickerRuby.GAP, spot.y, 0.01f)
    }

    @Test
    fun `ruby with both sides covered is not drawn at all`() {
        assertNull(
            PickerRuby.spot(
                Rectangle(100, 100, 30, 120),
                vertical = true,
                characters = 3,
                blocked = listOf(Rectangle(0, 0, 400, 400)),
            ),
        )
    }

    @Test
    fun `a reading is not drawn when the run is too thin to read it`() {
        assertNull(PickerRuby.spot(Rectangle(0, 0, 100, 10), vertical = false, characters = 1))
        assertNull(PickerRuby.spot(Rectangle(0, 0, 4, 100), vertical = true, characters = 1))
    }

    /**
     * R57: the two halves of the rule are wiring — the printed stretches reach the scan, and the
     * layout is told where the other text is. The arithmetic is pinned above.
     */
    @Test
    fun `the picker skips printed furigana and keeps ruby off the other text`() {
        val source = listOf(
            File("src/main/kotlin/dev/yabai/ocr/desktop/SegmentPickerWindow.kt"),
            File("desktop/src/main/kotlin/dev/yabai/ocr/desktop/SegmentPickerWindow.kt"),
        ).first { it.exists() }.readText()

        assertTrue(
            "the scan draws every dictionary reading, including over the page's own furigana",
            source.contains("withoutPrintedReadings(piece.printed"),
        )
        assertTrue(
            "the scan draws ruby without knowing where the rest of the text is",
            source.contains("PickerRuby.spots(") && source.contains("blocked = blocked,"),
        )
        assertTrue(
            "the printed readings the recogniser saw are not obstacles, so ruby can land on them",
            source.contains("JapaneseText.isKanaOnly(it.text)"),
        )
        assertTrue(
            "the kana lines would be blocked even when the box is a paragraph, not a reading",
            source.contains("PickerRuby.readingBoxes("),
        )
    }

    @Test
    fun `a run with no area or no characters has no reading`() {
        assertNull(PickerRuby.spot(Rectangle(0, 0, 0, 40), vertical = false, characters = 1))
        assertNull(PickerRuby.spot(Rectangle(0, 0, 40, 0), vertical = false, characters = 1))
        assertNull(PickerRuby.spot(Rectangle(0, 0, 40, 40), vertical = false, characters = 0))
    }

    @Test
    fun `the strip goes to the right when there is room`() {
        val point = PickerLabels.place(
            box = Rectangle(10, 10, 50, 30),
            strip = Dimension(100, 20),
            screen = Dimension(400, 300),
        )

        assertEquals(Point(66, 10), point)
    }

    @Test
    fun `the strip goes left when the right side does not fit`() {
        val point = PickerLabels.place(
            box = Rectangle(250, 10, 50, 30),
            strip = Dimension(100, 20),
            screen = Dimension(400, 300),
        )

        assertEquals(Point(144, 10), point)
    }

    @Test
    fun `the strip goes below when neither side fits`() {
        val point = PickerLabels.place(
            box = Rectangle(10, 10, 340, 30),
            strip = Dimension(100, 20),
            screen = Dimension(400, 300),
        )

        assertEquals(Point(10, 46), point)
    }

    @Test
    fun `the strip goes above when the bottom is the edge`() {
        val point = PickerLabels.place(
            box = Rectangle(10, 260, 340, 30),
            strip = Dimension(100, 20),
            screen = Dimension(400, 300),
        )

        assertEquals(Point(10, 234), point)
    }

    @Test
    fun `a crowded strip steps down its side instead of covering the previous one`() {
        val strip = Dimension(100, 20)
        val taken = listOf(Rectangle(66, 10, 100, 20))

        val point = PickerLabels.place(
            box = Rectangle(10, 10, 50, 30),
            strip = strip,
            screen = Dimension(400, 300),
            taken = taken,
        )

        assertEquals(Point(66, 36), point) // one strip below, with the gap
    }

    @Test
    fun `a crowded strip below its box steps sideways instead of over the box`() {
        val strip = Dimension(100, 20)
        val taken = listOf(Rectangle(10, 46, 100, 20))

        val point = PickerLabels.place(
            box = Rectangle(10, 10, 340, 30),
            strip = strip,
            screen = Dimension(400, 300),
            taken = taken,
        )

        // One strip to the right along the bottom: a strip that stepped down here would leave the
        // screen and, worse, creep back over the block it explains.
        assertEquals(Point(116, 46), point)
    }

    @Test
    fun `a strip is never lost when every side is crowded`() {
        val strip = Dimension(100, 20)
        val screen = Dimension(120, 100)

        val point = PickerLabels.place(
            box = Rectangle(10, 10, 100, 80),
            strip = strip,
            screen = screen,
        )

        assertEquals(Point(10, 0), point)
        assertTrue(point.x >= 0 && point.y >= 0)
        assertTrue(point.x + strip.width <= screen.width)
        assertTrue(point.y + strip.height <= screen.height)
    }

    @Test
    fun `the strip stays on screen at every corner`() {
        val strip = Dimension(120, 40)
        val screen = Dimension(300, 200)
        val boxes = listOf(
            Rectangle(0, 0, 60, 30),
            Rectangle(240, 0, 60, 30),
            Rectangle(0, 170, 60, 30),
            Rectangle(240, 170, 60, 30),
        )

        val placed = mutableListOf<Rectangle>()
        for (box in boxes) {
            val point = PickerLabels.place(box, strip, screen, placed)
            val rect = Rectangle(point.x, point.y, strip.width, strip.height)
            assertTrue("fora da tela: $rect", rect.x >= 0 && rect.y >= 0)
            assertTrue("fora da tela: $rect", rect.x + rect.width <= screen.width)
            assertTrue("fora da tela: $rect", rect.y + rect.height <= screen.height)
            placed += rect
        }

        // Side by side in a corner, the strips must not land on top of each other.
        assertEquals(placed.size, placed.toSet().size)
    }
}
