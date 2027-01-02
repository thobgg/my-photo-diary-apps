package de.bgghome.mpd.data

import androidx.exifinterface.media.ExifInterface
import java.io.File

/**
 * Der Name, unter dem eine Aufnahme auf dem Server abgelegt wird, an
 * einer Stelle fuer Kamera-Backup und Teilen (02.01.2027).
 *
 * Gebildet wird er aus der Datei, die tatsaechlich hochgeht: erst wenn
 * sie als Zwischendatei vorliegt, nicht vorher aus der Mediathek.
 */
internal object Uploadname {

    /**
     * `DateTimeOriginal` aus dem EXIF der Datei, roh. null bei Videos
     * (kein EXIF; dort bleibt die Mediathek) und wenn nichts lesbar ist.
     */
    fun exifZeit(datei: File, istVideo: Boolean): String? {
        if (istVideo) return null
        return runCatching {
            ExifInterface(datei.absolutePath).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
        }.getOrNull()
    }

    /** (Dateiname, Durchlauf-Ordner) fuer die fertige Zwischendatei. */
    fun fuer(
        datei: File,
        istVideo: Boolean,
        ext: String,
        mediathekMs: Long,
        kuerzel: Char,
    ): Pair<String, String> {
        val stempel = Stempel.upload(exifZeit(datei, istVideo), mediathekMs)
        return "$stempel-$kuerzel.$ext" to Stempel.jahr(stempel)
    }
}
