package de.bgghome.mpd

import de.bgghome.mpd.api.TimelineItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/*
 * Die Rechnung hinter dem gemischten Zeitstrahl, seit 01.01.2027 als reine
 * Funktion, damit sie im Ladelauf neben dem UI-Thread laufen kann. Diese
 * Tests halten fest, was sie vorher im ViewModel tat.
 */
class StromRechnungTest {

    private fun server(file: String, date: String, space: String = "shared") =
        TimelineItem(date = date, space = space, album = "2026", file = file)

    private fun lokal(file: String, date: String, key: String) =
        TimelineItem(date = date, space = "", album = "", file = file, localKey = key)

    private val oben = listOf(
        server("2026-06-21_11-24-30-t.jpg", "2026-06-21T11:24:30"),
        server("2026-06-20_09-00-00-t.jpg", "2026-06-20T09:00:00", space = "personal"),
    )

    @Test fun ohneGeraetBleibtDerServerbestandUnveraendert() {
        val r = berechneStrom(oben, emptyList(), emptySet(), filter = null)
        assertSame(oben, r.feed)
        assertEquals(emptyList<TimelineItem>(), r.gesichertAufGeraet)
    }

    @Test fun gesicherteAufnahmeErscheintNichtDoppelt() {
        // Auf dem Geraet unter dem Kameranamen, oben unter dem Stempel.
        val aufGeraet = lokal("20260621_112430.jpg", "2026-06-21T11:24:30", "k1")
        val r = berechneStrom(oben, listOf(aufGeraet), emptySet(), filter = null)
        assertEquals(oben, r.feed)
        assertEquals(listOf(aufGeraet), r.gesichertAufGeraet)
    }

    @Test fun ungesicherteAufnahmeWirdNachDatumEinsortiert() {
        val neu = lokal("20260620_180000.jpg", "2026-06-20T18:00:00", "k2")
        val r = berechneStrom(oben, listOf(neu), emptySet(), filter = null)
        assertEquals(listOf(oben[0], neu, oben[1]), r.feed)
        assertEquals(emptyList<TimelineItem>(), r.gesichertAufGeraet)
    }

    @Test fun ledgerZaehltAlsGesichert() {
        val neu = lokal("20260620_180000.jpg", "2026-06-20T18:00:00", "k2")
        val r = berechneStrom(oben, listOf(neu), setOf("k2"), filter = null)
        assertEquals(oben, r.feed)
        assertEquals(listOf(neu), r.gesichertAufGeraet)
    }

    @Test fun spaceFilterNachDemAbgleich() {
        val neu = lokal("20260620_180000.jpg", "2026-06-20T18:00:00", "k2")
        // Gesichert im ANDEREN Space: bleibt gesichert, auch wenn gefiltert.
        val imAnderen = lokal("20260621_112430.jpg", "2026-06-21T11:24:30", "k1")

        val geteilt = berechneStrom(oben, listOf(neu, imAnderen), emptySet(), filter = "shared")
        assertEquals(listOf(oben[0]), geteilt.feed)          // Geraet zaehlt nie zu „Geteilt"

        val persoenlich = berechneStrom(oben, listOf(neu, imAnderen), emptySet(), filter = "personal")
        assertEquals(listOf(neu, oben[1]), persoenlich.feed)
        assertEquals(listOf(imAnderen), persoenlich.gesichertAufGeraet)
    }
}
