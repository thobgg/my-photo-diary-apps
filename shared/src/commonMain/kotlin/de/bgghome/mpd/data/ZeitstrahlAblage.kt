package de.bgghome.mpd.data

import de.bgghome.mpd.api.TimelineItem
import de.bgghome.mpd.util.sha256Hex
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Der zuletzt geladene Zeitstrahl, als Datei im Cache-Ordner (01/2027).
 *
 * Wozu: Die App holte den Zeitstrahl bei jedem Start ganz neu — bei
 * 20.000 Aufnahmen 42 Abrufe. Mit dem gemerkten Stand ist er sofort da,
 * und EIN Abruf klaert, ob er noch stimmt (der Server antwortet auf den
 * gemerkten ETag mit 304, solange sich nirgends etwas geaendert hat).
 *
 * Was das NICHT ist: kein zweiter Bestand und kein Abgleich. Die Datei
 * ist ein Zwischenspeicher wie die Vorschaubilder. Sie darf jederzeit
 * fehlen oder geloescht werden (Android raeumt den Cache-Ordner selbst,
 * wenn der Platz knapp wird); dann wird einmal geladen wie frueher. Was
 * gilt, sagt allein der Server.
 *
 * Eine Datei je Server und Konto; beim Abmelden verschwinden alle.
 */
class ZeitstrahlAblage(cacheOrdner: File, private val json: Json) {

    private val ordner = File(cacheOrdner, "zeitstrahl")

    /** Zaehlt die Aufrufe von [vergissAlles]. Ein Schreibvorgang, der davor
     *  begonnen hat, nimmt seine Datei danach selbst wieder weg. */
    private val vergessen = java.util.concurrent.atomic.AtomicInteger()

    /**
     * @param etag ETag der ERSTEN Seite (limit wie beim Laden, ohne Cursor)
     *   — genau der geht als If-None-Match zurueck an den Server.
     */
    @Serializable
    data class Stand(
        val format: Int = FORMAT,
        val etag: String,
        val items: List<TimelineItem>,
    )

    private fun datei(baseUrl: String, konto: String) =
        File(ordner, sha256Hex("$baseUrl\n$konto".toByteArray(Charsets.UTF_8)).take(32) + ".json.gz")

    /** Der gemerkte Stand, oder null. Eine unlesbare oder fremde Datei
     *  wird geloescht — sie ist ersetzbar, ein Absturz beim Start nicht. */
    @OptIn(ExperimentalSerializationApi::class)
    fun lesen(baseUrl: String, konto: String): Stand? {
        val f = datei(baseUrl, konto)
        if (!f.isFile) return null
        val stand = try {
            GZIPInputStream(f.inputStream().buffered()).use {
                json.decodeFromStream(Stand.serializer(), it)
            }
        } catch (_: Exception) {
            null
        }
        if (stand == null || stand.format != FORMAT || stand.etag.isBlank()) {
            f.delete()
            return null
        }
        return stand
    }

    /** Schreibt erst daneben und benennt dann um: Ein Abbruch mittendrin
     *  laesst den alten Stand stehen statt eines halben. */
    @OptIn(ExperimentalSerializationApi::class)
    fun schreiben(baseUrl: String, konto: String, etag: String, items: List<TimelineItem>) {
        val f = datei(baseUrl, konto)
        val tmp = File(ordner, f.name + ".part")
        val vorher = vergessen.get()
        try {
            ordner.mkdirs()
            GZIPOutputStream(tmp.outputStream().buffered()).use {
                json.encodeToStream(Stand.serializer(), Stand(etag = etag, items = items), it)
            }
            if (!tmp.renameTo(f)) {
                f.delete()
                if (!tmp.renameTo(f)) tmp.delete()
            }
            // Inzwischen abgemeldet: Das Schreiben laeuft neben dem
            // UI-Thread und laesst sich nicht mittendrin anhalten.
            if (vergessen.get() != vorher) f.delete()
        } catch (_: Exception) {
            // Voller Speicher, kein Schreibrecht: dann eben ohne Ablage.
            tmp.delete()
        }
    }

    /** Beim Abmelden: nichts vom Konto bleibt auf dem Geraet liegen. */
    fun vergissAlles() {
        vergessen.incrementAndGet()
        ordner.listFiles()?.forEach { it.delete() }
    }

    companion object {
        /** Hochzaehlen, wenn sich der Aufbau der Datei aendert; alte
         *  Dateien werden dann verworfen statt falsch gelesen. */
        const val FORMAT = 1
    }
}
