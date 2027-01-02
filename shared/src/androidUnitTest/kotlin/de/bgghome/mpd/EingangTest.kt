package de.bgghome.mpd

import de.bgghome.mpd.data.Eingang
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/*
 * Der Eingang fuer geteilte Dateien (02.01.2027): was der Hintergrundlauf
 * hochlaedt, und vor allem, was er NICHT anfassen darf.
 */
class EingangTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun ablegen(ordner: File, ms: Long, video: Boolean, ext: String, inhalt: String): File {
        val (teil, fertig) = Eingang.neu(ordner, ms, video, ext)
        teil.writeText(inhalt)
        assertTrue(teil.renameTo(fertig))
        return fertig
    }

    @Test fun wasFertigKopiertIstKommtInDerReihenfolgeDesTeilens() {
        val ordner = File(tmp.root, Eingang.ORDNER)
        val a = ablegen(ordner, 1_750_000_000_000, false, "jpg", "a")
        val b = ablegen(ordner, 1_600_000_000_000, true, "MP4", "b")
        val c = ablegen(ordner, 0, false, "heic", "c")

        val liste = Eingang.lesen(ordner)
        assertEquals(listOf(a, b, c), liste.map { it.datei })
        assertEquals(listOf(1_750_000_000_000, 1_600_000_000_000, 0L), liste.map { it.mediathekMs })
        assertEquals(listOf(false, true, false), liste.map { it.istVideo })
        assertEquals(listOf("jpg", "mp4", "heic"), liste.map { it.ext })
    }

    @Test fun halbKopiertesWirdNieHochgeladen() {
        val ordner = File(tmp.root, Eingang.ORDNER)
        val (teil, fertig) = Eingang.neu(ordner, 5, false, "jpg")
        teil.writeText("halb")
        // Die App stirbt hier: es gibt nur die Teildatei.
        assertEquals(emptyList<File>(), Eingang.lesen(ordner).map { it.datei })
        assertFalse(fertig.exists())
        // Fremdes im Ordner zaehlt ebenfalls nicht.
        File(ordner, "irgendwas.txt").writeText("x")
        File(ordner, "12_34_x.jpg").writeText("x")
        assertEquals(emptyList<File>(), Eingang.lesen(ordner).map { it.datei })
    }

    @Test fun gleicheZeitGibtZweiDateien() {
        val ordner = File(tmp.root, Eingang.ORDNER)
        val a = ablegen(ordner, 7, false, "jpg", "a")
        val b = ablegen(ordner, 7, false, "jpg", "b")
        assertTrue(a != b)
        assertEquals(listOf("a", "b"), Eingang.lesen(ordner).map { it.datei.readText() })
    }

    @Test fun endungTraegtNurBuchstabenUndZiffern() {
        assertEquals("jpg", Eingang.endung("JPG"))
        assertEquals("heic", Eingang.endung("heic"))
        // Ein Anzeigename einer fremden App ist nicht vertrauenswuerdig.
        assertEquals("jpg", Eingang.endung("../../x"))
        assertEquals("jpg", Eingang.endung("jpg?x=1"))
        assertEquals("jpg", Eingang.endung(""))
        assertEquals("jpg", Eingang.endung("ganzlangeendung"))
    }

    @Test fun nurAlteTeildateienWerdenWeggeraeumt() {
        val ordner = File(tmp.root, Eingang.ORDNER)
        val (alt, _) = Eingang.neu(ordner, 1, false, "jpg")
        val (laufend, _) = Eingang.neu(ordner, 2, false, "jpg")
        val fertig = ablegen(ordner, 3, false, "jpg", "c")
        val jetzt = System.currentTimeMillis()
        alt.setLastModified(jetzt - 2 * 60 * 60 * 1000L)
        fertig.setLastModified(jetzt - 2 * 60 * 60 * 1000L)

        Eingang.raeumeTeile(ordner, jetzt)
        assertFalse(alt.exists())
        assertTrue(laufend.exists())   // wird vielleicht gerade kopiert
        assertTrue(fertig.exists())    // Fertiges wartet beliebig lange
    }
}
