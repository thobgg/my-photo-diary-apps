package de.bgghome.mpd.data

import java.io.File

/**
 * Der Eingang: hereingereichte Dateien („Teilen mit MPD"), die auf ihren
 * Upload warten (02.01.2027).
 *
 * Bis 1.26.4 lud der Bildschirm sie selbst hoch: App zu hiess Abbruch,
 * und ein belegter Name war eine Fehlermeldung. Der Hintergrundlauf kann
 * die Adresse einer geteilten Datei aber nicht spaeter lesen: Android
 * gibt den Zugriff nur, solange die empfangende Oberflaeche lebt
 * („Permissions are temporary, so once the client app's task stack is
 * finished, the file is no longer accessible", Android-Doku „Sharing
 * files"). Deshalb wird sofort in diesen Ordner kopiert, wie es auch der
 * Nextcloud-Client tut, und von hier laedt der UploadWorker hoch.
 *
 * Alles, was der Upload spaeter braucht, steht im Dateinamen:
 * `<mediathek-ms>_<laufnummer>_<i|v>.<ext>`. Eine halb kopierte Datei
 * heisst bis zum Schluss `….part` und wird nie hochgeladen.
 */
internal object Eingang {

    const val ORDNER = "eingang"
    private const val TEIL = ".part"
    private val NAME = Regex("""^(\d{1,19})_(\d+)_([iv])\.([a-z0-9]{1,8})$""")

    class Eintrag(
        val datei: File,
        /** Aufnahmezeit laut Mediathek beim Teilen: Rueckfall, wenn das EXIF schweigt. */
        val mediathekMs: Long,
        val istVideo: Boolean,
        val ext: String,
    )

    /** Endung fuer den Dateinamen: nur Buchstaben und Ziffern, sonst jpg. */
    fun endung(roh: String): String =
        roh.lowercase().takeIf { Regex("^[a-z0-9]{1,8}$").matches(it) } ?: "jpg"

    /**
     * Zwei Pfade fuer eine neue Datei: erst nach [Pair.first] kopieren,
     * dann nach [Pair.second] umbenennen. Legt den Ordner an.
     */
    @Synchronized
    fun neu(ordner: File, mediathekMs: Long, istVideo: Boolean, ext: String): Pair<File, File> {
        ordner.mkdirs()
        val art = if (istVideo) "v" else "i"
        val e = endung(ext)
        var nr = System.nanoTime()
        while (true) {
            val fertig = File(ordner, "${mediathekMs.coerceAtLeast(0)}_${nr}_$art.$e")
            val teil = File(ordner, fertig.name + TEIL)
            if (!fertig.exists() && teil.createNewFile()) return teil to fertig
            nr++
        }
    }

    /** Was fertig kopiert im Eingang liegt, in der Reihenfolge des Teilens. */
    fun lesen(ordner: File): List<Eintrag> {
        val dateien = ordner.listFiles() ?: return emptyList()
        return dateien.mapNotNull { f ->
            val m = NAME.matchEntire(f.name) ?: return@mapNotNull null
            val (ms, nr, art, ext) = m.destructured
            Triple(nr.toLongOrNull() ?: return@mapNotNull null, f, Eintrag(
                f, ms.toLongOrNull() ?: return@mapNotNull null, art == "v", ext,
            ))
        }.sortedBy { it.first }.map { it.third }
    }

    /**
     * Liegengebliebene Teildateien wegraeumen (App waehrend des Kopierens
     * beendet). Nur was seit [aelterAlsMs] nicht mehr angefasst wurde:
     * eine Kopie, die gerade laeuft, bleibt.
     */
    fun raeumeTeile(ordner: File, jetztMs: Long, aelterAlsMs: Long = 60 * 60 * 1000L) {
        ordner.listFiles()?.forEach { f ->
            if (f.name.endsWith(TEIL) && jetztMs - f.lastModified() > aelterAlsMs) f.delete()
        }
    }
}
