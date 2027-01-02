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
        assertEquals(emptyList<TimelineItem>(), r.freigebbar)
    }

    @Test fun gesicherteAufnahmeErscheintNichtDoppelt() {
        // Auf dem Geraet unter dem Kameranamen, oben unter dem Stempel.
        val aufGeraet = lokal("20260621_112430.jpg", "2026-06-21T11:24:30", "k1")
        val r = berechneStrom(oben, listOf(aufGeraet), emptySet(), filter = null)
        assertEquals(oben, r.feed)
        // Gesichert laut Stempel, aber nicht bestaetigt: bleibt auf dem Geraet.
        assertEquals(emptyList<TimelineItem>(), r.freigebbar)
    }

    @Test fun ungesicherteAufnahmeWirdNachDatumEinsortiert() {
        val neu = lokal("20260620_180000.jpg", "2026-06-20T18:00:00", "k2")
        val r = berechneStrom(oben, listOf(neu), emptySet(), filter = null)
        assertEquals(listOf(oben[0], neu, oben[1]), r.feed)
        assertEquals(emptyList<TimelineItem>(), r.freigebbar)
    }

    @Test fun ledgerZaehltAlsGesichert() {
        val neu = lokal("20260620_180000.jpg", "2026-06-20T18:00:00", "k2")
        val r = berechneStrom(oben, listOf(neu), setOf("k2"), filter = null)
        assertEquals(oben, r.feed)
        // Die Merkliste allein gibt nichts mehr zum Loeschen frei.
        assertEquals(emptyList<TimelineItem>(), r.freigebbar)
    }

    // -- Speicherplatz freigeben: nur Bestaetigtes (02.01.2027) -------------

    @Test fun freigebbarIstNurWasDerServerBestaetigtHat() {
        val perStempel = lokal("20260621_112430.jpg", "2026-06-21T11:24:30", "k1")
        val perMerkliste = lokal("20260620_180000.jpg", "2026-06-20T18:00:00", "k2")
        val bestaetigt = lokal("20260620_090000.jpg", "2026-06-20T09:00:00", "k3")
        val r = berechneStrom(
            oben, listOf(perStempel, perMerkliste, bestaetigt),
            ledger = setOf("k2", "k3"), filter = null,
            bestaetigt = mapOf("k3" to "2026-06-20_09-00-00-t.jpg"),
        )
        // Im Zeitstrahl gelten alle drei als gesichert …
        assertEquals(oben, r.feed)
        // … vom Geraet darf nur die eine.
        assertEquals(listOf(bestaetigt), r.freigebbar)
    }

    @Test fun bestaetigtAberAufDemServerGeloeschtBleibtAufDemGeraet() {
        val a = lokal("20260101_100000.jpg", "2026-01-01T10:00:00", "k7")
        val r = berechneStrom(
            oben, listOf(a), ledger = setOf("k7"), filter = null,
            bestaetigt = mapOf("k7" to "2026-01-01_10-00-00-t.jpg"),   // liegt nicht (mehr) oben
        )
        assertEquals(emptyList<TimelineItem>(), r.freigebbar)
    }

    @Test fun freigebenZaehltDenGanzenServerbestandNichtDenGefilterten() {
        val a = lokal("20260620_090000.jpg", "2026-06-20T09:00:00", "k3")
        // oben[1] liegt in „personal"; gefiltert wird auf „shared".
        val r = berechneStrom(
            oben, listOf(a), ledger = setOf("k3"), filter = "shared",
            bestaetigt = mapOf("k3" to "2026-06-20_09-00-00-t.jpg"),
        )
        assertEquals(listOf(a), r.freigebbar)
    }

    @Test fun ohneBestaetigungIstFreigebenGesperrt() {
        val alle = listOf(
            lokal("20260621_112430.jpg", "2026-06-21T11:24:30", "k1"),
            lokal("20260620_180000.jpg", "2026-06-20T18:00:00", "k2"),
        )
        val r = berechneStrom(oben, alle, ledger = setOf("k1", "k2"), filter = null)
        assertEquals(emptyList<TimelineItem>(), r.freigebbar)
    }

    @Test fun spaceFilterNachDemAbgleich() {
        val neu = lokal("20260620_180000.jpg", "2026-06-20T18:00:00", "k2")
        // Gesichert im ANDEREN Space: bleibt gesichert, auch wenn gefiltert.
        val imAnderen = lokal("20260621_112430.jpg", "2026-06-21T11:24:30", "k1")

        val geteilt = berechneStrom(oben, listOf(neu, imAnderen), emptySet(), filter = "shared")
        assertEquals(listOf(oben[0]), geteilt.feed)          // Geraet zaehlt nie zu „Geteilt"

        val persoenlich = berechneStrom(oben, listOf(neu, imAnderen), emptySet(), filter = "personal")
        assertEquals(listOf(neu, oben[1]), persoenlich.feed)
        assertEquals(emptyList<TimelineItem>(), persoenlich.freigebbar)
    }
}
