package de.bgghome.mpd

import de.bgghome.mpd.api.CropBox
import de.bgghome.mpd.api.PhotoEditParams
import de.bgghome.mpd.data.Tonwerte
import de.bgghome.mpd.ui.pixelBild
import de.bgghome.mpd.ui.tonwerteAnwenden
import de.bgghome.mpd.ui.vorschauFertig
import de.bgghome.mpd.ui.vorschauGeometrie
import kotlin.test.Test
import kotlin.test.assertEquals

/*
 * Vorschau des Foto-Editors (30.11.2026): dieselbe Kette wie der Server.
 * Am Desktop laeuft sie ueber Skia; die Byte-Reihenfolge beim Erzeugen
 * eines Bildes aus Pixeln ist hier der Punkt, an dem Farben vertauscht
 * werden koennten.
 */
class EditorVorschauTest {
    private val rot = 0xFFFF0000.toInt()
    private val gruen = 0xFF00FF00.toInt()
    private val blau = 0xFF0000FF.toInt()
    private val weiss = 0xFFFFFFFF.toInt()

    private fun lies(b: androidx.compose.ui.graphics.ImageBitmap): IntArray =
        IntArray(b.width * b.height).also { b.readPixels(it) }

    @Test fun pixelBildBehaeltFarben() {
        val px = intArrayOf(rot, gruen, blau, weiss)
        assertEquals(px.toList(), lies(pixelBild(2, 2, px)).toList())
    }

    @Test fun zuschnittNimmtDieRichtigeStelle() {
        // 4x2: obere Zeile rot gruen blau weiss, untere alles weiss
        val px = intArrayOf(rot, gruen, blau, weiss, weiss, weiss, weiss, weiss)
        val b = pixelBild(4, 2, px)
        val p = PhotoEditParams(crop = CropBox(0.25f, 0f, 0.5f, 0.5f))
        assertEquals(listOf(gruen, blau), lies(vorschauFertig(b, p)).toList())
    }

    @Test fun drehenNachRechts() {
        // 2x1 rot|gruen, 90° im Uhrzeigersinn → 1x2: oben rot, unten gruen
        val g = vorschauGeometrie(pixelBild(2, 1, intArrayOf(rot, gruen)), PhotoEditParams(rotation = 90))
        assertEquals(1, g.width)
        assertEquals(listOf(rot, gruen), lies(g).toList())
    }

    @Test fun tonwerteWieDieGetesteteEinzelpixelRechnung() {
        val px = intArrayOf(0xFF102030.toInt(), 0xFF805020.toInt(), 0xFFC0C0C0.toInt(), 0xFF000000.toInt())
        val erwartet = px.copyOf()
        // Referenz: Mittelwert und Pixelformel aus Tonwerte (gegen Pillow getestet)
        var summe = 0L
        for (c in erwartet) summe += Tonwerte.grauNachHelligkeit(c, 20)
        val mittel = Tonwerte.mittelwert(summe, erwartet.size.toLong())
        for (i in erwartet.indices) erwartet[i] = Tonwerte.pixel(erwartet[i], 20, 30, -40, mittel)
        tonwerteAnwenden(px, 20, 30, -40)
        assertEquals(erwartet.toList(), px.toList())
    }
}
