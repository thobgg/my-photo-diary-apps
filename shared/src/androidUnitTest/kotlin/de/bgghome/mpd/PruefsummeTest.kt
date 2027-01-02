package de.bgghome.mpd

import de.bgghome.mpd.data.Pruefsumme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PruefsummeTest {

    @get:Rule val tmp = TemporaryFolder()

    // Pruefwerte aus FIPS 180-2 (SHA-256 von "abc" und von nichts).
    private val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    private val leer = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"

    @Test fun rechnetSha256() {
        val f = tmp.newFile().apply { writeText("abc") }
        assertEquals(abc, Pruefsumme.von(f))
        assertEquals(leer, Pruefsumme.von(tmp.newFile()))
    }

    @Test fun kopierenRechnetUeberGenauDieKopiertenBytes() {
        // Groesser als der Puffer, damit mehrere Runden laufen.
        val bytes = ByteArray(200_000) { (it * 31 % 251).toByte() }
        val ziel = tmp.newFile()
        val summe = Pruefsumme.kopiere(bytes.inputStream(), ziel)
        assertArrayEquals(bytes, ziel.readBytes())
        assertEquals(Pruefsumme.von(ziel), summe)
        assertEquals(abc, Pruefsumme.kopiere("abc".byteInputStream(), tmp.newFile()))
    }

    @Test fun nurVollstaendigeKleingeschriebeneHexWerteGelten() {
        assertTrue(Pruefsumme.gueltig(abc))
        assertFalse(Pruefsumme.gueltig(null))
        assertFalse(Pruefsumme.gueltig(""))
        assertFalse(Pruefsumme.gueltig(abc.dropLast(1)))
        assertFalse(Pruefsumme.gueltig(abc.uppercase()))
        assertFalse(Pruefsumme.gueltig("z" + abc.drop(1)))
    }
}
