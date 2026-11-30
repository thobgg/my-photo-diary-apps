package de.bgghome.mpd.ui

import androidx.compose.ui.graphics.ImageBitmap
import de.bgghome.mpd.api.PhotoEditParams
import de.bgghome.mpd.data.Tonwerte

/*
 * Vorschau des Foto-Editors mit der Rechnung des Servers (30.11.2026).
 *
 * Vorher zeigte die Vorschau etwas anderes als das gespeicherte Bild:
 * Farben per ColorMatrix in anderer Reihenfolge und mit Kontrast um
 * mittleres Grau statt um den Bildmittelwert, Geraderichten ohne den
 * Beschnitt auf das groesste Rechteck, Drehen als Grafik-Ebene.
 * Jetzt dieselbe Kette wie core/photo_edit.py, auf einer verkleinerten
 * Kopie: drehen → spiegeln → geraderichten (cropPreviewBitmap) →
 * zuschneiden → Helligkeit → Kontrast → Saettigung (Tonwerte.kt, Pillow
 * nachgebaut). Der Mittelwert fuer den Kontrast kommt wie beim Server
 * aus dem zugeschnittenen Bild nach der Helligkeit; auf der Kopie weicht
 * er hoechstens um Rundung vom Original ab.
 */

/** Geometrie ohne Tonwerte: das Bild, auf das sich der Zuschnitt bezieht. */
internal fun vorschauGeometrie(src: ImageBitmap, p: PhotoEditParams): ImageBitmap =
    cropPreviewBitmap(src, p.rotation, p.flip, p.flipV, p.straighten)

/** Zuschnitt und Tonwerte auf [geometrie] (Ergebnis von [vorschauGeometrie]). */
internal fun vorschauFertig(geometrie: ImageBitmap, p: PhotoEditParams): ImageBitmap {
    val gw = geometrie.width
    val gh = geometrie.height
    // Zuschnitt wie der Server: int(x*w) … int((x+w)*w)
    val (x0, y0, x1, y1) = p.crop?.let { c ->
        val x = c.x.coerceIn(0f, 1f)
        val y = c.y.coerceIn(0f, 1f)
        val w = c.w.coerceIn(0.01f, 1f - x)
        val h = c.h.coerceIn(0.01f, 1f - y)
        listOf((x * gw).toInt(), (y * gh).toInt(), ((x + w) * gw).toInt(), ((y + h) * gh).toInt())
    } ?: listOf(0, 0, gw, gh)
    val w = (x1 - x0).coerceIn(1, gw)
    val h = (y1 - y0).coerceIn(1, gh)
    val ohneTon = p.brightness == 0 && p.contrast == 0 && p.saturation == 0
    if (ohneTon && w == gw && h == gh) return geometrie

    val px = IntArray(w * h)
    geometrie.readPixels(px, x0.coerceIn(0, gw - w), y0.coerceIn(0, gh - h), w, h)
    if (!ohneTon) tonwerteAnwenden(px, p.brightness, p.contrast, p.saturation)
    return pixelBild(w, h, px)
}

/** Die drei Tonwert-Schritte des Servers auf ein ARGB-Feld (in place). */
internal fun tonwerteAnwenden(px: IntArray, helligkeit: Int, kontrast: Int, saettigung: Int) {
    var mittel = 128
    if (kontrast != 0) {
        var summe = 0L
        for (c in px) summe += Tonwerte.grauNachHelligkeit(c, helligkeit)
        mittel = Tonwerte.mittelwert(summe, px.size.toLong())
    }
    for (i in px.indices) {
        px[i] = Tonwerte.pixel(px[i], helligkeit, kontrast, saettigung, mittel)
    }
}
