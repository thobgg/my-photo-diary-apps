package de.bgghome.mpd.data

import java.io.File
import java.security.MessageDigest

/**
 * Die Merkliste der Sicherung: welche Geraete-Aufnahme diese App schon
 * hochgeladen hat (eine Zeile je Aufnahme, "i"/"v" + MediaStore-id).
 *
 * Seit 02.01.2027 eine Datei JE SERVER UND KONTO. Bis 1.26.4 gab es eine
 * einzige `backup-ledger.txt`, die an nichts hing und beim Abmelden
 * liegen blieb: Wer den Server oder das Konto wechselte, sah Aufnahmen
 * als gesichert, die dort nie angekommen waren (UPLOAD.md, A4).
 *
 * Die alte Datei wird beim ersten Zugriff der Anmeldung zugeschrieben,
 * die gerade gilt. Woher ihre Eintraege stammen, weiss niemand mehr;
 * sie wegzuwerfen hiesse aber, alles noch einmal hochzuladen, und der
 * Server legte jede dieser Dateien als Dublette „-2" ab.
 *
 * Eine Zeile darf nach dem Schluessel weitere Felder tragen
 * (`schluessel|…`); gelesen wird nur der Schluessel.
 */
internal object Merkliste {

    /** Name der Datei bis 1.26.4. */
    const val ALT = "backup-ledger.txt"

    /** Dateiname fuer genau diesen Server und dieses Konto. */
    fun dateiname(baseUrl: String, konto: String): String {
        val wer = baseUrl.trim().trimEnd('/') + "\n" + konto.trim()
        val hash = MessageDigest.getInstance("SHA-256").digest(wer.toByteArray(Charsets.UTF_8))
        return "backup-ledger-" + hash.take(8).joinToString("") { "%02x".format(it) } + ".txt"
    }

    /**
     * Die Merkliste der geltenden Anmeldung; null, solange Server oder
     * Konto unbekannt sind (dann gibt es nichts zu vermerken und nichts,
     * was als gesichert gelten duerfte).
     */
    @Synchronized
    fun datei(ordner: File, baseUrl: String?, konto: String?): File? {
        if (baseUrl.isNullOrBlank() || konto.isNullOrBlank()) return null
        val ziel = File(ordner, dateiname(baseUrl, konto))
        val alt = File(ordner, ALT)
        if (alt.isFile && (ziel.exists() || !alt.renameTo(ziel))) {
            ziel.appendText(alt.readText())
            alt.delete()
        }
        return ziel
    }

    /** Die vermerkten Schluessel; leer ohne Datei. */
    fun lesen(datei: File?): Set<String> {
        if (datei == null || !datei.isFile) return emptySet()
        return datei.readLines().mapNotNullTo(HashSet()) {
            it.substringBefore('|').trim().takeIf(String::isNotEmpty)
        }
    }

    fun eintragen(datei: File, schluessel: String) {
        datei.appendText("$schluessel\n")
    }
}
