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
 * Eine Zeile ist `schluessel` (gesichert, ohne Beleg) oder
 * `schluessel|sha256|name-auf-dem-server` (der Server hat genau diese
 * Pruefsumme bestaetigt). Nur die zweite Sorte darf „Speicherplatz
 * freigeben" anbieten.
 *
 * Dieselbe Bindung an Server und Konto gilt fuer die Liste der
 * abgelehnten Aufnahmen und das Buch der PC-Ordner ([praefix]).
 */
internal object Merkliste {

    /** Name der Datei bis 1.26.4. */
    const val ALT = "backup-ledger.txt"

    /** Dateiname fuer genau diesen Server und dieses Konto. */
    fun dateiname(baseUrl: String, konto: String, praefix: String = "backup-ledger"): String {
        val wer = baseUrl.trim().trimEnd('/') + "\n" + konto.trim()
        val hash = MessageDigest.getInstance("SHA-256").digest(wer.toByteArray(Charsets.UTF_8))
        return "$praefix-" + hash.take(8).joinToString("") { "%02x".format(it) } + ".txt"
    }

    /**
     * Die Merkliste der geltenden Anmeldung; null, solange Server oder
     * Konto unbekannt sind (dann gibt es nichts zu vermerken und nichts,
     * was als gesichert gelten duerfte).
     */
    @Synchronized
    fun datei(
        ordner: File,
        baseUrl: String?,
        konto: String?,
        praefix: String = "backup-ledger",
    ): File? {
        if (baseUrl.isNullOrBlank() || konto.isNullOrBlank()) return null
        val ziel = File(ordner, dateiname(baseUrl, konto, praefix))
        val alt = File(ordner, "$praefix.txt")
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

    /**
     * Die Zeilen unveraendert: fuer Listen, deren Eintraege selbst einen
     * senkrechten Strich enthalten duerfen (Dateipfade am PC, „schluessel|
     * dateiname" der abgelehnten Aufnahmen).
     */
    fun zeilen(datei: File?): List<String> {
        if (datei == null || !datei.isFile) return emptyList()
        return runCatching { datei.readLines().filter { it.isNotBlank() } }.getOrDefault(emptyList())
    }

    /**
     * Schluessel → Name auf dem Server, nur fuer Eintraege mit bestaetigter
     * Pruefsumme.
     */
    fun bestaetigt(datei: File?): Map<String, String> {
        if (datei == null || !datei.isFile) return emptyMap()
        val aus = HashMap<String, String>()
        for (zeile in datei.readLines()) {
            val teile = zeile.split('|')
            if (teile.size < 3) continue
            val schluessel = teile[0].trim()
            val name = teile[2].trim()
            if (schluessel.isNotEmpty() && name.isNotEmpty() && Pruefsumme.gueltig(teile[1].trim())) {
                aus[schluessel] = name
            }
        }
        return aus
    }

    /**
     * Vermerken. Mit [sha256] und [serverName] nur, wenn der Server die
     * Pruefsumme bestaetigt hat; sonst die nackte Zeile.
     */
    fun eintragen(datei: File, schluessel: String, sha256: String? = null, serverName: String? = null) {
        datei.parentFile?.mkdirs()
        val zeile = if (Pruefsumme.gueltig(sha256) && !serverName.isNullOrBlank() && '|' !in serverName) {
            "$schluessel|$sha256|$serverName"
        } else schluessel
        datei.appendText("$zeile\n")
    }
}
