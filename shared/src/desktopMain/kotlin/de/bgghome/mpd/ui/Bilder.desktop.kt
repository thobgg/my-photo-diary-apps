package de.bgghome.mpd.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import coil3.BitmapImage
import coil3.Image
import coil3.request.ImageRequest

actual fun Image.zuImageBitmap(): ImageBitmap? = (this as? BitmapImage)?.bitmap?.asComposeImageBitmap()

actual fun ImageRequest.Builder.softwareBitmap(): ImageRequest.Builder = this

/** Skia erwartet die Bytes in der Reihenfolge B, G, R, A — genau so liegt
 *  ein ARGB-Int als Little-Endian im Speicher. */
actual fun pixelBild(w: Int, h: Int, argb: IntArray): ImageBitmap {
    val bytes = java.nio.ByteBuffer.allocate(argb.size * 4)
        .order(java.nio.ByteOrder.LITTLE_ENDIAN)
    bytes.asIntBuffer().put(argb)
    val bmp = org.jetbrains.skia.Bitmap()
    val info = org.jetbrains.skia.ImageInfo(
        w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.UNPREMUL,
    )
    bmp.allocPixels(info)
    bmp.installPixels(info, bytes.array(), w * 4)
    return bmp.asComposeImageBitmap()
}
