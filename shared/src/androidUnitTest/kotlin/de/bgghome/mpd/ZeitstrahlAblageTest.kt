package de.bgghome.mpd

import de.bgghome.mpd.api.Resolution
import de.bgghome.mpd.api.TimelineItem
import de.bgghome.mpd.data.ZeitstrahlAblage
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/*
 * Der gemerkte Zeitstrahl (01/2027) ist ein Zwischenspeicher: Er darf
 * fehlen, kaputt sein oder verschwinden, ohne dass die App daran haengt —
 * und er darf nie einem anderen Konto gezeigt werden.
 */
class ZeitstrahlAblageTest {

    @get:Rule val tmp = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }
    private fun ablage() = ZeitstrahlAblage(tmp.root, json)
    private val ordner get() = File(tmp.root, "zeitstrahl")

    private val items = listOf(
        TimelineItem(
            date = "2026-06-21T11:24:30", dateSource = "filename", space = "shared",
            album = "2026 - Sommer ä", file = "2026-06-21_11-24-30.jpg", type = "photo",
            referenced = false, folder = "durchlauf", locked = true,
            resolution = Resolution(4000, 3000), original = "/api/photo/shared/a/b/download",
            editableFormat = false, blurhash = "LEHV6nWB2yk8pyo0adR*.7kCMdnj",
        ),
        TimelineItem(date = "2026-06-20T09:00:00", space = "personal", album = "2026", file = "v.mp4", type = "video"),
    )

    @Test fun wasGeschriebenWurdeKommtGenauSoZurueck() {
        ablage().schreiben("https://nas.example", "anna", "W/\"abc-123\"", items)
        val stand = ablage().lesen("https://nas.example", "anna")!!
        assertEquals("W/\"abc-123\"", stand.etag)
        assertEquals(items, stand.items)
    }

    @Test fun ohneDateiGibtEsNichts() {
        assertNull(ablage().lesen("https://nas.example", "anna"))
    }

    @Test fun einAnderesKontoOderEinAndererServerSiehtNichts() {
        ablage().schreiben("https://nas.example", "anna", "e", items)
        assertNull(ablage().lesen("https://nas.example", "bernd"))
        assertNull(ablage().lesen("https://andere.example", "anna"))
        assertEquals(items, ablage().lesen("https://nas.example", "anna")!!.items)
    }

    @Test fun eineKaputteDateiWirdVerworfenStattDieAppZuStoppen() {
        ablage().schreiben("https://nas.example", "anna", "e", items)
        val datei = ordner.listFiles()!!.single()
        datei.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertNull(ablage().lesen("https://nas.example", "anna"))
        assertFalse("die kaputte Datei bleibt nicht liegen", datei.exists())
    }

    @Test fun eineAbgeschnitteneDateiWirdVerworfen() {
        ablage().schreiben("https://nas.example", "anna", "e", List(500) { items[0] })
        val datei = ordner.listFiles()!!.single()
        datei.writeBytes(datei.readBytes().copyOf((datei.length() / 2).toInt()))
        assertNull(ablage().lesen("https://nas.example", "anna"))
        assertFalse(datei.exists())
    }

    @Test fun nachDemAbmeldenLiegtNichtsMehrDa() {
        ablage().schreiben("https://nas.example", "anna", "e", items)
        ablage().schreiben("https://nas.example", "bernd", "e", items)
        assertEquals(2, ordner.listFiles()!!.size)
        ablage().vergissAlles()
        assertEquals(0, ordner.listFiles()!!.size)
        assertNull(ablage().lesen("https://nas.example", "anna"))
    }

    @Test fun vergessenGehtAuchOhneOrdner() {
        ablage().vergissAlles()
        assertFalse(ordner.exists())
    }

    @Test fun neuerStandErsetztDenAlten() {
        val a = ablage()
        a.schreiben("https://nas.example", "anna", "alt", items)
        a.schreiben("https://nas.example", "anna", "neu", items.take(1))
        val stand = a.lesen("https://nas.example", "anna")!!
        assertEquals("neu", stand.etag)
        assertEquals(1, stand.items.size)
        assertEquals("keine Reste daneben", 1, ordner.listFiles()!!.size)
    }

    @Test fun derDateinameVerraetWederServerNochKonto() {
        ablage().schreiben("https://nas.example", "anna", "e", items)
        val name = ordner.listFiles()!!.single().name
        assertFalse(name.contains("anna") || name.contains("nas"))
        assertTrue(name.endsWith(".json.gz"))
    }

    @Test fun ohneSchreibrechtLaeuftEsOhneAblageWeiter() {
        // Der Ordnername ist schon als Datei vergeben: Anlegen scheitert.
        File(tmp.root, "zeitstrahl").writeText("im Weg")
        ablage().schreiben("https://nas.example", "anna", "e", items)      // wirft nicht
        assertNull(ablage().lesen("https://nas.example", "anna"))
    }
}
