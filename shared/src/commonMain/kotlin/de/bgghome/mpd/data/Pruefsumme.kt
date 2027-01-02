package de.bgghome.mpd.data

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * SHA-256 ueber genau die Bytes, die hochgehen (02.01.2027, UPLOAD.md
 * Stufe 2): Eine Aufnahme gilt erst als gesichert, wenn der Server
 * dieselbe Pruefsumme meldet, die das Geraet ueber das unveraenderte
 * Original gerechnet hat.
 */
internal object Pruefsumme {

    private val HEX = Regex("^[0-9a-f]{64}$")

    fun gueltig(wert: String?): Boolean = wert != null && HEX.matches(wert)

    /** Kopiert und rechnet im selben Lesedurchgang; liefert die Pruefsumme. */
    fun kopiere(quelle: InputStream, ziel: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        ziel.outputStream().use { aus ->
            val puffer = ByteArray(1 shl 16)
            while (true) {
                val n = quelle.read(puffer)
                if (n < 0) break
                md.update(puffer, 0, n)
                aus.write(puffer, 0, n)
            }
        }
        return hex(md.digest())
    }

    fun von(datei: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        datei.inputStream().use { ein ->
            val puffer = ByteArray(1 shl 16)
            while (true) {
                val n = ein.read(puffer)
                if (n < 0) break
                md.update(puffer, 0, n)
            }
        }
        return hex(md.digest())
    }

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
