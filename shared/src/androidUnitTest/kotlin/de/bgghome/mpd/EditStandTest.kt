package de.bgghome.mpd

import org.junit.Assert.assertEquals
import org.junit.Test

/** Nach dem Speichern im Foto-Editor braucht das Bild eine neue Adresse,
 *  sonst liefert Coil das alte aus dem Speicher (MediaActions.kt). */
class EditStandTest {
    @Test fun ohneStandBleibtDieAdresse() =
        assertEquals("/api/thumbnail/shared/a/b.jpg?size=m", mitStand("/api/thumbnail/shared/a/b.jpg?size=m", null))

    @Test fun mitQueryWirdAngehaengt() =
        assertEquals("/api/thumbnail/shared/a/b.jpg?size=m&v=ab12&e=7",
            mitStand("/api/thumbnail/shared/a/b.jpg?size=m&v=ab12", 7L))

    @Test fun ohneQueryBeginntDieQuery() =
        assertEquals("https://nas/api/photo/shared/a/b.jpg/download?e=7",
            mitStand("https://nas/api/photo/shared/a/b.jpg/download", 7L))

    @Test fun geraeteAdressenBleibenUnberuehrt() {
        assertEquals("content://media/external/images/media/5", mitStand("content://media/external/images/media/5", 7L))
        assertEquals("file:///tmp/x.jpg", mitStand("file:///tmp/x.jpg", 7L))
    }

    @Test fun schluesselTrenntGleicheNamenInVerschiedenenAlben() =
        assert(editKey("shared", "2019 - Prag", "a.jpg") != editKey("shared", "2020 - Mallorca", "a.jpg"))
}
