package de.bgghome.mpd

import de.bgghome.mpd.api.MpdHttpException
import de.bgghome.mpd.api.UploadAntwort
import de.bgghome.mpd.data.Hochlader
import de.bgghome.mpd.data.Hochlader.Ergebnis
import de.bgghome.mpd.data.UploadZiel
import de.bgghome.mpd.data.UploadZiel.Vorab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/*
 * Der gemeinsame Upload-Ablauf (02.01.2027), gegen einen nachgestellten
 * Server: was gilt als gesichert, was als bestaetigt, und was nie.
 */
class HochladerTest {

    @get:Rule val tmp = TemporaryFolder()

    private val sha = "a".repeat(64)
    private fun datei(): File = tmp.newFile().apply { writeText("inhalt") }

    /** Ein Server, der die Pruefsumme kennt; [belegt]: Name → Pruefsumme. */
    private class NeuerServer(val belegt: MutableMap<String, String> = mutableMapOf()) : UploadZiel {
        val vorabfragen = mutableListOf<String>()
        val uploads = mutableListOf<Pair<String, String?>>()
        var antwortSha: String? = null          // null = ehrlich die empfangene
        var fehlerBeimLaden: Exception? = null

        override suspend fun liegtSchonDa(
            space: String, album: String, name: String, sha256: String, groesse: Long,
        ): Vorab {
            vorabfragen += name
            val da = belegt.entries.firstOrNull { it.value == sha256 }?.key
            return if (da != null) Vorab.Da(da) else Vorab.NichtDa
        }

        override suspend fun lade(
            space: String, album: String, name: String, datei: File, sha256: String?,
        ): UploadAntwort {
            uploads += name to sha256
            fehlerBeimLaden?.let { throw it }
            var frei = name
            var n = 2
            while (frei in belegt) {
                frei = name.substringBeforeLast('.') + "-$n." + name.substringAfterLast('.')
                n++
            }
            belegt[frei] = sha256!!
            return UploadAntwort(frei, antwortSha ?: sha256, duplicate = false)
        }
    }

    /** Ein Server vor 3.0.550: keine Vorabfrage, 409 bei belegtem Namen, kein sha256. */
    private class AlterServer(val belegt: MutableSet<String> = mutableSetOf()) : UploadZiel {
        var vorabfragen = 0
        val uploads = mutableListOf<Pair<String, String?>>()

        override suspend fun liegtSchonDa(
            space: String, album: String, name: String, sha256: String, groesse: Long,
        ): Vorab { vorabfragen++; return Vorab.KenntDerServerNicht }

        override suspend fun lade(
            space: String, album: String, name: String, datei: File, sha256: String?,
        ): UploadAntwort {
            uploads += name to sha256
            if (name in belegt) throw MpdHttpException(409, "existiert bereits")
            belegt += name
            return UploadAntwort(name, null, duplicate = false)
        }
    }

    private fun sichere(ziel: UploadZiel, name: String = "a.jpg", h: Hochlader = Hochlader(ziel)) =
        runBlocking { h.sichere("shared", "2026", name, datei(), sha) }

    @Test fun neuerUploadIstGesichertUndBestaetigt() {
        val server = NeuerServer()
        assertEquals(Ergebnis.Gesichert("a.jpg", sha, warSchonDa = false), sichere(server))
        assertEquals(listOf("a.jpg" to sha), server.uploads)   // Pruefsumme geht mit
    }

    @Test fun vorhandenerInhaltWirdNichtUebertragen() {
        val server = NeuerServer(mutableMapOf("a-2.jpg" to sha))
        assertEquals(Ergebnis.Gesichert("a-2.jpg", sha, warSchonDa = true), sichere(server))
        assertEquals(emptyList<Pair<String, String?>>(), server.uploads)
    }

    @Test fun belegterNameMitAnderemInhaltBekommtDenNamenVomServer() {
        val server = NeuerServer(mutableMapOf("a.jpg" to "b".repeat(64)))
        // Der Name in der Merkliste muss der des Servers sein, nicht der angefragte.
        assertEquals(Ergebnis.Gesichert("a-2.jpg", sha, warSchonDa = false), sichere(server))
    }

    @Test fun ohneGleichePruefsummeVomServerGiltNichtsAlsBestaetigt() {
        val server = NeuerServer().apply { antwortSha = "c".repeat(64) }
        assertEquals(Ergebnis.Gesichert("a.jpg", null, warSchonDa = false), sichere(server))
    }

    @Test fun alterServerSichertAufDemAltenWegUndBestaetigtNichts() {
        val server = AlterServer(mutableSetOf("a.jpg", "a-2.jpg"))
        val h = Hochlader(server)
        assertEquals(Ergebnis.Gesichert("a-3.jpg", null, warSchonDa = false), sichere(server, h = h))
        // Ohne Pruefsummen-Kopf, damit der alte Vertrag (409) sicher gilt.
        assertEquals(listOf<Pair<String, String?>>("a.jpg" to null, "a-2.jpg" to null, "a-3.jpg" to null), server.uploads)
        // Fuer den Rest des Laufs gemerkt: keine zweite Vorabfrage.
        sichere(server, name = "b.jpg", h = h)
        assertEquals(1, server.vorabfragen)
    }

    @Test fun alterServerGibtNachSechsNamenAuf() {
        val server = AlterServer((listOf("a.jpg") + (2..6).map { "a-$it.jpg" }).toMutableSet())
        assertEquals(true, sichere(server) is Ergebnis.Fehler)
        assertEquals(6, server.uploads.size)
    }

    @Test fun abweichendePruefsummeIstEinFehlerFuerDenNaechstenLauf() {
        val server = NeuerServer().apply { fehlerBeimLaden = MpdHttpException(422, "Pruefsumme weicht ab") }
        assertEquals(Ergebnis.Fehler("Pruefsumme weicht ab"), sichere(server))
    }

    @Test fun wasDerServerNieNimmtIstAbgelehnt() {
        for (code in listOf(400, 413, 415)) {
            val server = NeuerServer().apply { fehlerBeimLaden = MpdHttpException(code, "nein") }
            assertEquals(Ergebnis.Abgelehnt("nein"), sichere(server))
        }
        // Rechte und Serverfehler koennen sich aendern.
        for (code in listOf(401, 403, 500, 503)) {
            val server = NeuerServer().apply { fehlerBeimLaden = MpdHttpException(code, "") }
            assertEquals(Ergebnis.Fehler("HTTP $code"), sichere(server))
        }
    }

    @Test fun ohneNetzBrichtDerLaufAb() {
        val server = NeuerServer().apply { fehlerBeimLaden = IOException("kein Netz") }
        assertEquals(Ergebnis.NetzWeg, sichere(server))
    }
}
