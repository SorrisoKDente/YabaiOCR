package dev.yabai.ocr.anki

import android.app.Application
import android.content.Context
import dev.yabai.ocr.core.anki.AnkiFields
import dev.yabai.ocr.core.anki.AnkiNote
import dev.yabai.ocr.core.anki.AnkiTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * The AnkiDroid door, tested against a provider that speaks the same contract.
 *
 * No AnkiDroid and no collection are touched: the fake provider is registered at the real authority,
 * so the gateway's URIs, columns, 0x1f separator, deck/type creation and duplicate lookup are
 * exercised exactly as they would be on the phone. The permission is the manifest's AnkiDroid
 * permission, granted and denied here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "pt-rBR")
class AnkiDroidGatewayTest {

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val context: Context get() = app
    private val gateway get() = AnkiDroidGateway(context)

    /** An installed AnkiDroid with the permission granted (see `installAnkiDroid`). */
    private fun install(): FakeAnkiDroidProvider = installAnkiDroid(app)

    private fun note(word: String = "食べる") = AnkiNote(
        linkedMapOf(
            AnkiFields.WORD to word,
            AnkiFields.READING to "たべる",
            AnkiFields.MEANING to "comer",
            AnkiFields.SENTENCE to "食べました",
            AnkiFields.SOURCE to "Jitendex · 27/11/2026",
        ),
        tags = listOf("yabai"),
    )

    /** Without these two entries the provider is invisible on Android 11+ and the API has no access. */
    @Test
    fun `the manifest declares AnkiDroid's permission and its package query`() {
        val manifest = sequenceOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).firstOrNull { it.isFile }?.readText().orEmpty()

