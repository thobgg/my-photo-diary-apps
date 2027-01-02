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
     * Fuer Anzeige und Lesen am Geraet (Info-Blatt): das Original, und
     * wenn das System es nicht hergibt, die Fassung, die es hergibt. Hier
     * verlaesst nichts das Geraet.
     *
     * NICHT fuer den Upload: dafuer [oeffneOriginal].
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

    /** Warum das System die unveraenderte Datei nicht hergibt. */
    enum class Grund {
        /** ACCESS_MEDIA_LOCATION ist nicht erteilt. */
        RECHT_FEHLT,

        /** Recht ist da, das System lehnt trotzdem ab. */
        VERWEIGERT,
    }

    class KeinOriginal(val grund: Grund) : java.io.IOException("kein Original: $grund")

    /**
     * Fuer alles, was die Datei weitergibt (Sicherung, Teilen an den
     * Server): das unveraenderte Original oder gar nichts.
     *
     * Bis 1.26.4 fiel diese Stelle still auf die Fassung mit genulltem
     * Aufnahmeort zurueck, wenn das Recht fehlte oder das System
     * ablehnte: der alte Fehler als Rueckfallweg. Entschieden am
     * 02.01.2027: lieber nicht gesichert und sichtbar als veraendert
     * gesichert („exif duerfen nie unbeabsichtigt veraendert werden").
     *
     * Eintraege der Mediathek ab Android 10: wirft [KeinOriginal]. Alles
     * andere (aeltere Systeme, Dateien fremder Apps) kommt, wie es kommt;
     * dort gibt es nichts zu verlangen. Eine inzwischen geloeschte Datei
     * bleibt FileNotFoundException.
     */
    @Throws(java.io.IOException::class)
    fun oeffneOriginal(context: Context, uri: Uri): InputStream? {
        if (!mussVerlangtWerden(uri)) return context.contentResolver.openInputStream(uri)
        if (!erlaubt(context)) throw KeinOriginal(Grund.RECHT_FEHLT)
        return try {
            context.contentResolver.openInputStream(MediaStore.setRequireOriginal(uri))
        } catch (_: UnsupportedOperationException) {
            // So meldet das System laut Doku zu setRequireOriginal, dass
            // es das Original nicht liefern kann.
            throw KeinOriginal(Grund.VERWEIGERT)
        } catch (_: SecurityException) {
            throw KeinOriginal(Grund.VERWEIGERT)
        }
    }

    /** Eintrag der Mediathek auf einem System, das Ortsangaben nullt? */
    fun mussVerlangtWerden(uri: Uri): Boolean =
        Build.VERSION.SDK_INT >= 29 && uri.authority == MediaStore.AUTHORITY

    /** Haelt eine Sicherung aus der Mediathek gerade an, weil das Recht fehlt? */
    fun sicherungAngehalten(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 29 && !erlaubt(context)
}
