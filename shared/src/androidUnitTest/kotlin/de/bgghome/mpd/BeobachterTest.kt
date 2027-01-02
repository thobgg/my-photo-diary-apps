package de.bgghome.mpd

import androidx.work.WorkInfo.State
import de.bgghome.mpd.data.UploadWorker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nach einer neuen Aufnahme: Kommt ein weiterer Sicherungslauf dazu?
 *
 * Nur wenn keiner wartet. Ein wartender liest die Mediathek erst beim Start
 * und sieht die Aufnahme. Ein laufender hat sie vielleicht schon gelesen;
 * dann muss einer dahinter.
 */
class BeobachterTest {

    @Test
    fun `kein Lauf da - es kommt einer dazu`() {
        assertFalse(UploadWorker.wartetSchonEiner(emptyList()))
    }

    @Test
    fun `nur fertige Laeufe - es kommt einer dazu`() {
        assertFalse(UploadWorker.wartetSchonEiner(listOf(State.SUCCEEDED, State.CANCELLED, State.FAILED)))
    }

    @Test
    fun `ein Lauf laeuft gerade - es kommt einer dahinter`() {
        // Der Fall, den KEEP verschluckt haette: Aufnahme waehrend eines
        // langen Uploads.
        assertFalse(UploadWorker.wartetSchonEiner(listOf(State.RUNNING)))
    }

    @Test
    fun `ein Lauf wartet auf Netz oder auf seine Wiederholung - keiner dazu`() {
        assertTrue(UploadWorker.wartetSchonEiner(listOf(State.ENQUEUED)))
    }

    @Test
    fun `einer laeuft und einer haengt schon dahinter - keiner dazu`() {
        // Sonst wuechse die Kette mit jeder Aufnahme waehrend eines Uploads.
        assertTrue(UploadWorker.wartetSchonEiner(listOf(State.RUNNING, State.BLOCKED)))
    }
}
