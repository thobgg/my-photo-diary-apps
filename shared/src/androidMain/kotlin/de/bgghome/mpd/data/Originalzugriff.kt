package de.bgghome.mpd.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import java.io.InputStream

/**
 * Geraetefotos so lesen, wie sie auf dem Geraet liegen.
 *
 * Android gibt einer App seit Version 10 nicht die Datei heraus, sondern
 * eine Fassung mit genulltem Aufnahmeort: gleiche Laenge, aber Breite,
 * Laenge und Hoehe stehen als 0/0 im EXIF. Gemessen am 01.01.2027 mit
 * einem Kunstbild: 19 Bytes auf null, aus 48,1°/11,6° wurde 0°/0°. Bis
 * 1.26.3 ging genau diese Fassung in den Upload und in die lokale
 * Bearbeitung, das Foto lag danach ohne Ort im Archiv.
 *
 * Die unveraenderte Datei bekommt, wer ACCESS_MEDIA_LOCATION haelt UND sie
 * mit MediaStore.setRequireOriginal ausdruecklich verlangt (Android-Doku
 * "Location information in photos"). Beides steckt hier, damit keine
 * Lesestelle es vergessen kann.
 */
object Originalzugriff {

    /** Ab Android 10 noetig; darunter liefert das System ohnehin das Original. */
    val RECHTE: Array<String> =
        if (Build.VERSION.SDK_INT >= 29) arrayOf(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
        else emptyArray()

    fun erlaubt(context: Context): Boolean = RECHTE.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Die Adresse, unter der das System die unveraenderte Datei liefert.
     * Nur fuer Eintraege der Mediathek: eine geteilte Datei aus einer
     * fremden App kennt die Anforderung nicht, dort entscheidet die
     * teilende App, was sie herausgibt.
     */
    fun uri(context: Context, uri: Uri): Uri =
        if (Build.VERSION.SDK_INT >= 29 && uri.authority == MediaStore.AUTHORITY && erlaubt(context)) {
            MediaStore.setRequireOriginal(uri)
        } else {
            uri
        }

    /**
     * Oeffnet das Original; verweigert das System es trotz Recht (die Doku
     * gibt keine Zusage), bleibt der bisherige Weg, damit eine Sicherung
     * nicht an der Ortsangabe scheitert.
     */
    fun oeffnen(context: Context, uri: Uri): InputStream? {
        val original = uri(context, uri)
        if (original != uri) {
            try {
                return context.contentResolver.openInputStream(original)
            } catch (_: UnsupportedOperationException) {
            } catch (_: SecurityException) {
            } catch (_: java.io.FileNotFoundException) {
            }
        }
        return context.contentResolver.openInputStream(uri)
    }
}