        assertTrue("the manifest is not readable", manifest.isNotEmpty())
        assertTrue(
            "AnkiDroid's read/write permission is not declared",
            manifest.contains("com.ichi2.anki.permission.READ_WRITE_DATABASE"),
        )
        assertTrue(
            "the <queries> entry that makes AnkiDroid's provider visible is missing",
            manifest.contains("<package android:name=\"com.ichi2.anki\""),
        )
    }

    @Test
    fun `without AnkiDroid the send says so`() {
        val failure = assertThrows(AnkiDroidException::class.java) { gateway.send(note()) }

        assertEquals(AnkiDroidFailure.NOT_INSTALLED, failure.failure)
    }

    @Test
    fun `without the permission nothing is read or written`() {
        val provider = install()
        shadowOf(app).denyPermissions(AnkiDroidGateway.PERMISSION)

        val failure = assertThrows(AnkiDroidException::class.java) { gateway.send(note()) }

        assertEquals(AnkiDroidFailure.PERMISSION, failure.failure)
        assertEquals("a deck was created without the permission", 0, provider.deckInserts)
        assertEquals("a note was written without the permission", 0, provider.noteInserts)
    }

    // --- A7's «Testar»: the same three states, named before a card is at stake ------------------

    @Test
    fun `the test before sending names an absent AnkiDroid`() {
        assertEquals(
            "the settings screen cannot tell that AnkiDroid is missing",
            AnkiDroidFailure.NOT_INSTALLED,
            gateway.readyFailure(),
        )
    }

    @Test
    fun `the test before sending names a permission that was denied`() {
        install()
        shadowOf(app).denyPermissions(AnkiDroidGateway.PERMISSION)

        assertEquals(
            "the settings screen cannot tell that the permission is missing",
            AnkiDroidFailure.PERMISSION,
            gateway.readyFailure(),
        )
    }

    @Test
    fun `the test before sending names an API that is off`() {
        install().disabled = true

        assertEquals(
            "the settings screen cannot tell that the API is off",
            AnkiDroidFailure.API_DISABLED,
            gateway.readyFailure(),
        )
    }

    @Test
    fun `a ready AnkiDroid has nothing to complain about`() {
        install().decks[1] = "Yabai"

        assertNull("a working AnkiDroid was reported as broken", gateway.readyFailure())
    }

    @Test
    fun `an AnkiDroid with the API switched off says so`() {
        val provider = install()
        provider.disabled = true

        val failure = assertThrows(AnkiDroidException::class.java) { gateway.send(note()) }

        assertEquals(AnkiDroidFailure.API_DISABLED, failure.failure)
    }

    @Test
    fun `a deck with the setting's name is reused instead of created again`() {
        val provider = install()
        provider.decks[7] = "Yabai"

        gateway.send(note())

        assertEquals("the existing deck was created again", 0, provider.deckInserts)
        assertEquals("the note type did not default to the chosen deck", 7L, provider.models.values.single().deckId)
        assertEquals("the card was not moved to the chosen deck", listOf(7L), provider.cardDeckUpdates)
    }

    @Test
    fun `the Yabai note type is created with the five fields and one template`() {
        val provider = install()

        gateway.send(note())

        val model = provider.models.values.single()
        assertEquals(AnkiFields.ORDER, model.fields)
        assertEquals(1, model.numCards)
        assertEquals(0, model.sortFieldIndex)
        assertEquals(provider.decks.keys.single(), model.deckId)

        val template = provider.templates.single()
        assertEquals(AnkiTemplate.NAME, template.getAsString(AnkiDroidContract.TEMPLATE_NAME))
        assertEquals(AnkiTemplate.FRONT, template.getAsString(AnkiDroidContract.TEMPLATE_QUESTION))
        assertEquals(AnkiTemplate.BACK, template.getAsString(AnkiDroidContract.TEMPLATE_ANSWER))
    }

    @Test
    fun `a note type missing a Yabai field is refused instead of half filled`() {
        val provider = install()
        provider.models[42] = FakeModel(
            id = 42,
            name = "Yabai",
            fields = listOf(AnkiFields.WORD, AnkiFields.READING),
            deckId = 1,
        )

        val failure = assertThrows(AnkiDroidException::class.java) { gateway.send(note()) }

        assertEquals(AnkiDroidFailure.MISSING_FIELD, failure.failure)
        assertEquals("a note was written into a note type it does not fit", 0, provider.noteInserts)
        assertEquals("a deck was created for a card that cannot fit", 0, provider.deckInserts)
    }

    @Test
    fun `the fields are joined in the order the note type declares`() {
        val provider = install()
        val reversed = AnkiFields.ORDER.reversed()
        provider.decks[1] = "Yabai"
        provider.models[42] = FakeModel(42, "Yabai", reversed, deckId = 1)

        val card = note()
        gateway.send(card)

        val expected = reversed.map { card.field(it) }
        val written = provider.notes.values.single()
        assertEquals(expected, written.flds.split(AnkiDroidContract.FIELD_SEPARATOR))
        assertEquals(listOf("yabai"), written.tags.split(" "))
    }

    @Test
    fun `a word already in the collection is reported and not added twice`() {
        val provider = install()

        val first = gateway.send(note())
        val second = gateway.send(note())

        assertFalse("the first send was called a duplicate", first.duplicate)
        assertTrue("the same word was added twice", second.duplicate)
        assertEquals("a duplicate came back with a note id", -1L, second.noteId)
        assertEquals(1, provider.notes.size)
        assertEquals(1, provider.noteInserts)
    }

    @Test
    fun `a duplicate does not create the deck or the note type`() {
        val provider = install()
        val card = note()
        provider.models[42] = FakeModel(42, "Yabai", AnkiFields.ORDER, deckId = 1)
        provider.notes[102] = FakeNote(
            102,
            42,
            card.fields.values.joinToString(AnkiDroidContract.FIELD_SEPARATOR),
            card.tags.joinToString(" "),
        )

        val result = gateway.send(card)

        assertTrue("the existing note was not reported as a duplicate", result.duplicate)
        assertEquals("a duplicate created a deck", 0, provider.deckInserts)
        assertEquals("a duplicate created a note type", setOf(42L), provider.models.keys)
        assertEquals("a duplicate wrote a note", 0, provider.noteInserts)
    }

    @Test
    fun `a note whose card cannot move is removed instead of left in the wrong deck`() {
        val provider = install()
        provider.refuseMoves = true

        val failure = assertThrows(AnkiDroidException::class.java) { gateway.send(note()) }

        assertEquals(AnkiDroidFailure.INSERT_FAILED, failure.failure)
        assertTrue("the note was left behind in the wrong deck", provider.notes.isEmpty())
    }

    @Test
    fun `undo removes the note the card created`() {
        val provider = install()
        val sent = gateway.send(note())

        gateway.deleteNote(sent.noteId)

        assertTrue("the note is still in the collection", provider.notes.isEmpty())
        assertEquals(listOf(sent.noteId), provider.deleted)
    }
}
