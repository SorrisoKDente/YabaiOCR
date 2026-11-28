package dev.yabai.ocr.anki

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ContentProviderController

/**
 * An AnkiDroid on this test's phone, assembled in one place.
 *
 * The provider is created and registered at the authority AnkiDroid really publishes, and the
 * manifest's permission is granted or denied as the caller says; without these two the provider is
 * invisible on Android 11+ and the API has no access. Tests that only need the app to see an
 * AnkiDroid ask for `granted = false` and never touch the tables.
 */
internal fun installAnkiDroid(
    app: Application,
    granted: Boolean = true,
): FakeAnkiDroidProvider {
    val provider = FakeAnkiDroidProvider()
    val info = ProviderInfo().apply {
        authority = AnkiDroidContract.AUTHORITY
        // The provider is ours in the test; only the authority is the one AnkiDroid publishes.
        packageName = app.packageName
        name = FakeAnkiDroidProvider::class.java.name
        exported = true
    }
    ContentProviderController.of(provider).create(info)
    shadowOf(app.packageManager).addOrUpdateProvider(info)
    if (granted) {
        shadowOf(app).grantPermissions(AnkiDroidGateway.PERMISSION)
    } else {
        shadowOf(app).denyPermissions(AnkiDroidGateway.PERMISSION)
    }
    return provider
}

/**
 * An AnkiDroid provider with just the tables the gateway uses.
 *
 * It records what was written, so the tests can hold the column names, the field order and the
 * 0x1f separator rather than the gateway's own idea of them.
 */
internal data class FakeModel(
    val id: Long,
    val name: String,
    val fields: List<String>,
    val deckId: Long,
    val numCards: Int = 1,
    val sortFieldIndex: Int = 0,
)

internal data class FakeNote(val id: Long, val modelId: Long, val flds: String, val tags: String)

internal class FakeAnkiDroidProvider : ContentProvider() {

    /** An AnkiDroid whose «Advanced → AnkiDroid API» is off answers nothing. */
    var disabled = false

    /** Makes the card move fail, to see whether the note is rolled back. */
    var refuseMoves = false

    val decks = linkedMapOf<Long, String>()
    val models = linkedMapOf<Long, FakeModel>()
    val notes = linkedMapOf<Long, FakeNote>()
    val templates = mutableListOf<ContentValues>()
    val cardDeckUpdates = mutableListOf<Long>()
    val deleted = mutableListOf<Long>()
    var deckInserts = 0
    var noteInserts = 0
    private var nextId = 100L

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = null

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        if (disabled) return null
        return when (uri.pathSegments.firstOrNull()) {
            "decks" -> MatrixCursor(
                arrayOf(AnkiDroidContract.DECK_ID, AnkiDroidContract.DECK_NAME),
            ).apply {
                decks.forEach { (id, name) -> addRow(arrayOf<Any>(id, name)) }
            }

            "models" -> MatrixCursor(
                arrayOf(
                    AnkiDroidContract.MODEL_ID,
                    AnkiDroidContract.MODEL_NAME,
                    AnkiDroidContract.MODEL_FIELD_NAMES,
                ),
            ).apply {
                models.values.forEach { model ->
                    addRow(
                        arrayOf<Any>(
                            model.id,
                            model.name,
                            model.fields.joinToString(AnkiDroidContract.FIELD_SEPARATOR),
                        ),
                    )
                }
            }

            "notes_v2" -> {
                val mid = if (selection?.contains(AnkiDroidContract.NOTE_MID) == true) {
                    selectionArgs?.firstOrNull()?.toLongOrNull()
                } else {
                    null
                }
                MatrixCursor(arrayOf(AnkiDroidContract.NOTE_FLDS)).apply {
                    notes.values.filter { mid == null || it.modelId == mid }.forEach { note ->
                        addRow(arrayOf<Any>(note.flds))
                    }
                }
            }

            "notes" -> if (uri.pathSegments.getOrNull(2) == "cards") {
                MatrixCursor(arrayOf(AnkiDroidContract.CARD_ORD)).apply { addRow(arrayOf<Any>(0)) }
            } else {
                null
            }

            else -> null
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? {
        if (disabled || values == null) return null
        val id = nextId++
        return when (uri.pathSegments.firstOrNull()) {
            "decks" -> {
                deckInserts++
                decks[id] = values.getAsString(AnkiDroidContract.DECK_NAME).orEmpty()
                Uri.withAppendedPath(uri, id.toString())
            }

            "models" -> {
                models[id] = FakeModel(
                    id = id,
                    name = values.getAsString(AnkiDroidContract.MODEL_NAME).orEmpty(),
                    fields = values.getAsString(AnkiDroidContract.MODEL_FIELD_NAMES).orEmpty()
                        .split(AnkiDroidContract.FIELD_SEPARATOR),
                    deckId = values.getAsLong(AnkiDroidContract.DECK_ID) ?: 0,
                    numCards = values.getAsInteger(AnkiDroidContract.MODEL_NUM_CARDS) ?: 0,
                    sortFieldIndex = values.getAsInteger(
                        AnkiDroidContract.MODEL_SORT_FIELD_INDEX,
                    ) ?: 0,
                )
                Uri.withAppendedPath(uri, id.toString())
            }

            "notes" -> {
                noteInserts++
                notes[id] = FakeNote(
                    id = id,
                    modelId = values.getAsLong(AnkiDroidContract.NOTE_MID) ?: 0,
                    flds = values.getAsString(AnkiDroidContract.NOTE_FLDS).orEmpty(),
                    tags = values.getAsString(AnkiDroidContract.NOTE_TAGS).orEmpty(),
                )
                Uri.withAppendedPath(uri, id.toString())
            }

            else -> null
        }
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        if (disabled || values == null) return 0
        val segments = uri.pathSegments
        return when {
            segments.firstOrNull() == "models" && segments.getOrNull(2) == "templates" -> {
                templates += ContentValues(values)
                1
            }

            segments.firstOrNull() == "notes" && segments.getOrNull(2) == "cards" -> {
                if (refuseMoves) {
                    0
                } else {
                    cardDeckUpdates += values.getAsLong(AnkiDroidContract.DECK_ID) ?: 0
                    1
                }
            }

            else -> 0
        }
    }

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        if (disabled) return 0
        if (uri.pathSegments.firstOrNull() != "notes") return 0
        val id = uri.pathSegments.getOrNull(1)?.toLongOrNull() ?: return 0
        if (notes.remove(id) == null) return 0
        deleted += id
        return 1
    }
}
