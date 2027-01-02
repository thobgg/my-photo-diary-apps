package de.bgghome.mpd.data

import de.bgghome.mpd.api.MpdApi
import de.bgghome.mpd.api.MpdHttpException
import de.bgghome.mpd.api.UploadAntwort
import de.bgghome.mpd.api.fileCheck
import de.bgghome.mpd.api.uploadFile
import de.bgghome.mpd.api.uploadFileGeprueft
import java.io.File
import java.io.IOException

/**
 * Was der Upload-Baustein vom Server braucht. Als Schnittstelle, damit der
 * Ablauf ohne Netz getestet werden kann.
 */
internal interface UploadZiel {

    /** Antwort auf die Vorabfrage. */
    sealed interface Vorab {
        data object NichtDa : Vorab
        data class Da(val name: String) : Vorab

        /** Aelterer Server ohne Pruefsumme (vor 3.0.550). */
        data object KenntDerServerNicht : Vorab
    }

    suspend fun liegtSchonDa(space: String, album: String, name: String, sha256: String, groesse: Long): Vorab

    /** PUT; [sha256] null = ohne Pruefsummen-Kopf (alter Vertrag, 409 bei belegtem Namen). */
    suspend fun lade(space: String, album: String, name: String, datei: File, sha256: String?): UploadAntwort
}

/** Das Ziel im Betrieb: die API des Servers. */
internal class ServerZiel(private val api: MpdApi, private val baseUrl: String) : UploadZiel {
    override suspend fun liegtSchonDa(
        space: String, album: String, name: String, sha256: String, groesse: Long,
    ): UploadZiel.Vorab = try {
        api.fileCheck(baseUrl, space, album, name, sha256, groesse)
            ?.let { UploadZiel.Vorab.Da(it) } ?: UploadZiel.Vorab.NichtDa
    } catch (e: MpdHttpException) {
        // Die Route gibt es erst seit der Pruefsumme im Server.
        if (e.routeMissing || e.code == 405) UploadZiel.Vorab.KenntDerServerNicht else throw e
    }

    override suspend fun lade(
        space: String, album: String, name: String, datei: File, sha256: String?,
    ): UploadAntwort =
        if (sha256 != null) api.uploadFileGeprueft(baseUrl, space, album, name, datei, sha256)
        else { api.uploadFile(baseUrl, space, album, name, datei); UploadAntwort(name, null, false) }
}

/**
 * EIN Upload-Ablauf fuer Kamera-Backup, Teilen und die Ordner am PC
 * (02.01.2027, UPLOAD.md Abschnitt 4 und Befund C3). Vorher standen drei
 * Kopien derselben Logik im Code, jede mit denselben Luecken.
 *
 *  1. Vorabfrage: Liegt genau dieser Inhalt schon da? Dann wird nichts
 *     uebertragen (Muster Immich: erst fragen, dann laden).
 *  2. PUT mit Pruefsumme. Der Server rechnet mit, erkennt Dubletten am
 *     Inhalt und vergibt bei belegtem Namen selbst den Ausweichnamen.
 *  3. Bestaetigt ist die Sicherung nur, wenn der Server dieselbe
 *     Pruefsumme meldet.
 *
 * Ein Server ohne Pruefsumme wird an der fehlenden Vorabfrage erkannt;
 * dann laeuft der alte Weg (409, Ausweichnamen -2 … -6), und das Ergebnis
 * gilt als gesichert, aber NICHT als bestaetigt.
 */
internal class Hochlader(private val ziel: UploadZiel) {

    sealed interface Ergebnis {
        /**
         * Liegt auf dem Server unter [name]. [sha256] ist gesetzt, wenn der
         * Server genau diese Pruefsumme bestaetigt hat; null heisst
         * gesichert ohne Beleg.
         */
        data class Gesichert(val name: String, val sha256: String?, val warSchonDa: Boolean) : Ergebnis

        /** Der Server nimmt diese Datei nie an (Format, Name, Groesse). */
        data class Abgelehnt(val grund: String) : Ergebnis

        /** Diesmal nicht; beim naechsten Lauf wieder versuchen. */
        data class Fehler(val grund: String) : Ergebnis

        /** Kein Netz oder Server nicht erreichbar: den Lauf abbrechen. */
        data object NetzWeg : Ergebnis
    }

    /** Fuer diesen Lauf gemerkt, damit nicht jede Datei neu fragt. */
    private var alterServer = false

    suspend fun sichere(space: String, album: String, name: String, datei: File, sha256: String): Ergebnis =
        try {
            var fertig: Ergebnis? = null
            if (!alterServer) {
                when (val v = ziel.liegtSchonDa(space, album, name, sha256, datei.length())) {
                    is UploadZiel.Vorab.Da -> fertig = Ergebnis.Gesichert(v.name, sha256, warSchonDa = true)
                    UploadZiel.Vorab.KenntDerServerNicht -> alterServer = true
                    UploadZiel.Vorab.NichtDa -> Unit
                }
            }
            fertig ?: if (alterServer) ohnePruefsumme(space, album, name, datei, sha256)
            else bestaetigt(ziel.lade(space, album, name, datei, sha256), sha256)
        } catch (e: MpdHttpException) {
            ausHttp(e)
        } catch (e: IOException) {
            Ergebnis.NetzWeg
        }

    private fun bestaetigt(antwort: UploadAntwort, sha256: String): Ergebnis =
        Ergebnis.Gesichert(
            name = antwort.filename,
            sha256 = sha256.takeIf { antwort.sha256 == it },
            warSchonDa = antwort.duplicate,
        )

    /** Der Weg bis 1.26.4: bei 409 selbst weiterzaehlen, hoechstens bis -6. */
    private suspend fun ohnePruefsumme(
        space: String, album: String, name: String, datei: File, sha256: String,
    ): Ergebnis {
        val punkt = name.lastIndexOf('.')
        val stamm = if (punkt > 0) name.substring(0, punkt) else name
        val endung = if (punkt > 0) name.substring(punkt) else ".jpg"
        for (versuch in 1..6) {
            val kandidat = if (versuch == 1) name else "$stamm-$versuch$endung"
            try {
                return bestaetigt(ziel.lade(space, album, kandidat, datei, null).copy(filename = kandidat), sha256)
            } catch (e: MpdHttpException) {
                if (e.code != 409) throw e
            }
        }
        return Ergebnis.Fehler("Namenskollision nicht aufloesbar: $name")
    }

    private fun ausHttp(e: MpdHttpException): Ergebnis {
        val grund = e.detail.ifBlank { "HTTP ${e.code}" }
        return when (e.code) {
            // Unbekannte Endung, unbrauchbarer Name, zu gross: aendert sich
            // nicht dadurch, dass man es nochmal versucht.
            400, 413, 415 -> Ergebnis.Abgelehnt(grund)
            // 422 = unterwegs veraendert (Pruefsumme weicht ab), 403 = Rechte
            // koennen sich aendern, 5xx erst recht: naechster Lauf.
            else -> Ergebnis.Fehler(grund)
        }
    }
}
