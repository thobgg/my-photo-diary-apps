package de.bgghome.mpd

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import de.bgghome.mpd.data.EditStand
import de.bgghome.mpd.data.EditVerlauf
import de.bgghome.mpd.data.EditorRegeln
import de.bgghome.mpd.data.EditorRegeln.Griff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorRegelnTest {

    // Server-Kette fuer einen Punkt im (quadratischen) Bild: erst drehen
    // im Uhrzeigersinn, dann waagerecht, dann senkrecht spiegeln.
    private fun kette(s: EditStand, p: Offset): Offset {
        var q = p
        repeat(((s.rotation % 360) + 360) % 360 / 90) { q = Offset(1f - q.y, q.x) }
        if (s.flipH) q = Offset(1f - q.x, q.y)
        if (s.flipV) q = Offset(q.x, 1f - q.y)
        return q
    }
    private fun dreheSichtbar(p: Offset) = Offset(1f - p.y, p.x)
    private fun nah(a: Offset, b: Offset) = kotlin.math.abs(a.x - b.x) < 1e-5f && kotlin.math.abs(a.y - b.y) < 1e-5f

    @Test fun drehenDrehtSichtbarImUhrzeigersinnAuchMitSpiegelung() {
        val p = Offset(0.2f, 0.1f)
        for (h in listOf(false, true)) for (v in listOf(false, true)) for (r in listOf(0, 90, 180, 270)) {
            val s = EditStand(rotation = r, flipH = h, flipV = v)
            val nachher = kette(EditorRegeln.drehe90(s), p)
            assertTrue("r=$r h=$h v=$v", nah(nachher, dreheSichtbar(kette(s, p))))
        }
    }

    @Test fun rahmenDrehtMitUndMeintDieselbeStelle() {
        val r = Rect(0.1f, 0.2f, 0.4f, 0.9f)
        val s = EditorRegeln.drehe90(EditStand(crop = r))
        val c = s.crop!!
        // Ecke oben links des alten Rahmens liegt nach dem Drehen oben rechts
        assertTrue(nah(dreheSichtbar(Offset(r.left, r.top)), Offset(c.right, c.top)))
        assertEquals(r.width, c.height, 1e-5f)
        assertEquals(r.height, c.width, 1e-5f)
    }

    @Test fun viermalDrehenIstWiederDasselbe() {
        var s = EditStand(flipH = true, crop = Rect(0.1f, 0.2f, 0.4f, 0.9f))
        repeat(4) { s = EditorRegeln.drehe90(s) }
        assertEquals(0, s.rotation)
        assertTrue(EditorRegeln.gleich(s.crop, Rect(0.1f, 0.2f, 0.4f, 0.9f)))
    }

    @Test fun spiegelnNimmtDenRahmenMit() {
        val s = EditorRegeln.spiegleH(EditStand(crop = Rect(0.1f, 0.2f, 0.4f, 0.9f)))
        assertTrue(EditorRegeln.gleich(s.crop, Rect(0.6f, 0.2f, 0.9f, 0.9f)))
        val v = EditorRegeln.spiegleV(EditStand(crop = Rect(0.1f, 0.2f, 0.4f, 0.9f)))
        assertTrue(EditorRegeln.gleich(v.crop, Rect(0.1f, 0.1f, 0.4f, 0.8f)))
    }

    @Test fun winkelInZehntelGradUndBegrenzt() {
        assertEquals(1.3f, EditorRegeln.winkel(1.26f), 1e-6f)
        assertEquals(45f, EditorRegeln.winkel(80f), 1e-6f)
        assertEquals(-45f, EditorRegeln.winkel(-80f), 1e-6f)
    }

    @Test fun vollerRahmenIstKeinZuschnitt() {
        assertNull(EditorRegeln.alsZuschnitt(EditorRegeln.GANZ))
        assertTrue(EditorRegeln.alsZuschnitt(Rect(0f, 0f, 0.5f, 1f)) != null)
    }

    @Test fun verhaeltnisRahmenPasstInsBild() {
        // Querbild 4:3, Rahmen 1:1 → normiert 0,75; volle Hoehe, mittig
        val n = EditorRegeln.normiert(1f, 4f / 3f)
        val r = EditorRegeln.rahmenMitVerhaeltnis(n)
        assertEquals(1f, r.height, 1e-5f)
        assertEquals(0.75f, r.width, 1e-5f)
        assertEquals(0.5f, r.center.x, 1e-5f)
    }

    @Test fun eckeZiehenHaeltVerhaeltnisUndGegenecke() {
        val n = 0.75f
        val start = EditorRegeln.rahmenMitVerhaeltnis(n)
        val r = EditorRegeln.ziehen(start, Griff.UR, -0.2f, -0.05f, n)
        assertEquals(n, r.width / r.height, 1e-4f)
        assertEquals(start.left, r.left, 1e-5f)
        assertEquals(start.top, r.top, 1e-5f)
    }

    @Test fun kanteZiehenOhneVerhaeltnisBewegtNurDieseKante() {
        val r = EditorRegeln.ziehen(EditorRegeln.GANZ, Griff.L, 0.3f, 0.5f)
        assertEquals(Rect(0.3f, 0f, 1f, 1f), r)
    }

    @Test fun kanteZiehenMitVerhaeltnisBleibtImBild() {
        val n = 1f
        val r = EditorRegeln.ziehen(Rect(0.3f, 0.3f, 0.7f, 0.7f), Griff.R, 0.5f, 0f, n)
        assertTrue(r.left >= -1e-5f && r.top >= -1e-5f && r.right <= 1f + 1e-5f && r.bottom <= 1f + 1e-5f)
        assertEquals(n, r.width / r.height, 1e-4f)
    }

    @Test fun rahmenHatMindestgroesse() {
        val r = EditorRegeln.ziehen(EditorRegeln.GANZ, Griff.R, -2f, 0f)
        assertTrue(r.width >= EditorRegeln.MIN_RAHMEN - 1e-6f)
    }

    @Test fun verschiebenBleibtImBild() {
        val r = EditorRegeln.ziehen(Rect(0.5f, 0.5f, 0.9f, 0.9f), Griff.VERSCHIEBEN, 0.5f, -1f)
        assertTrue(EditorRegeln.gleich(r, Rect(0.6f, 0f, 1f, 0.4f)))
    }

    @Test fun verlaufZurueckUndVor() {
        val v = EditVerlauf()
        v.setze(EditStand(brightness = 10))
        v.setze(EditStand(brightness = 20))
        v.zurueck()
        assertEquals(10, v.aktuell.brightness)
        assertTrue(v.kannVor)
        v.vor()
        assertEquals(20, v.aktuell.brightness)
        v.zurueck(); v.setze(EditStand(contrast = 5))
        assertFalse(v.kannVor)
    }

    @Test fun gleicherStandIstKeinSchritt() {
        val v = EditVerlauf()
        v.setze(EditStand())
        assertFalse(v.kannZurueck)
    }

    @Test fun geraetefotosNurAlsJpegBearbeitbar() {
        for (n in listOf("20240501_120000.jpg", "IMG.JPEG", "a.jfif")) assertTrue(n, EditorRegeln.lokalBearbeitbar(n))
        for (n in listOf("Screenshot.png", "a.heic", "a.webp", "a.gif", "ohne_endung")) assertFalse(n, EditorRegeln.lokalBearbeitbar(n))
    }
}
