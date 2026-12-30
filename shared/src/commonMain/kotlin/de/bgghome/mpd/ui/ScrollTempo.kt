package de.bgghome.mpd.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlin.math.abs
import kotlin.time.TimeSource

/**
 * Erkennt schnelles Durchscrollen einer Liste. Vorbild ist das Raster von
 * Google Fotos: wer durch die Bilder fliegt, bekommt nur die kleinen Bilder,
 * die scharfen folgen, sobald es langsamer wird.
 *
 * „Schnell" heisst hier: mehr als [SCHNELL_SCHIRME_JE_S] Bildschirmhoehen je
 * Sekunde. Der Wert ist eine eigene Festlegung (Google nennt seinen nicht).
 */
internal class ScrollTempo {
    private var gemessen by mutableStateOf(false)
    private var gehalten by mutableStateOf(false)

    /** Schnell gescrollt, oder es wird gerade gesprungen (Regler am Rand). */
    val schnell: Boolean get() = gemessen || gehalten

    /**
     * Spruenge ueber den Regler laufen nicht ueber die Scroll-Messung; der
     * Aufrufer meldet sie hier an und wieder ab.
     */
    fun halte(an: Boolean) { gehalten = an }

    private var seit = TimeSource.Monotonic.markNow()
    private var summePx = 0f
    private var schirmPx = 0

    /** An die Liste haengen: `Modifier.nestedScroll(tempo.connection)`. */
    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            summePx += abs(available.y)
            val ms = seit.elapsedNow().inWholeMilliseconds
            if (ms >= FENSTER_MS) {
                val pxJeS = summePx * 1000f / ms
                gemessen = schirmPx > 0 && pxJeS > schirmPx * SCHNELL_SCHIRME_JE_S
                summePx = 0f
                seit = TimeSource.Monotonic.markNow()
            }
            return Offset.Zero
        }
    }

    internal fun schirmhoehe(px: Int) { schirmPx = px }
    internal fun ruhe() {
        gemessen = false
        summePx = 0f
        seit = TimeSource.Monotonic.markNow()
    }

    private companion object {
        const val FENSTER_MS = 60L
        const val SCHNELL_SCHIRME_JE_S = 2f
    }
}

/**
 * [scrollt] = laeuft gerade eine Scrollbewegung, [schirmPx] = Hoehe des
 * sichtbaren Bereichs. Steht die Liste, gilt sie nie als schnell.
 */
@Composable
internal fun rememberScrollTempo(scrollt: () -> Boolean, schirmPx: () -> Int): ScrollTempo {
    val tempo = remember { ScrollTempo() }
    LaunchedEffect(tempo) {
        snapshotFlow { scrollt() to schirmPx() }.collect { (laeuft, hoehe) ->
            tempo.schirmhoehe(hoehe)
            if (!laeuft) tempo.ruhe()
        }
    }
    return tempo
}
