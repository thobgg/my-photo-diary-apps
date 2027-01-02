package de.bgghome.mpd.data

import de.bgghome.mpd.shared.res.*
import de.bgghome.mpd.state.Texte

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.provider.MediaStore
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.sync.withLock
import de.bgghome.mpd.api.MpdApi
import de.bgghome.mpd.shared.R
import java.io.File
import java.util.concurrent.TimeUnit
import de.bgghome.mpd.sichereJetzt

/*
 * Geraeteordner-Backup (ersetzt Synology Photos, 02.09.2026): sichert
 * neue MediaStore-Eintraege der gewaehlten Geraeteordner (Default:
 * Camera) ab dem Aktivierungszeitpunkt in den Durchlauf-Ordner (nackte
 * Jahreszahl des Aufnahmezeitpunkts). Laeuft als WorkManager-Job auch
 * nach App-Tod/Neustart, wahlweise nur WLAN (Default) oder jedes Netz.
 * Lokale Buchfuehrung (Merkliste, je Server und Konto, eine MediaStore-id
 * je Zeile) verhindert Doppel-Uploads — der Server prueft nur den Zielordner, und
 * nach dem Einsortieren waere die Datei dort weg. Der Upload selbst
 * laeuft ueber den gemeinsamen Baustein [Hochlader] (Pruefsumme,
 * Dubletten am Inhalt, Ausweichname vom Server). Ein einziger
 * eindeutiger Job (KEEP).
 * Eine eigene MPD-Kamera gibt es seit 02.09. abends NICHT mehr
 * (unbrauchbar gegen die Samsung-UI) — fotografiert wird normal,
 * das Backup holt es ab.
 */
class UploadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val settings = SettingsStore(applicationContext)
        val baseUrl = settings.baseUrl ?: return Result.success()
        val api = MpdApi(settings)
        // Ein Baustein fuer den ganzen Lauf: er merkt sich, ob der Server
        // die Pruefsumme kennt.
        val hochlader = Hochlader(ServerZiel(api, baseUrl))
        var allDone = true

        // Zuerst der Eingang: hereingereichte Dateien („Teilen mit MPD").
        // Bei jedem Lauf und auch bei ausgeschaltetem Kamera-Backup: wer
        // teilt, hat es verlangt.
        backupLock.withLock {
            if (uploadEingang(hochlader, settings) { allDone = false } > 0) {
                settings.backupLastRun = System.currentTimeMillis()
            }
        }

        // Ausdruecklich angeforderte Aufnahmen („jetzt sichern"). Sie
        // laufen auch dann, wenn das Kamera-Backup ausgeschaltet ist: der
        // Nutzer hat es gerade verlangt, das ist Auftrag genug.
        val nurDiese = inputData.getStringArray(KEY_IDS)?.toSet()
        if (nurDiese != null) {
            backupLock.withLock {
                backupCameraRoll(hochlader, baseUrl, settings, nurDiese) { allDone = false }
                // Stempeln, damit der Zeitstrahl beim naechsten Hinsehen
                // nachlaedt und die Wolke verschwindet.
                settings.backupLastRun = System.currentTimeMillis()
            }
            return if (allDone) Result.success() else Result.retry()
        }

        if (settings.backupEnabled) {
            // Nacheinander, nie nebeneinander. Der Stundenlauf, der
            // Anstoss beim App-Start und der Beobachter sind DREI
            // Auftraege mit verschiedenen Namen — WorkManager laesst sie
            // gleichzeitig laufen. Am 07.09.2026 im Server-Log gesehen:
            // dieselbe Aufnahme zweimal hochgeladen, 122 ms auseinander,
            // 13 MB doppelt. Beide hatten die Merkliste gelesen, bevor
            // der jeweils andere sie ergaenzen konnte.
            //
            // Diesmal ging es gut, weil der zweite Upload denselben
            // Dateinamen trug und die erste Datei ueberschrieb. Bei
            // minimal anderem Takt haette er eine Namenskollision
            // bekommen und waere als „-2" gelandet: dasselbe Foto
            // zweimal im Album, und niemand haette es bemerkt.
            //
            // Der Riegel ist statisch, also prozessweit — WorkManager
            // fuehrt alle Worker im selben Prozess aus. Der zweite Lauf
            // wartet und liest die Merkliste danach NEU; dann ist die
            // Aufnahme darin und wird uebersprungen.
            backupLock.withLock {
                backupCameraRoll(hochlader, baseUrl, settings, null) { allDone = false }
                settings.backupLastRun = System.currentTimeMillis()
            }
        }

        // Sicherheitsnetz: Der Beobachter stellt sich selbst wieder scharf
        // (MedienBeobachter). Ist er trotzdem einmal weg, reiht ihn der
        // naechste Lauf wieder ein; wartet er, tut KEEP nichts.
        if (settings.backupEnabled) watchMedia(applicationContext)

        return if (allDone) Result.success() else Result.retry()
    }

    /** Der Lauf ist schon als Vordergrundarbeit angemeldet. */
    private var imVordergrund = false

    /**
     * Vor einer grossen Datei: den Lauf als Vordergrundarbeit anmelden
     * (UPLOAD.md C1). Ohne das beendet Android einen Hintergrundlauf nach
     * etwa zehn Minuten; ein langes Video ueber ein langsames Netz kam so
     * nie an. Mit der Meldung darf der Lauf weiterarbeiten (Diensttyp
     * dataSync, ab Android 15 hoechstens sechs Stunden am Tag).
     *
     * Ab Android 12 darf eine App, die nicht sichtbar ist, meist keine
     * Vordergrundarbeit beginnen. Dann geht es ohne weiter: Der Server
     * behaelt, was ankommt, und der naechste Lauf setzt fort ([Hochlader]).
     * Beides zusammen ist die Loesung, keines allein.
     */
    private suspend fun meldeGrosseDatei(groesse: Long) {
        if (imVordergrund || groesse < VORDERGRUND_AB) return
        try {
            val manager = applicationContext.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_BACKUP,
                    Texte.t(Res.string.notify_ch_backup),
                    NotificationManager.IMPORTANCE_LOW,   // ohne Ton
                ).apply { description = Texte.t(Res.string.notify_ch_backup_desc) },
            )
            val meldung = androidx.core.app.NotificationCompat.Builder(applicationContext, CHANNEL_BACKUP)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(Texte.t(Res.string.backup_running_title))
                .setContentText(Texte.t(Res.string.backup_running_text))
                .setOngoing(true)
                .setProgress(0, 0, true)
                .build()
            setForeground(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ForegroundInfo(NOTIFY_ID_BACKUP, meldung, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else ForegroundInfo(NOTIFY_ID_BACKUP, meldung),
            )
            imVordergrund = true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException (App nicht sichtbar)
            // oder das Tagesbudget ist verbraucht: ohne Meldung weiter.
        }
    }

    /**
     * Den Eingang hochladen (siehe [Eingang]); liefert die Zahl der
     * angekommenen Dateien.
     *
     * Derselbe Weg wie das Kamera-Backup: Name aus der Datei, bei belegtem
     * Namen der Ausweichname, Netzfehler heisst spaeter noch einmal. Eine
     * Datei verlaesst den Eingang erst, wenn der Server sie hat oder nie
     * nehmen wird; alles andere bleibt liegen und wird beim naechsten
     * Lauf wieder versucht.
     */
    private suspend fun uploadEingang(
        hochlader: Hochlader,
        settings: SettingsStore,
        onRetry: () -> Unit,
    ): Int {
        val ordner = File(applicationContext.filesDir, Eingang.ORDNER)
        Eingang.raeumeTeile(ordner, System.currentTimeMillis())
        val wartend = Eingang.lesen(ordner)
        if (wartend.isEmpty()) return 0
        val space = if (settings.backupPrivat) "personal" else "shared"
        val suffix = settings.lastUser?.firstOrNull()?.lowercaseChar() ?: 'x'
        var angekommen = 0
        var abgelehnt = 0
        for (e in wartend) {
            val (name, album) = Uploadname.fuer(e.datei, e.istVideo, e.ext, e.mediathekMs, suffix)
            // Nicht lesbar (eben geloescht, Speicher voll): bleibt fuer den
            // naechsten Lauf liegen, die anderen gehen trotzdem hoch.
            val sha256 = try {
                Pruefsumme.von(e.datei)
            } catch (ex: java.io.IOException) {
                continue
            }
            meldeGrosseDatei(e.datei.length())
            when (val r = hochlader.sichere(space, album, name, e.datei, sha256)) {
                is Hochlader.Ergebnis.Gesichert -> { e.datei.delete(); angekommen++ }
                Hochlader.Ergebnis.NetzWeg -> { onRetry(); return angekommen }
                is Hochlader.Ergebnis.Fehler -> lastError = r.grund
                is Hochlader.Ergebnis.Abgelehnt -> { e.datei.delete(); abgelehnt++ }
            }
        }
        if (abgelehnt > 0) {
            lastError = Texte.plural(Res.plurals.backup_rejected_n, abgelehnt) +
                Texte.t(Res.string.incoming_rejected_hint)
        }
        return angekommen
    }

    /**
     * Aufnahmen aus dem MediaStore in den Durchlauf sichern.
     *
     * @param nurDiese null = der normale Lauf: nur ueberwachte Ordner und
     *   nur, was nach dem Einschalten dazugekommen ist. Sonst genau diese
     *   Schluessel („i123"/„v456") — OHNE beide Filter.
     *
     * Der Unterschied ist der Grund fuer „jetzt sichern" (07.09.2026):
     * Eine Aufnahme in einem nicht ueberwachten Ordner oder eine von
     * VOR dem Einschalten wird vom normalen Lauf nie geholt. Nie
     * heisst nie — der Zeitstrahl zeigte sie trotzdem dauerhaft mit der
     * durchgestrichenen Wolke, ohne dass es einen Weg gab. Auf
     * ausdrueckliche Anforderung gelten die Filter deshalb nicht.
     */
    private suspend fun backupCameraRoll(
        hochlader: Hochlader,
        baseUrl: String,
        settings: SettingsStore,
        nurDiese: Set<String>?,
        onRetry: () -> Unit,
    ) {
        // Je Server und Konto (Merkliste). Ohne bekannte Anmeldung gibt es
        // kein Ziel, dem ein Eintrag zugeschrieben werden koennte.
        val ledgerFile = Merkliste.datei(
            applicationContext.filesDir, baseUrl, settings.lastUser,
        ) ?: return
        val ledger = Merkliste.lesen(ledgerFile).toMutableSet()
        // Zwei getrennte Listen, mit Absicht: das Ledger heisst „liegt auf
        // der NAS" und traegt die Wolke im Zeitstrahl. Eine abgelehnte
        // Aufnahme dort einzutragen waere eine Luege — sie saehe gesichert
        // aus und duerfte geloescht werden. Sie gehoert in eine eigene
        // Liste: nicht nochmal versuchen, aber auch nicht gesichert.
        // Wie die Merkliste je Server und Konto: was der eine Server
        // ablehnt, nimmt ein anderer vielleicht an.
        val rejectedFile = Merkliste.datei(
            applicationContext.filesDir, baseUrl, settings.lastUser, REJECTED,
        ) ?: return
        val rejected = Merkliste.zeilen(rejectedFile).mapNotNullTo(mutableSetOf()) {
            it.substringBefore('|').takeIf(String::isNotBlank)
        }
        var neuAbgelehnt = 0
        // Ohne das Recht auf den Aufnahmeort gibt Android jede Aufnahme
        // nur mit genulltem Ort heraus. Dann wird nichts gesichert: die
        // Aufnahmen bleiben „nicht gesichert", der Grund steht im
        // Kamera-Backup-Dialog (Entscheidung 02.01.2027).
        if (Originalzugriff.sicherungAngehalten(applicationContext)) {
            lastError = Texte.t(Res.string.backup_paused_no_original) +
                Texte.t(Res.string.backup_paused_where)
            return
        }
        var ohneOriginal = 0
        val sinceSec = settings.backupSince / 1000
        val space = if (settings.backupPrivat) "personal" else "shared"
        val suffix = settings.lastUser?.firstOrNull()?.lowercaseChar() ?: 'x'

        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI to false,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI to true,
        )
        for ((collection, isVideo) in collections) {
            // Bei ausdruecklicher Anforderung: die Ids DIESER Sammlung.
            // Ist keine dabei, gibt es fuer sie nichts zu tun.
            val ids = nurDiese
                ?.filter { it.startsWith(if (isVideo) "v" else "i") }
                ?.mapNotNull { it.drop(1).toLongOrNull() }
            if (ids != null && ids.isEmpty()) continue

            val cursor = applicationContext.contentResolver.query(
                collection,
                arrayOf(
                    MediaStore.MediaColumns._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.DATE_ADDED,
                    MediaStore.MediaColumns.DATE_TAKEN,
                    MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
                ),
                if (ids == null) {
                    MediaStore.MediaColumns.BUCKET_DISPLAY_NAME +
                        " IN (${settings.backupBuckets.joinToString(",") { "?" }}) AND " +
                        "${MediaStore.MediaColumns.DATE_ADDED} > ?"
                } else {
                    // Die Zahlen stammen aus dem MediaStore und sind durch
                    // toLongOrNull() gegangen — direkt einsetzbar.
                    MediaStore.MediaColumns._ID + " IN (${ids.joinToString(",")})"
                },
                if (ids == null) {
                    (settings.backupBuckets.toList() + sinceSec.toString()).toTypedArray()
                } else null,
                MediaStore.MediaColumns.DATE_ADDED + " ASC",
            ) ?: continue
            cursor.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val addedCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val takenCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_TAKEN)
                while (c.moveToNext()) {
                    val id = c.getLong(idCol)
                    val key = (if (isVideo) "v" else "i") + id
                    // Bei „jetzt sichern" zaehlt die Absage-Liste nicht:
                    // wer ausdruecklich darauf tippt, will es nochmal
                    // versuchen. Das Ledger gilt weiter — was oben ist,
                    // ist oben.
                    if (key in ledger) continue
                    if (nurDiese == null && key in rejected) continue

                    val takenMs = c.getLong(takenCol)
                        .takeIf { it > 0 } ?: c.getLong(addedCol) * 1000
                    val displayName = c.getString(nameCol) ?: "media"
                    val ext = displayName.substringAfterLast('.', "jpg").lowercase()

                    // In eine Temp-Datei ziehen (Upload braucht Laenge/Retry)
                    val tmp = File(applicationContext.cacheDir, "backup-tmp.$ext")
                    try {
                        val uri = android.content.ContentUris
                            .withAppendedId(collection, id)
                        // Kopieren und Pruefsumme in einem Lesedurchgang:
                        // gerechnet ueber genau die Bytes, die hochgehen.
                        val sha256 = try {
                            Originalzugriff.oeffneOriginal(applicationContext, uri)?.use { input ->
                                Pruefsumme.kopiere(input, tmp)
                            } ?: continue
                        } catch (e: Originalzugriff.KeinOriginal) {
                            // Nicht hochladen, nicht vermerken: die Aufnahme
                            // bleibt ungesichert und wird beim naechsten
                            // Lauf wieder versucht.
                            ohneOriginal++
                            continue
                        } catch (e: java.io.FileNotFoundException) {
                            continue // seit der Abfrage vom Geraet verschwunden
                        }
                        // Name erst jetzt, aus der Datei, die hochgeht.
                        val (remoteName, album) =
                            Uploadname.fuer(tmp, isVideo, ext, takenMs, suffix)
                        meldeGrosseDatei(tmp.length())
                        when (val r = hochlader.sichere(space, album, remoteName, tmp, sha256)) {
                            is Hochlader.Ergebnis.Gesichert -> {
                                // Mit Pruefsumme und Servername nur, wenn
                                // der Server sie bestaetigt hat; sonst die
                                // nackte Zeile (gesichert, nicht freigebbar).
                                ledger.add(key)
                                Merkliste.eintragen(ledgerFile, key, r.sha256, r.name)
                                settings.backupUploaded = settings.backupUploaded + 1
                            }
                            Hochlader.Ergebnis.NetzWeg -> { onRetry(); return }
                            is Hochlader.Ergebnis.Fehler -> lastError = r.grund
                            // Der Server nimmt genau diese Datei nie an
                            // (Format, Name, Groesse). Ohne die eigene
                            // Liste wurde sie bei JEDEM Lauf erneut ganz
                            // hochgeladen, fuer immer (07.09.2026).
                            is Hochlader.Ergebnis.Abgelehnt -> {
                                lastError = r.grund
                                rejected.add(key)
                                rejectedFile.appendText("$key|$displayName\n")
                                neuAbgelehnt++
                            }
                        }
                    } finally {
                        tmp.delete()
                    }
                }
            }
        }

        if (ohneOriginal > 0) {
            lastError = Texte.plural(Res.plurals.backup_no_original_n, ohneOriginal)
        }
        if (neuAbgelehnt > 0) {
            // Eine Zahl statt der rohen Servermeldung, und nur wenn in
            // DIESEM Lauf etwas dazukam. Vorher stand hier bei jedem Lauf
            // dieselbe Meldung zu derselben Datei — und ueberschrieb dabei
            // Fehler, die wirklich etwas bedeutet haetten.
            lastError = Texte.plural(Res.plurals.backup_rejected_n, neuAbgelehnt) +
                Texte.t(Res.string.backup_rejected_hint)
        }
    }

    companion object {
        /** Letzter Upload-Fehlertext — die UI liest ihn beim Refresh. */
        @Volatile var lastError: String? = null

        /** Ab dieser Groesse meldet sich der Lauf als Vordergrundarbeit an
         *  (Videos; ein Foto ist in Sekunden oben und braucht keine Meldung). */
        internal const val VORDERGRUND_AB = 64L * 1024 * 1024
        private const val CHANNEL_BACKUP = "backup"
        private const val NOTIFY_ID_BACKUP = 4711

        /** Dauerhaft abgelehnte Aufnahmen, „<schluessel>|<dateiname>" je
         *  Zeile, je Server und Konto (Merkliste mit diesem Vornamen). */
        internal const val REJECTED = "backup-rejected"

        private fun rejectedFile(context: Context): File? {
            val settings = SettingsStore(context)
            return Merkliste.datei(context.filesDir, settings.baseUrl, settings.lastUser, REJECTED)
        }

        /**
         * Dateinamen der Aufnahmen, die der Server nicht annimmt — fuer
         * die Einstellungen. Ohne diese Liste waere die Ablehnung genau
         * das, was sie vorher war: unsichtbar.
         */
        fun rejectedNames(context: Context): List<String> =
            Merkliste.zeilen(rejectedFile(context)).mapNotNull {
                it.substringAfter('|', "").takeIf(String::isNotBlank)
            }

        /**
         * Liste leeren, damit es beim naechsten Lauf noch einmal versucht
         * wird. Der Weg muss es geben: nimmt der Server spaeter ein Format
         * an, das er heute ablehnt, waere die Aufnahme sonst fuer immer
         * uebersprungen — genau die stille Luecke, gegen die das hier
         * gebaut ist.
         */
        fun clearRejected(context: Context) {
            rejectedFile(context)?.delete()
            lastError = null
        }

        private const val UNIQUE = "mpd-upload"
        private const val PERIODIC = "mpd-upload-periodic"
        private const val WATCH = "mpd-media-watch"
        private const val WATCH_ALT = "mpd-upload-watch"

        /** Schluessel der ausdruecklich angeforderten Aufnahmen. */
        internal const val KEY_IDS = "ids"

        /**
         * „Jetzt sichern" fuer bestimmte Geraete-Aufnahmen.
         *
         * Laeuft ohne die beiden Filter des Kamera-Backups (ueberwachter
         * Ordner, Einschaltzeitpunkt) und auch bei ausgeschaltetem Backup
         * — wer darauf tippt, hat es verlangt.
         *
         * Als WorkManager-Auftrag und nicht als Coroutine im ViewModel:
         * Der Upload eines Videos dauert, und er soll weiterlaufen, wenn
         * der Nutzer die App zuklappt.
         */
        fun sichereJetzt(context: Context, keys: List<String>) {
            if (keys.isEmpty()) return
            WorkManager.getInstance(context).enqueue(
                OneTimeWorkRequestBuilder<UploadWorker>()
                    .setInputData(
                        androidx.work.Data.Builder()
                            .putStringArray(KEY_IDS, keys.toTypedArray())
                            .build(),
                    )
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(net(context))
                            .build(),
                    )
                    .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS,
                    )
                    .build(),
            )
        }

        private const val EINGANG = "mpd-upload-eingang"

        /**
         * Den Eingang hochladen, sobald das Netz es erlaubt (dieselbe
         * Einstellung „nur WLAN" wie das Kamera-Backup).
         *
         * Eigener Name und APPEND_OR_REPLACE statt [kick]: laeuft gerade
         * ein Lauf, der den Eingang schon gelesen hat, soll danach noch
         * einer kommen. KEEP wuerde diesen Auftrag verwerfen, und das eben
         * Geteilte laege bis zum naechsten Stundenlauf.
         */
        fun sichereEingang(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                EINGANG,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                OneTimeWorkRequestBuilder<UploadWorker>()
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(net(context))
                            .build(),
                    )
                    .setBackoffCriteria(
                        BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS,
                    )
                    .build(),
            )
        }

        /** Serialisiert alle Backup-Laeufe im Prozess — siehe doWork(). */
        private val backupLock = kotlinx.coroutines.sync.Mutex()

        private fun net(context: Context): NetworkType =
            if (SettingsStore(context).backupWifiOnly) NetworkType.UNMETERED
            else NetworkType.CONNECTED

        private fun lauf(context: Context) =
            OneTimeWorkRequestBuilder<UploadWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(net(context))
                        .build(),
                )
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS,
                )
                .build()

        /**
         * Sofort-Lauf (App-Start, Aktivierung, Einstellungs-Wechsel).
         *
         * @param ersetzen true, wenn sich die Netz-Einstellung geaendert
         *   hat: ein wartender oder laufender Lauf traegt sonst weiter die
         *   ALTE Bedingung (WLAN/jedes Netz).
         */
        fun kick(context: Context, ersetzen: Boolean = false) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE,
                if (ersetzen) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                lauf(context),
            )
        }

        /**
         * Wartet schon ein Lauf, der noch nicht begonnen hat? Der liest die
         * Mediathek erst, wenn er startet, und sieht die neue Aufnahme.
         * Ein LAUFENDER hat sie vielleicht schon gelesen.
         */
        internal fun wartetSchonEiner(zustaende: List<WorkInfo.State>): Boolean =
            zustaende.any { it == WorkInfo.State.ENQUEUED || it == WorkInfo.State.BLOCKED }

        /**
         * Lauf nach einer neuen Aufnahme, angestossen vom [MedienBeobachter].
         *
         * Blockiert kurz (Abfrage der Auftragsliste); nur aus einem
         * Hintergrund-Thread rufen.
         *
         * Wartet schon ein Lauf, kommt keiner dazu. Laeuft gerade einer,
         * wird der neue ANGEHAENGT: er startet danach und sichert, was der
         * laufende nicht mehr gesehen hat. KEEP wuerde die Aufnahme hier
         * bis zum Stundenlauf liegen lassen.
         */
        fun nachNeuerAufnahme(context: Context) {
            val wm = WorkManager.getInstance(context)
            val zustaende = runCatching {
                wm.getWorkInfosForUniqueWork(UNIQUE).get().map { it.state }
            }.getOrDefault(emptyList())
            if (wartetSchonEiner(zustaende)) return
            wm.enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.APPEND_OR_REPLACE, lauf(context))
        }

        /**
         * Beobachter scharfstellen: Der [MedienBeobachter] laeuft, sobald im
         * MediaStore ein Bild oder Video dazukommt, also Sekunden nach dem
         * Ausloesen der Kamera, und stoesst dann einen Sicherungslauf an.
         *
         * Zwei Auftraege statt einem, wie bei Nextcloud (ContentObserverWork
         * → AutoUploadWorker) und Immich (ContentObserverWorker →
         * BackupWorker). Bis 02.01.2027 war der Beobachter selbst der
         * Sicherungslauf. Am Emulator gesehen, was daraus folgte:
         *  1. Er stellte sich nach dem ersten Lauf nicht wieder scharf
         *     (KEEP aus dem laufenden Auftrag heraus tut nichts). Weitere
         *     Aufnahmen holte erst der Stundenlauf.
         *  2. Scheiterte der Lauf am Netz, wartete die Wiederholung nicht
         *     30 Sekunden, sondern auf die NAECHSTE Aufnahme: der Auftrag
         *     behielt seinen Mediathek-Ausloeser.
         *
         * Der Beobachter traegt deshalb nur den Ausloeser, keine
         * Netzbedingung und keine Wiederholung; beides gehoert zum Lauf.
         *
         * @param ausDemBeobachter true nur aus [MedienBeobachter.doWork]:
         *   dort laeuft der Auftrag noch, KEEP taete nichts. REPLACE wie
         *   bei Nextcloud und Immich.
         */
        fun watchMedia(context: Context, ausDemBeobachter: Boolean = false) {
            val wm = WorkManager.getInstance(context)
            // Der Beobachter alter Bauart (bis 1.26.4) war ein UploadWorker.
            wm.cancelUniqueWork(WATCH_ALT)
            if (!SettingsStore(context).backupEnabled) {
                wm.cancelUniqueWork(WATCH)
                return
            }
            wm.enqueueUniqueWork(
                WATCH,
                // KEEP: einen wartenden Beobachter nicht bei jedem App-Start
                // und jedem Lauf zuruecksetzen.
                if (ausDemBeobachter) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<MedienBeobachter>()
                    .setConstraints(
                        Constraints.Builder()
                            .addContentUriTrigger(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true,
                            )
                            .addContentUriTrigger(
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true,
                            )
                            .setTriggerContentUpdateDelay(15, TimeUnit.SECONDS)
                            .setTriggerContentMaxDelay(2, TimeUnit.MINUTES)
                            .build(),
                    )
                    .build(),
            )
        }

        /** Stuendlicher Wachlauf; UPDATE uebernimmt auch geaenderte
         *  Netz-Einstellungen. */
        fun ensurePeriodic(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(PERIODIC)
                return
            }
            wm.enqueueUniquePeriodicWork(
                PERIODIC,
                ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<UploadWorker>(1, TimeUnit.HOURS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(net(context))
                            .build(),
                    )
                    .build(),
            )
        }
    }
}
