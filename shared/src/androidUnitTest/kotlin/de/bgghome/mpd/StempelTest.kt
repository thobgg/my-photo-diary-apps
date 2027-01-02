package de.bgghome.mpd

import de.bgghome.mpd.data.Stempel
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/*
 * Die Rundreise, an der der gemischte Zeitstrahl haengt: UploadWorker
 * benennt eine Aufnahme nach ihrem Zeitpunkt (Stempel.datei), LocalMedia
 * traegt denselben Zeitpunkt als ISO-Datum in den Strom (Stempel.iso), und
 * der Vergleich rechnet das ISO-Datum wieder in den Dateinamen um
 * (Stempel.vonIso). Bis 08.09.2026 waren das drei getrennte Formatierungen
 * in drei Dateien — hier steht der Test, der ein Auseinanderdriften sofort
 * rot macht.
 */
class StempelTest {

    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int): Long =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(ZoneId.systemDefault())
            .toInstant().toEpochMilli()

    @Test fun dateinameUndIsoDatumBeschreibenDenselbenMoment() {
        val t = ms(2026, 6, 21, 11, 24, 30)
        assertEquals("2026-06-21T11:24:30", Stempel.iso(t))
        assertEquals("2026-06-21_11-24-30", Stempel.datei(t))
        // Der Vergleich im Strom: ISO → Dateiname muss den Upload-Namen treffen.
        assertEquals(Stempel.datei(t), Stempel.vonIso(Stempel.iso(t)))
    }

    @Test fun fuehrendeNullenBleibenInBeidenSchreibweisen() {
        val t = ms(2026, 1, 5, 0, 7, 9)
        assertEquals("2026-01-05T00:07:09", Stempel.iso(t))
        assertEquals("2026-01-05_00-07-09", Stempel.datei(t))
    }

    @Test fun durchlaufOrdnerIstDieNackteJahreszahl() {
        assertEquals("2026", Stempel.jahr(Stempel.datei(ms(2026, 12, 31, 23, 59, 59))))
    }

    @Test fun zuKurzesDatumBleibtUnveraendert() {
        // Lieber kein Treffer als ein zufaelliger.
        assertEquals("2026-06-21", Stempel.vonIso("2026-06-21"))
    }

    // -- Name aus dem EXIF der Datei (02.01.2027) ---------------------------

    @Test fun exifZeitWirdOhneUmrechnungZumDateinamen() {
        // Ortszeit der Aufnahme, egal in welcher Zone das Geraet gerade ist.
        assertEquals("2026-06-21_11-24-30", Stempel.ausExif("2026:06:21 11:24:30"))
        assertEquals("2026-01-05_00-07-09", Stempel.ausExif("2026:01:05 00:07:09"))
        // Manche Kameras haengen ein Nullbyte oder Leerzeichen an.
        assertEquals("2026-06-21_11-24-30", Stempel.ausExif(" 2026:06:21 11:24:30\u0000"))
    }

    @Test fun unbrauchbareExifZeitGiltAlsFehlend() {
        assertEquals(null, Stempel.ausExif(null))
        assertEquals(null, Stempel.ausExif(""))
        assertEquals(null, Stempel.ausExif("                   "))
        assertEquals(null, Stempel.ausExif("0000:00:00 00:00:00")) // Uhr nie gestellt
        assertEquals(null, Stempel.ausExif("2026:13:45 11:24:30")) // kein Datum
        assertEquals(null, Stempel.ausExif("2026:02:30 11:24:30")) // 30. Februar
        assertEquals(null, Stempel.ausExif("2026:06:21 25:00:00"))
        assertEquals(null, Stempel.ausExif("2026-06-21 11:24:30")) // nicht das EXIF-Format
        assertEquals(null, Stempel.ausExif("1969:12:31 23:59:59"))
    }

    @Test fun uploadNameKommtAusDemExifUndNurErsatzweiseAusDerMediathek() {
        // Mediathek sagt 11:24 in der Zone des Geraets; das EXIF sagt 18:24
        // (aufgenommen sieben Zonen weiter oestlich). Es gilt das EXIF.
        val mediathek = ms(2026, 6, 21, 11, 24, 30)
        assertEquals("2026-06-21_18-24-30", Stempel.upload("2026:06:21 18:24:30", mediathek))
        // Ueber Mitternacht: anderer Tag als die Mediathek behauptet.
        assertEquals("2026-06-22_01-24-30", Stempel.upload("2026:06:22 01:24:30", mediathek))
        // Ohne brauchbares EXIF bleibt es beim bisherigen Weg.
        assertEquals(Stempel.datei(mediathek), Stempel.upload(null, mediathek))
        assertEquals(Stempel.datei(mediathek), Stempel.upload("0000:00:00 00:00:00", mediathek))
    }
}
