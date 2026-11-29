package dev.yabai.ocr

import android.app.Application
import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import dev.yabai.ocr.anki.AnkiDroidException
import dev.yabai.ocr.anki.AnkiDroidFailure
import dev.yabai.ocr.anki.AnkiDroidGateway
import dev.yabai.ocr.anki.AnkiDroidPanel
import dev.yabai.ocr.anki.AnkiDroidSendResult
import dev.yabai.ocr.anki.AnkiDroidSender
import dev.yabai.ocr.anki.installAnkiDroid
import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.anki.AnkiQueue
import dev.yabai.ocr.core.dict.DictionaryEntry
import dev.yabai.ocr.core.dict.TokenMatch
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * Where a card goes, what it carries, and what «Testar» says when it cannot go at all (A7).
 *
 * The panel used to send to the built-in `Yabai` deck with the built-in note type and no tags: deck,
 * note type and tags existed on the desktop and not on the phone. What these tests hold down is that
 * the three fields reach the card that is actually queued, that an emptied field falls back to the
 * default instead of asking AnkiDroid for a deck with no name, that any separator a person types
 * makes separate tags, and that «Testar» names what is missing — including the one case where this
 * screen can do something about it, a denied permission, which is asked again.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
class AnkiSettingsTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private val context: Application get() = RuntimeEnvironment.getApplication()

    private val match = TokenMatch(
        surface = "職員",
        start = 0,
        end = 2,
        entry = DictionaryEntry(
            term = "職員",
            reading = "しょくいん",
            tags = "n",
            rulesFlags = 0,
            score = 1,
            definition = "funcionário; empregado",
        ),
        dictionaryTitle = "JMdict",
        reasons = emptyList(),
    )

    /** What the panel handed to the queue; the provider is a lambda, so nothing leaves the phone. */
    private class Recorder {
        var deck = ""
        var model = ""
        var tags: List<String> = emptyList()
    }

    @Test
    fun `the card goes to the deck, the note type and the tags the settings name`() {
        val settings = AppSettings(context).apply {
            ankiDeck = "Japonês"
            ankiModel = "Cartões"
            ankiTags = "yabai, manga  jlpt"
        }
        val recorder = Recorder()
        val sender = AnkiDroidSender(
            AnkiQueue(File(temporary.root, "anki-queue.jsonl")),
            { note, deck, model ->
                recorder.deck = deck
                recorder.model = model
                recorder.tags = note.tags
                AnkiDroidSendResult(noteId = 1, duplicate = false)
            },
            {},
        )
        val notice = CountDownLatch(1)
        val panel = AnkiDroidPanel(
            context,
            CoroutineScope(Dispatchers.Unconfined),
            { notice.countDown() },
            settings,
            sender,
        )

        panel.send(AnkiNote.word(match, "職員さんに聞いた"), label = "職員")

        assertTrue("the panel never wrote a notice", notice.await(5, TimeUnit.SECONDS))
        assertEquals("the card went to the old deck", "Japonês", recorder.deck)
        assertEquals("the card went as the old note type", "Cartões", recorder.model)
        assertEquals(
            "the extra tags did not reach the card",
            listOf("yabai", "manga", "jlpt"),
            recorder.tags,
        )
    }

    @Test
    fun `an emptied field falls back to the default instead of asking for a nameless deck`() {
        val settings = AppSettings(context)

        settings.ankiDeck = "  "
        settings.ankiModel = ""

        assertEquals(AppSettings.ANKI_DEFAULT_DECK, settings.ankiDeck)
        assertEquals(AppSettings.ANKI_DEFAULT_MODEL, settings.ankiModel)
    }

    @Test
    fun `any separator the user types makes separate tags, and a repeat is one tag`() {
        assertEquals(
            listOf("yabai", "manga", "jlpt", "n5"),
            AppSettings.parseAnkiTags("yabai, manga;yabai  jlpt\tn5"),
        )
    }

    @Test
    fun `the Anki section writes what it shows`() {
        val activity = phone()
        val show = activity.findViewById<CheckBox>(R.id.checkShowAnki)
        val deck = activity.findViewById<EditText>(R.id.editAnkiDeck)
        val model = activity.findViewById<EditText>(R.id.editAnkiModel)
        val tags = activity.findViewById<EditText>(R.id.editAnkiTags)

        assertTrue("the buttons were not on by default", show.isChecked)
        assertEquals(
            "the deck field does not show the stored deck",
            AppSettings.ANKI_DEFAULT_DECK,
            deck.text.toString(),
        )
        assertEquals(
            "an emptied field would suggest nothing",
            AppSettings.ANKI_DEFAULT_DECK,
            deck.hint.toString(),
        )

        show.isChecked = false
        deck.setText("Japonês")
        model.setText("Cartões")
        tags.setText("yabai jlpt")

        val saved = AppSettings(activity)
        assertFalse("the switch did not save", saved.showAnkiButton)
        assertEquals("the deck was not saved", "Japonês", saved.ankiDeck)
        assertEquals("the note type was not saved", "Cartões", saved.ankiModel)
        assertEquals("the tags were not saved", "yabai jlpt", saved.ankiTags)
    }

    @Test
    fun `the test names the AnkiDroid this phone does not have`() {
        val activity = phone()

        activity.findViewById<Button>(R.id.btnAnkiTest).performClick()

        assertEquals(
            "«Testar» did not say what is missing",
            activity.getString(R.string.anki_test_not_installed),
            ShadowToast.getTextOfLatestToast(),
        )
    }

    /**
     * The API switch is in AnkiDroid's advanced settings, and the toast has to name the path the
     * reader will look for. It used to say «Enable API», which is not a name in AnkiDroid's screen;
     * both languages now name the switch itself, «AnkiDroid API» (A7).
     */
    @Test
    @Config(qualifiers = "pt-rBR")
    fun `the test names the AnkiDroid switch in Portuguese`() {
        installAnkiDroid(context).disabled = true
        AppSettings(context).ankiPermissionAsked = true
        val activity = phone()

        activity.findViewById<Button>(R.id.btnAnkiTest).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val said = ShadowToast.getTextOfLatestToast().orEmpty()
        assertTrue(
            "the toast does not name the switch to turn on: $said",
            said.contains("Avançado → API do AnkiDroid"),
        )
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun `the test names the AnkiDroid switch in English`() {
        installAnkiDroid(context).disabled = true
        AppSettings(context).ankiPermissionAsked = true
        val activity = phone()

        activity.findViewById<Button>(R.id.btnAnkiTest).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val said = ShadowToast.getTextOfLatestToast().orEmpty()
        assertTrue(
            "the toast does not name the switch to turn on: $said",
            said.contains("Advanced → AnkiDroid API"),
        )
    }

    /**
     * The one reason this screen can act on: an AnkiDroid that is installed, with the permission
     * denied. «Testar» says so **and** asks again — the deny on first open was respected, and coming
     * to this button is the user saying they want the card.
     */
    @Test
    fun `a denied permission is named and asked again`() {
        installAnkiDroid(context, granted = false)
        // The once-only ask on open must not be what this test sees.
        AppSettings(context).ankiPermissionAsked = true
        val activity = phone()

        activity.findViewById<Button>(R.id.btnAnkiTest).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(
            "«Testar» did not say the permission is missing",
            activity.getString(R.string.anki_test_permission),
            ShadowToast.getTextOfLatestToast(),
        )
        val started = shadowOf(activity).nextStartedActivityForResult?.intent
        assertNotNull("the denied permission was not asked again", started)
        assertEquals(
            "the screen started something other than a permission request",
            PERMISSION_REQUEST,
            started!!.action,
        )
        assertTrue(
            "the request does not name the AnkiDroid permission",
            started.getStringArrayExtra(PERMISSION_EXTRA)
                ?.contains(AnkiDroidGateway.PERMISSION) == true,
        )
    }

    /**
     * A card AnkiDroid cannot take — no AnkiDroid, no permission, API off — still leaves the phone:
     * the chooser opens on it and the queue keeps it for when AnkiDroid is back (A8).
     */
    @Test
    fun `a card AnkiDroid cannot take goes out as text and stays queued`() {
        val queue = AnkiQueue(File(temporary.root, "anki-queue.jsonl"))
        val sender = AnkiDroidSender(
            queue,
            { _, _, _ ->
                throw AnkiDroidException(AnkiDroidFailure.NOT_INSTALLED, "no AnkiDroid")
            },
            {},
        )
        val shared = mutableListOf<AnkiNote>()
        val (panel, said) = panelWith(sender) { card -> shared += card; true }

        panel.send(AnkiNote.word(match, "職員さんに聞いた"), label = "職員")
        // The send hops onto Dispatchers.IO, so the notice is the point where the whole path ran.
        val notice = said()

        assertEquals("the card was not handed to the share", 1, shared.size)
        assertEquals(
            "the card went out without the settings' tags",
            listOf("yabai"),
            shared.single().tags,
        )
        assertEquals(context.getString(R.string.anki_shared, "職員"), notice)
        assertEquals("the card left the queue", 1, queue.pending().size)
    }

    @Test
    fun `when nothing on the phone takes the text the panel says it was copied`() {
        val queue = AnkiQueue(File(temporary.root, "copied-queue.jsonl"))
        val sender = AnkiDroidSender(
            queue,
            { _, _, _ -> throw AnkiDroidException(AnkiDroidFailure.PERMISSION, "denied") },
            {},
        )
        val (panel, said) = panelWith(sender) { false }

        panel.send(AnkiNote.word(match, "職員さんに聞いた"), label = "職員")

        assertEquals(context.getString(R.string.anki_copied, "職員"), said())
    }

    // --- helpers -------------------------------------------------------------------------------

    /** A panel over [sender] whose share is [share], and the notice it printed, blocking until it did. */
    private fun panelWith(
        sender: AnkiDroidSender,
        share: (AnkiNote) -> Boolean,
    ): Pair<AnkiDroidPanel, () -> String> {
        val printed = CountDownLatch(1)
        var said = ""
        val panel = AnkiDroidPanel(
            context,
            CoroutineScope(Dispatchers.Unconfined),
            { notice ->
                said = notice.text
                printed.countDown()
            },
            AppSettings(context),
            sender,
            share,
        )
        return panel to {
            assertTrue("the panel never wrote a notice", printed.await(5, TimeUnit.SECONDS))
            said
        }
    }

    private fun phone(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private companion object {
        /** The action and extra the platform's own permission request uses. */
        const val PERMISSION_REQUEST = "android.content.pm.action.REQUEST_PERMISSIONS"
        const val PERMISSION_EXTRA = "android.content.pm.extra.REQUEST_PERMISSIONS_NAMES"
    }
}
