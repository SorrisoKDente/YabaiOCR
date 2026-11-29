package dev.yabai.ocr.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.yabai.ocr.desktop.i18n.DesktopStrings
import javax.imageio.ImageIO

/**
 * A class of our own: `PixQrCode::class` would name the composable, not a class the resource can
 * hang from.
 */
private object PixQrResource

/**
 * The Pix QR code, from the same file the README shows (`docs/pix-qr.png`).
 *
 * A key copied by hand is easy to mistype, and the desktop had only the text. The picture lives in
 * the jar (`src/main/resources/pix_qr.png`), so a packaged build carries it without reading the
 * repository, and a missing resource draws nothing instead of failing the settings window.
 */
@Composable
internal fun PixQrCode(modifier: Modifier = Modifier) {
    val bitmap = remember {
        PixQrResource::class.java.getResourceAsStream("/pix_qr.png")
            ?.let { stream -> runCatching { stream.use { ImageIO.read(it)?.toComposeImageBitmap() } }.getOrNull() }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = DesktopStrings.pixQrDescription,
            contentScale = ContentScale.Fit,
            modifier = modifier.size(160.dp),
        )
    }
}
