package dev.yabai.ocr.anki

import android.app.Application
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.os.Build
import dev.yabai.ocr.core.anki.AnkiFields
import dev.yabai.ocr.core.anki.AnkiNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The text way out of a phone without a usable AnkiDroid (A8).
 *
 * What the share carries matters as much as who takes it: a note field is not Anki's HTML, so the
 * ruby must already be gone when the card leaves. And when nothing on the phone takes text, the card
 * must land on the clipboard — a tap that opens a chooser with nothing in it loses the card.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "pt-rBR")
class AnkiShareTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun note() = AnkiNote(
        linkedMapOf(
            AnkiFields.WORD to "<ruby>食<rt>た</rt></ruby>べました",
            AnkiFields.READING to "たべる",
            AnkiFields.MEANING to "comer",
        ),
    )

    @Test
    fun `the card leaves without the markup a note field cannot read`() {
        assertEquals("食べました\nたべる\ncomer", AnkiShare.text(note()))
    }

    /**
     * This app takes `text/plain` itself, so «an app accepts it» would be true on any phone — and the
     * chooser would open with only «Yabai» in it. Our own package does not count.
     */
    @Test
    fun `a phone where only this app takes text is a phone where nothing does`() {
        assertFalse("our own activity was counted as a destination", AnkiShare.accepts(app))

        assertFalse("the card was reported as shared", AnkiShare.send(app, note()))
        assertNull("a chooser was opened with nothing to choose", shadowOf(app).nextStartedActivity)
    }

    @Test
    fun `nothing that takes text leaves the card on the clipboard`() {
        AnkiShare.copy(app, note())

        val clipboard = app.getSystemService(ClipboardManager::class.java)
        assertEquals(
            "the clipboard does not hold the card as text",
            "食べました\nたべる\ncomer",
            clipboard?.primaryClip?.getItemAt(0)?.text?.toString(),
        )
    }

    @Test
    fun `an app that takes text gets the chooser with the card in it`() {
        shadowOf(app.packageManager).addResolveInfoForIntent(
            Intent(Intent.ACTION_SEND).setType(AnkiShare.MIME_TEXT),
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = "com.ichi2.anki"
                    name = "com.ichi2.anki.Example"
                }
            },
        )

        assertTrue("the card was not shared", AnkiShare.send(app, note()))

        val started = shadowOf(app).nextStartedActivity
        assertNotNull("no chooser was opened", started)
        assertEquals(Intent.ACTION_CHOOSER, started!!.action)
        val inner = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            started.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            started.getParcelableExtra(Intent.EXTRA_INTENT)
        }
        assertEquals(AnkiShare.MIME_TEXT, inner?.type)
        assertEquals("食べました\nたべる\ncomer", inner?.getStringExtra(Intent.EXTRA_TEXT))
    }
}
