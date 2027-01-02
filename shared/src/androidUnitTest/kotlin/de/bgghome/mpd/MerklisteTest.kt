package de.bgghome.mpd

import de.bgghome.mpd.data.Merkliste
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/*
 * Die Merkliste haengt an Server und Konto (02.01.2027). Vorher galt nach
 * einem Wechsel als gesichert, was auf dem neuen Server nie angekommen war.
 */
class MerklisteTest {

    @get:Rule val tmp = TemporaryFolder()

    private val nas = "https://nas.example.org"

    @Test fun jederServerUndJedesKontoHatSeineEigeneListe() {
        val ordner = tmp.root
        val anna = Merkliste.datei(ordner, nas, "anna")!!
        Merkliste.eintragen(anna, "i1")
        Merkliste.eintragen(anna, "v2")

        assertEquals(setOf("i1", "v2"), Merkliste.lesen(Merkliste.datei(ordner, nas, "anna")))
        // Anderes Konto, anderer Server: dort ist nichts gesichert.
        assertEquals(emptySet<String>(), Merkliste.lesen(Merkliste.datei(ordner, nas, "bernd")))
        assertEquals(
            emptySet<String>(),
            Merkliste.lesen(Merkliste.datei(ordner, "https://andere.example.org", "anna")),
        )
        // Zurueck zum ersten Konto: die Liste ist noch da.
        assertEquals(setOf("i1", "v2"), Merkliste.lesen(Merkliste.datei(ordner, nas, "anna")))
    }

    @Test fun schraegstrichAmEndeIstDerselbeServer() {
        assertEquals(Merkliste.dateiname(nas, "anna"), Merkliste.dateiname("$nas/", "anna"))
        assertNotEquals(Merkliste.dateiname(nas, "anna"), Merkliste.dateiname(nas, "anna2"))
        // Server und Konto duerfen nicht ineinanderlaufen.
        assertNotEquals(Merkliste.dateiname("a", "bc"), Merkliste.dateiname("ab", "c"))
    }

    @Test fun ohneAnmeldungGiltNichtsAlsGesichert() {
        File(tmp.root, Merkliste.ALT).writeText("i1\n")
        assertNull(Merkliste.datei(tmp.root, null, "anna"))
        assertNull(Merkliste.datei(tmp.root, nas, null))
        assertNull(Merkliste.datei(tmp.root, "", "anna"))
        assertEquals(emptySet<String>(), Merkliste.lesen(null))
        // Die alte Datei bleibt liegen, bis eine Anmeldung sie uebernimmt.
        assertTrue(File(tmp.root, Merkliste.ALT).isFile)
    }

    @Test fun alteListeGehtAnDieGeltendeAnmeldungUndNurAnDiese() {
        val ordner = tmp.root
        File(ordner, Merkliste.ALT).writeText("i1\ni2\n\n")

        val anna = Merkliste.datei(ordner, nas, "anna")!!
        assertEquals(setOf("i1", "i2"), Merkliste.lesen(anna))
        assertFalse(File(ordner, Merkliste.ALT).exists())
        // Wer danach kommt, erbt nichts.
        assertEquals(emptySet<String>(), Merkliste.lesen(Merkliste.datei(ordner, nas, "bernd")))
    }

    @Test fun alteListeWirdAngehaengtWennEsDieNeueSchonGibt() {
        val ordner = tmp.root
        Merkliste.eintragen(Merkliste.datei(ordner, nas, "anna")!!, "i9")
        File(ordner, Merkliste.ALT).writeText("i1\n")

        assertEquals(setOf("i9", "i1"), Merkliste.lesen(Merkliste.datei(ordner, nas, "anna")))
        assertFalse(File(ordner, Merkliste.ALT).exists())
    }

    @Test fun weitereFelderEinerZeileStoerenDenSchluesselNicht() {
        val f = Merkliste.datei(tmp.root, nas, "anna")!!
        f.writeText("i1|spaeter-mehr\n  \nv2\n")
        assertEquals(setOf("i1", "v2"), Merkliste.lesen(f))
    }

    // -- Bestaetigte Sicherungen (Pruefsumme, 02.01.2027) --------------------

    private val sha = "a".repeat(64)

    @Test fun nurEintraegeMitPruefsummeUndServernameSindBestaetigt() {
        val f = Merkliste.datei(tmp.root, nas, "anna")!!
        Merkliste.eintragen(f, "i1")                                     // alter Server
        Merkliste.eintragen(f, "i2", sha, "2026-06-21_11-24-30-a.jpg")   // bestaetigt
        Merkliste.eintragen(f, "i3", "keine-pruefsumme", "x.jpg")        // unbrauchbar
        Merkliste.eintragen(f, "i4", sha, null)                          // Name fehlt
        Merkliste.eintragen(f, "v5", sha, "2026-06-21_11-25-00-a-2.mp4")
        // Von Hand oder durch einen Absturz verdorbene Zeilen zaehlen beim
        // Lesen nicht als bestaetigt, auch wenn sie drei Felder haben.
        f.appendText("i6|kaputt|x.jpg\n")
        f.appendText("i7|${sha.dropLast(1)}|x.jpg\n")
        f.appendText("i8|$sha|\n")

        // Gesichert sind alle …
        assertEquals(setOf("i1", "i2", "i3", "i4", "v5", "i6", "i7", "i8"), Merkliste.lesen(f))
        // … vom Geraet duerften nur zwei.
        assertEquals(
            mapOf("i2" to "2026-06-21_11-24-30-a.jpg", "v5" to "2026-06-21_11-25-00-a-2.mp4"),
            Merkliste.bestaetigt(f),
        )
        assertEquals(emptyMap<String, String>(), Merkliste.bestaetigt(null))
    }

    @Test fun alteListeEnthaeltNichtsBestaetigtes() {
        File(tmp.root, Merkliste.ALT).writeText("i1\ni2\n")
        val f = Merkliste.datei(tmp.root, nas, "anna")!!
        assertEquals(setOf("i1", "i2"), Merkliste.lesen(f))
        assertEquals(emptyMap<String, String>(), Merkliste.bestaetigt(f))
    }

    @Test fun andereListenHabenIhrenEigenenVornamenUndIhreEigeneAlteDatei() {
        File(tmp.root, "backup-rejected.txt").writeText("i7|roh.dng\n")
        File(tmp.root, Merkliste.ALT).writeText("i1\n")
        val abgelehnt = Merkliste.datei(tmp.root, nas, "anna", "backup-rejected")!!
        assertEquals(listOf("i7|roh.dng"), Merkliste.zeilen(abgelehnt))
        assertTrue(abgelehnt.name.startsWith("backup-rejected-"))
        // Die Merkliste selbst bleibt davon unberuehrt.
        assertTrue(File(tmp.root, Merkliste.ALT).isFile)
        assertEquals(setOf("i1"), Merkliste.lesen(Merkliste.datei(tmp.root, nas, "anna")))
    }
}
