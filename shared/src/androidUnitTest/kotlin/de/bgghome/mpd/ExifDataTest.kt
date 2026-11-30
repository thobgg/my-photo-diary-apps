package de.bgghome.mpd

import de.bgghome.mpd.api.ExifData
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Vertrag GET …/exif: `has_backup` steuert „Letzte Bearbeitung
 *  zuruecknehmen" (30.11.2026). Ein Vertipper im SerialName fiele sonst
 *  nirgends auf — der Knopf bliebe still sichtbar. */
class ExifDataTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test fun hasBackupWirdGelesen() {
        assertEquals(true, json.decodeFromString(ExifData.serializer(), """{"file_size":12,"has_backup":true}""").hasBackup)
        assertEquals(false, json.decodeFromString(ExifData.serializer(), """{"has_backup":false}""").hasBackup)
    }

    @Test fun alterServerOhneFeld() =
        assertNull(json.decodeFromString(ExifData.serializer(), """{"file_size":12}""").hasBackup)
}
