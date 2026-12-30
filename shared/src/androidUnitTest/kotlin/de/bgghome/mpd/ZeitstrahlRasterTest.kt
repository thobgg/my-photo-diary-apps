package de.bgghome.mpd

import de.bgghome.mpd.api.TimelineItem
import de.bgghome.mpd.ui.buildLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/*
 * Rasterindex im Zeitstrahl (30.12.2026): Steht der Erinnerungs-Streifen
 * ueber den Gruppen, ist er die erste Zeile des Rasters. Die Listen je
 * Rasterindex muessen ihn mitzaehlen — sonst zeigen Anker, Datums-Chip,
 * Regler und Vorausladen auf die Kachel daneben.
 */
class ZeitstrahlRasterTest {
    private val fotos = listOf(
        TimelineItem(date = "2026-12-30", space = "shared", album = "a", file = "1.jpg"),
        TimelineItem(date = "2026-12-29", space = "shared", album = "a", file = "2.jpg"),
        TimelineItem(date = "2026-11-02", space = "shared", album = "a", file = "3.jpg"),
    )
    private val monat = 1 // DENSITY_MONTH

    @Test fun ohneStreifenBeginntDasRasterMitDerErstenGruppe() {
        val l = buildLayout(fotos, monat)
        // Kopf, 1.jpg, 2.jpg, Kopf, 3.jpg
        assertEquals(5, l.indexItems.size)
        assertNull(l.indexItems[0])
        assertEquals("1.jpg", l.indexItems[1]?.file)
        assertEquals("3.jpg", l.indexItems[4]?.file)
    }

    @Test fun mitStreifenRuecktAllesUmEinsUndDieListenBleibenGleichLang() {
        val ohne = buildLayout(fotos, monat)
        val mit = buildLayout(fotos, monat, kopfzeile = true)
        assertEquals(ohne.indexItems.size + 1, mit.indexItems.size)
        assertEquals(mit.indexItems.size, mit.indexLabels.size)
        assertNull(mit.indexItems[0])
        assertNull(mit.indexItems[1])
        assertEquals("1.jpg", mit.indexItems[2]?.file)
        assertEquals("3.jpg", mit.indexItems[5]?.file)
        // Die Streifenzeile traegt das Label der ersten Gruppe.
        assertEquals(mit.indexLabels[1], mit.indexLabels[0])
    }

    @Test fun leererZeitstrahlBekommtKeineStreifenzeile() {
        assertEquals(0, buildLayout(emptyList(), monat, kopfzeile = true).indexItems.size)
    }
}
