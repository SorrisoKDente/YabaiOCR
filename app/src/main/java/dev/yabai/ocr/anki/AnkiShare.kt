package dev.yabai.ocr.anki

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import dev.yabai.ocr.core.anki.AnkiHtml
import dev.yabai.ocr.core.anki.AnkiNote

/**
 * The card as text, handed to whichever app answers — the way out when AnkiDroid's direct path is
 * not there (A8).
 *
 * The same route «Perguntar à IA» uses: an `ACTION_SEND` of `text/plain` that opens the system
 * chooser, so the app that takes the card is whatever is installed — AnkiDroid, a notes app, a chat.
 * The payload is [AnkiHtml.plain], because a card that leaves the provider is no longer Anki's HTML:
 * ruby tags in a note field would be read as noise. When nothing on the phone takes text, the card
 * goes to the clipboard instead, so the tap is never a dead end.
 */
object AnkiShare {

    const val MIME_TEXT = "text/plain"

    /** The card without markup: what a note field or a text box can take. */
    fun text(note: AnkiNote): String = AnkiHtml.plain(note)

    /**
     * Opens the chooser with [note] as text; false when nothing on the phone takes text.
     *
     * The panel lives in a service, not in an activity, so the chooser carries
     * [Intent.FLAG_ACTIVITY_NEW_TASK]; without it `startActivity` throws and the card would be
     * reported as «nobody takes text» on a phone full of apps.
     */
    fun send(context: Context, note: AnkiNote): Boolean {
        if (!accepts(context)) return false
        val share = Intent(Intent.ACTION_SEND)
            .setType(MIME_TEXT)
            .putExtra(Intent.EXTRA_TEXT, text(note))
            .putExtra(Intent.EXTRA_SUBJECT, note.firstField)
        val chooser = Intent.createChooser(share, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(chooser) }.isSuccess
    }

    /**
     * Whether any app other than this one takes a shared text.
     *
     * This app accepts `text/plain` itself (the dictionary can be opened from a selection menu), so
     * counting every answer would offer «Yabai» as a destination for a card and never fall back to
     * the clipboard. The manifest's `text/plain` `<queries>` entry is what lets the question be
     * answered at all on Android 11+.
     */
    fun accepts(context: Context): Boolean {
        val manager = context.packageManager
        val intent = Intent(Intent.ACTION_SEND).setType(MIME_TEXT)
        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            manager.queryIntentActivities(intent, 0)
        }
        return resolved.any { it.activityInfo.packageName != context.packageName }
    }

    /** Last resort: the same text on the clipboard, so the card is not lost with the notice. */
    fun copy(context: Context, note: AnkiNote) {
        val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
        runCatching { clipboard.setPrimaryClip(ClipData.newPlainText(note.firstField, text(note))) }
    }
}
