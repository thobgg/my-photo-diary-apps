package de.bgghome.mpd.data

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * Wacht ueber die Mediathek: laeuft, wenn ein Bild oder Video dazukommt.
 *
 * Er sichert nicht selbst. Er stoesst einen Sicherungslauf an
 * ([UploadWorker.nachNeuerAufnahme]) und stellt sich wieder scharf, denn ein
 * Auftrag mit Mediathek-Ausloeser feuert genau einmal. Warum zwei Auftraege:
 * siehe [UploadWorker.watchMedia].
 *
 * Der Lauf wird bei jedem Ausloesen angestossen, auch wenn Android keine
 * einzelnen Adressen meldet: die Liste fehlt, wenn es zu viele Aenderungen
 * auf einmal waren oder das Geraet dazwischen neu gestartet wurde
 * (JobParameters.getTriggeredContentUris). Ein Lauf ohne Arbeit endet sofort.
 */
class MedienBeobachter(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        // Ausgeschaltet: nichts sichern und nicht wieder scharfstellen.
        if (!SettingsStore(applicationContext).backupEnabled) return Result.success()
        try {
            UploadWorker.nachNeuerAufnahme(applicationContext)
        } finally {
            // Zuletzt: REPLACE beendet diesen Auftrag.
            UploadWorker.watchMedia(applicationContext, ausDemBeobachter = true)
        }
        return Result.success()
    }
}
