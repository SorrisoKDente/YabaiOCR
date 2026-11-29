package dev.yabai.ocr.ocr

import android.graphics.Rect
import dev.yabai.ocr.core.lens.PrintedReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * R64: the ML Kit path must mark the furigana the page prints, so the picker's ruby steps aside
 * there instead of landing on the print.
 *
 * The geometry is the same Lens uses; what these tests hold down is that the engine's own lines are
 * handed to it, and that a normalised line never claims a stretch that moved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MlKitPiecesTest {

    @Test
    fun `a printed reading is marked on the line it annotates`() {
        val pieces = mlKitPieces(
            listOf(
                "職員さん" to Rect(0, 100, 200, 140),
                "しょくいん" to Rect(0, 80, 90, 96),
            ),
        )

        assertEquals(listOf(PrintedReading(0, 2)), pieces[0].printed)
        assertTrue("a reading has nothing to annotate itself", pieces[1].printed.isEmpty())
    }

    /**
     * R68: the space ML Kit puts between two Japanese characters disappears in the normalised text,
     * and the printed stretch has to travel with its characters. Dropping it whenever the line got
     * shorter left the picker nothing to skip, and it drew its ruby over the print.
     */
    @Test
    fun `a normalised line keeps the stretch of the print where it moved`() {
        val pieces = mlKitPieces(
            listOf(
                "職員 さんに聞いた" to Rect(0, 100, 200, 140),
                "しょくいん" to Rect(0, 80, 40, 96),
            ),
        )

        assertEquals("職員さんに聞いた", pieces[0].text)
        assertEquals(listOf(PrintedReading(0, 2)), pieces[0].printed)
    }
}
