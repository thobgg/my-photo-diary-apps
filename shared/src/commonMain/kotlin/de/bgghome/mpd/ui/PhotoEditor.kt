package de.bgghome.mpd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import de.bgghome.mpd.AppViewModel
import de.bgghome.mpd.api.Photo
import de.bgghome.mpd.api.editPhoto
import de.bgghome.mpd.api.exif
import de.bgghome.mpd.api.resetPhoto
import de.bgghome.mpd.bumpEditVersion
import de.bgghome.mpd.data.EditStand
import de.bgghome.mpd.data.EditVerlauf
import de.bgghome.mpd.data.EditorRegeln
import de.bgghome.mpd.shared.res.*
import de.bgghome.mpd.state.Texte
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// -- Foto-Editor -------------------------------------------------------------
//
// Umbau 30.11.2026 („mit der Bearbeiten-Funktion in der Lightbox
// unzufrieden"): Die Vorschau rechnet jetzt wie der Server
// (EditorVorschau.kt), jeder Schritt laesst sich zuruecknehmen, gedrueckt
// halten zeigt das Original, Geraderichten ueber eine Winkel-Skala mit
// Gitter, Zuschnitt mit Kanten und festen Seitenverhaeltnissen. Regeln in
// data/EditorRegeln.kt.

/** Kantenlaenge der Arbeitskopie: reicht fuer jeden Bildschirm, bleibt
 *  schnell genug, um bei jedem Reglerschritt neu zu rechnen. */
private const val VORSCHAU_PX = 1600

@Composable
internal fun PhotoEditorOverlay(
    vm: AppViewModel,
    photo: Photo,
    imageLoader: ImageLoader,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // Geraete-Aufnahme: das Schreiben braucht Androids Zustimmung (MediaStore).
    LokalesSchreiben(vm, imageLoader, onClose)
    val dienste = LocalSystemDienste.current
    val cMuted = MpdMuted // Theme-Read fuer Status-Setzungen in Callbacks
    val context = coil3.compose.LocalPlatformContext.current

    // Verlauf haelt die abgeschlossenen Schritte; `stand` ist der sichtbare
    // Stand (waehrend ein Regler gezogen wird, schon weiter als der Verlauf).
    val verlauf = remember { EditVerlauf() }
    var stand by remember { mutableStateOf(EditStand()) }
    fun schritt(neu: EditStand) { verlauf.setze(neu); stand = verlauf.aktuell }

    var resetConfirm by remember { mutableStateOf(false) }
    // „Letzte Bearbeitung zuruecknehmen" nur, wenn es einen Stand davor
    // gibt (has_backup, 30.11.2026). Bis die Antwort da ist: verborgen.
    // Alter Server ohne das Feld: sichtbar wie bisher.
    var kannZuruecknehmen by remember { mutableStateOf(false) }
    LaunchedEffect(photo.space, photo.album, photo.file) {
        if (photo.isLocal) return@LaunchedEffect
        kannZuruecknehmen = runCatching {
            vm.api.exif(vm.baseUrl, photo.space, photo.album, photo.file).hasBackup != false
        }.getOrDefault(true)
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Pair<String, Color>?>(null) }
    var vergleichen by remember { mutableStateOf(false) }
    var winkelZug by remember { mutableStateOf(false) }

    // Zuschnitt: cropMode = Rahmen offen, cropDraft = Rahmen in Arbeit
    var cropMode by remember { mutableStateOf(false) }
    var cropDraft by remember { mutableStateOf(EditorRegeln.GANZ) }
    /** Gewaehltes Verhaeltnis in Bildpixeln (w/h), null = frei. */
    var verhaeltnis by remember { mutableStateOf<Float?>(null) }

    // Arbeitskopie laden. Groesse begrenzt (11.09.2026): bei einer
    // Geraeteaufnahme ist xlUrl das Original, 12 MP waeren 48 MB.
    var quelle by remember { mutableStateOf<ImageBitmap?>(null) }
    var ladeFehler by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(photo.xlUrl) {
        ladeFehler = null
        val result = imageLoader.execute(
            coil3.request.ImageRequest.Builder(context)
                .data(photo.xlUrl)
                .size(VORSCHAU_PX)
                .softwareBitmap()
                .build(),
        )
        val bmp = result.image?.zuImageBitmap()
        if (bmp != null) quelle = bmp
        else ladeFehler = (result as? coil3.request.ErrorResult)?.throwable?.let {
            Texte.t(Res.string.editor_load_failed_reason, it.javaClass.simpleName)
        } ?: Texte.t(Res.string.editor_load_failed)
    }

    // Vorschau in zwei Stufen, beide abseits des Hauptthreads. Ein neuer
    // Wert bricht die laufende Rechnung ab (produceState mit Schluesseln).
    val geometrie by produceState<ImageBitmap?>(
        null, quelle, stand.rotation, stand.flipH, stand.flipV, stand.straighten,
    ) {
        val q = quelle ?: return@produceState
        value = withContext(Dispatchers.Default) { vorschauGeometrie(q, stand.params()) }
    }
    // Im Rahmen-Modus ohne Zuschnitt: dort wird er ja gerade gesetzt.
    val zuschnittFuerVorschau = if (cropMode) null else stand.crop
    val fertig by produceState<ImageBitmap?>(
        null, geometrie, zuschnittFuerVorschau, stand.brightness, stand.contrast, stand.saturation,
    ) {
        val g = geometrie ?: return@produceState
        value = withContext(Dispatchers.Default) {
            vorschauFertig(g, stand.params().copy(crop = zuschnittFuerVorschau?.let {
                de.bgghome.mpd.api.CropBox(it.left, it.top, it.width, it.height)
            }))
        }
    }

    fun save() {
        val params = stand.params()
        if (params.isNoOp) {
            status = Texte.t(Res.string.editor_no_changes) to cMuted
            scope.launch { delay(1200); onClose() }
            return
        }
        busy = true
        status = Texte.t(Res.string.status_saving) to cMuted
        if (photo.isLocal) {
            // Geraete-Aufnahme: gerechnet wird hier, geschrieben erst nach
            // Androids Rueckfrage. Es gibt KEINE .bak wie beim Server —
            // deshalb sagt es die Rueckfrage vorher.
            dienste.bearbeiteLokal(vm, photo, params) { msg ->
                status = msg to MpdRed
                busy = false
            }
            return
        }
        scope.launch {
            try {
                val backup = vm.api.editPhoto(
                    vm.baseUrl, photo.space, photo.album, photo.file, params,
                )
                vm.bumpEditVersion(photo)
                status = (backup?.let { Texte.t(Res.string.status_saved_backup, it) }
                    ?: Texte.t(Res.string.status_saved)) to MpdGreen
                delay(900)
                onClose()
            } catch (e: Exception) {
                status = (e.message ?: Texte.t(Res.string.status_save_error)) to MpdRed
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                ladeFehler != null -> Text(
                    ladeFehler!!, color = MpdRed, fontSize = 14.sp,
                    modifier = Modifier.padding(24.dp),
                )
                cropMode -> {
                    val g = geometrie
                    CropEditor(
                        bitmap = fertig,
                        crop = cropDraft,
                        onCropChange = { cropDraft = it },
                        verhaeltnis = verhaeltnis?.let { v ->
                            g?.let { EditorRegeln.normiert(v, it.width.toFloat() / it.height) }
                        },
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                    )
                }
                else -> VorschauFlaeche(
                    bild = if (vergleichen) quelle else fertig,
                    gitter = winkelZug,
                    onVergleich = { vergleichen = it },
                    modifier = Modifier.fillMaxSize().padding(8.dp),
                )
            }
        }

        if (cropMode) {
            ZuschnittLeiste(
                verhaeltnis = verhaeltnis,
                bildAr = geometrie?.let { it.width.toFloat() / it.height },
                onVerhaeltnis = { v, ar ->
                    verhaeltnis = v
                    if (v != null && ar != null) {
                        cropDraft = EditorRegeln.rahmenMitVerhaeltnis(EditorRegeln.normiert(v, ar), cropDraft)
                    }
                },
                onGanz = { verhaeltnis = null; cropDraft = EditorRegeln.GANZ },
                onAbbrechen = { cropMode = false },
                onUebernehmen = {
                    schritt(stand.copy(crop = EditorRegeln.alsZuschnitt(cropDraft)))
                    cropMode = false
                },
            )
            return@Column
        }

        Column(
            Modifier
                .fillMaxWidth()
                .background(Color(0xF2141414))
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Gleiche Zeichen wie Rueckgaengig/Wiederherstellen im Album
                VerlaufZeichen("↶", stringResource(Res.string.undo_title), verlauf.kannZurueck) {
                    verlauf.zurueck(); stand = verlauf.aktuell
                }
                VerlaufZeichen("↷", stringResource(Res.string.redo_title), verlauf.kannVor) {
                    verlauf.vor(); stand = verlauf.aktuell
                }
                Spacer(Modifier.width(16.dp))
                IconButton(onClick = { schritt(EditorRegeln.drehe90(stand)) }) {
                    Icon(MpdIcons.RotateCw, stringResource(Res.string.editor_rotate), Modifier.size(22.dp), tint = MpdText)
                }
                IconButton(onClick = { schritt(EditorRegeln.spiegleH(stand)) }) {
                    Icon(
                        MpdIcons.FlipH, stringResource(Res.string.editor_flip_h), Modifier.size(22.dp),
                        tint = if (stand.flipH) MpdBlue else MpdText,
                    )
                }
                IconButton(onClick = { schritt(EditorRegeln.spiegleV(stand)) }) {
                    Icon(
                        MpdIcons.FlipV, stringResource(Res.string.editor_flip_v), Modifier.size(22.dp),
                        tint = if (stand.flipV) MpdBlue else MpdText,
                    )
                }
                IconButton(onClick = {
                    cropDraft = stand.crop ?: EditorRegeln.GANZ
                    verhaeltnis = null
                    cropMode = true
                }) {
                    Icon(
                        MpdIcons.Crop, stringResource(Res.string.editor_crop), Modifier.size(22.dp),
                        tint = if (stand.crop != null) MpdBlue else MpdText,
                    )
                }
            }
            if (stand.crop != null) {
                Text(
                    stringResource(Res.string.editor_crop_active),
                    color = MpdGoldLt, fontSize = 12.sp,
                    modifier = Modifier
                        .clickable { schritt(stand.copy(crop = null)) }
                        .padding(vertical = 2.dp),
                )
            }

            // Tonwerte rechnen auch fuer Geraete-Aufnahmen wie Pillow
            // (data/Tonwerte.kt, seit 07.09.2026).
            TonRegler(Res.string.editor_brightness, stand.brightness,
                { stand = stand.copy(brightness = it) }, { schritt(stand) }) { schritt(stand.copy(brightness = 0)) }
            TonRegler(Res.string.editor_contrast, stand.contrast,
                { stand = stand.copy(contrast = it) }, { schritt(stand) }) { schritt(stand.copy(contrast = 0)) }
            TonRegler(Res.string.editor_saturation, stand.saturation,
                { stand = stand.copy(saturation = it) }, { schritt(stand) }) { schritt(stand.copy(saturation = 0)) }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.editor_straighten), color = MpdMuted, fontSize = 12.sp,
                    modifier = Modifier
                        .width(92.dp)
                        .pointerInput(Unit) {
                            detectTapGestures(onDoubleTap = { schritt(stand.copy(straighten = 0f)) })
                        },
                )
                WinkelSkala(
                    wert = stand.straighten,
                    onWert = { stand = stand.copy(straighten = it) },
                    onZug = { an ->
                        winkelZug = an
                        if (!an) schritt(stand)
                    },
                    onNull = { schritt(stand.copy(straighten = 0f)) },
                    modifier = Modifier.weight(1f).height(44.dp),
                )
                Text(
                    "%.1f°".format(stand.straighten), color = MpdText, fontSize = 12.sp,
                    modifier = Modifier.width(46.dp).padding(start = 6.dp),
                )
            }

            Text(
                stringResource(Res.string.editor_hint),
                color = MpdMuted, fontSize = 11.sp,
                modifier = Modifier.padding(top = 4.dp),
            )
            if (photo.isLocal) {
                Text(
                    stringResource(Res.string.editor_local_hint),
                    color = MpdGoldLt, fontSize = 12.sp,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                )
            }

            status?.let { (text, color) ->
                Text(text, color = color, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // DELETE /edit holt die .bak zurueck — nur fuer Server-Dateien;
                // eine Geraete-Aufnahme hat weder das eine noch das andere.
                if (!photo.isLocal && kannZuruecknehmen) {
                    TextButton(onClick = { resetConfirm = true }, enabled = !busy) {
                        Text(stringResource(Res.string.editor_reset), color = MpdGoldLt, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onClose, enabled = !busy) {
                    Text(stringResource(Res.string.common_cancel), color = MpdMuted)
                }
                TextButton(onClick = { save() }, enabled = !busy && quelle != null) {
                    Text(stringResource(Res.string.common_save), color = MpdBlue)
                }
            }
        }
    }

    if (resetConfirm) {
        AlertDialog(
            onDismissRequest = { resetConfirm = false },
            title = { Text(stringResource(Res.string.editor_reset_title)) },
            text = { Text(stringResource(Res.string.editor_reset_body)) },
            confirmButton = {
                TextButton(onClick = {
                    resetConfirm = false
                    busy = true
                    status = Texte.t(Res.string.status_resetting) to cMuted
                    scope.launch {
                        try {
                            vm.api.resetPhoto(vm.baseUrl, photo.space, photo.album, photo.file)
                            vm.bumpEditVersion(photo)
                            status = Texte.t(Res.string.status_reset_done) to MpdGreen
                            delay(900)
                            onClose()
                        } catch (e: Exception) {
                            status = (e.message ?: Texte.t(Res.string.status_error)) to MpdRed
                        } finally {
                            busy = false
                        }
                    }
                }) { Text(stringResource(Res.string.editor_reset_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { resetConfirm = false }) { Text(stringResource(Res.string.common_cancel)) }
            },
        )
    }
}

/**
 * Vorschaubild. Gedrueckt halten zeigt das Original ([onVergleich]); mit
 * [gitter] liegt ein dichtes Gitter darueber, solange der Winkel gezogen
 * wird — daran laesst sich ein Horizont ausrichten (wie Lightroom mobile).
 */
@Composable
private fun VorschauFlaeche(
    bild: ImageBitmap?,
    gitter: Boolean,
    onVergleich: (Boolean) -> Unit,
    modifier: Modifier,
) {
    if (bild == null) {
        Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val density = LocalDensity.current.density
    BoxWithConstraints(
        modifier.pointerInput(Unit) {
            detectTapGestures(onPress = {
                onVergleich(true)
                tryAwaitRelease()
                onVergleich(false)
            })
        },
        contentAlignment = Alignment.Center,
    ) {
        Image(bild, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        if (gitter) {
            val r = fitRect(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(), bild.width, bild.height)
            Canvas(Modifier.fillMaxSize()) {
                val zelle = 28f * density
                val fein = Color(0x59FFFFFF)
                var x = r.left + zelle
                while (x < r.right) { drawLine(fein, Offset(x, r.top), Offset(x, r.bottom), density); x += zelle }
                var y = r.top + zelle
                while (y < r.bottom) { drawLine(fein, Offset(r.left, y), Offset(r.right, y), density); y += zelle }
                // Mittellinien kraeftiger: der Horizont sitzt oft dort
                val stark = Color(0xB3FFFFFF)
                drawLine(stark, Offset(r.left, r.center.y), Offset(r.right, r.center.y), 1.5f * density)
                drawLine(stark, Offset(r.center.x, r.top), Offset(r.center.x, r.bottom), 1.5f * density)
            }
        }
    }
}

/**
 * Winkel-Skala zum Geraderichten: waagerecht wischen dreht in 0,1°-Schritten
 * (ein Teilstrich = 1°), Doppeltipp stellt auf 0. Die Skala laeuft unter
 * der festen Mittelmarke durch, wie die Drehscheibe in Google Fotos.
 */
@Composable
private fun WinkelSkala(
    wert: Float,
    onWert: (Float) -> Unit,
    onZug: (Boolean) -> Unit,
    onNull: () -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current.density
    val proGrad = 12f * density
    val akzent = MpdBlue
    val strich = MpdMuted
    // Die Gesten starten nicht neu; aktuelle Werte und Rueckrufe nachreichen.
    val wertJetzt by rememberUpdatedState(wert)
    val onWertJetzt by rememberUpdatedState(onWert)
    val onZugJetzt by rememberUpdatedState(onZug)
    val onNullJetzt by rememberUpdatedState(onNull)
    // Zug relativ zum Wert beim Aufsetzen: [0] Startwinkel, [1] Weg in px
    val zug = remember { FloatArray(2) }
    Canvas(
        modifier
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onNullJetzt() })
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { zug[0] = wertJetzt; zug[1] = 0f; onZugJetzt(true) },
                    onDragEnd = { onZugJetzt(false) },
                    onDragCancel = { onZugJetzt(false) },
                ) { change, dx ->
                    change.consume()
                    zug[1] += dx
                    // Nach rechts wischen schiebt die Skala nach rechts,
                    // der Winkel unter der Marke wird also kleiner.
                    onWertJetzt(EditorRegeln.winkel(zug[0] - zug[1] / proGrad))
                }
            },
    ) {
        val mitte = size.width / 2
        val sichtbar = (size.width / 2 / proGrad).toInt() + 1
        for (i in -sichtbar..sichtbar) {
            val g = wert.roundToInt() + i
            if (g < -45 || g > 45) continue
            val x = mitte + (g - wert) * proGrad
            val lang = g % 5 == 0
            val h = if (lang) size.height * 0.55f else size.height * 0.3f
            val top = (size.height - h) / 2
            drawLine(
                if (g == 0) akzent else strich,
                Offset(x, top), Offset(x, top + h),
                if (lang) 1.5f * density else density,
            )
        }
        drawLine(akzent, Offset(mitte, 0f), Offset(mitte, size.height), 2.5f * density)
    }
}

/** Regler fuer einen Tonwert. Doppeltipp auf den Namen setzt ihn auf 0. */
@Composable
private fun TonRegler(
    name: StringResource,
    wert: Int,
    onWert: (Int) -> Unit,
    onFertig: () -> Unit,
    onNull: () -> Unit,
) {
    val onNullJetzt by rememberUpdatedState(onNull)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(name), color = MpdMuted, fontSize = 12.sp,
            modifier = Modifier
                .width(92.dp)
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { onNullJetzt() }) },
        )
        Slider(
            value = wert.toFloat(),
            onValueChange = { onWert(it.roundToInt()) },
            onValueChangeFinished = onFertig,
            valueRange = -100f..100f,
            modifier = Modifier.weight(1f).height(32.dp),
            colors = SliderDefaults.colors(
                thumbColor = MpdBlue,
                activeTrackColor = MpdBlue,
                inactiveTrackColor = MpdBorder,
            ),
        )
        Text("$wert", color = MpdText, fontSize = 12.sp, modifier = Modifier.width(46.dp).padding(start = 6.dp))
    }
}

@Composable
private fun VerlaufZeichen(zeichen: String, beschreibung: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = beschreibung },
        contentAlignment = Alignment.Center,
    ) {
        Text(zeichen, fontSize = 22.sp, color = if (enabled) MpdText else MpdMuted)
    }
}

/** Seitenverhaeltnisse in Bildpixeln (lange Seite / kurze Seite). */
private val VERHAELTNISSE = listOf(
    Res.string.crop_ratio_1_1 to 1f,
    Res.string.crop_ratio_4_3 to 4f / 3f,
    Res.string.crop_ratio_16_9 to 16f / 9f,
)

/** Leiste des Rahmen-Modus: Verhaeltnisse, Ganzes Bild, Abbrechen, Uebernehmen. */
@Composable
private fun ZuschnittLeiste(
    verhaeltnis: Float?,
    bildAr: Float?,
    onVerhaeltnis: (Float?, Float?) -> Unit,
    onGanz: () -> Unit,
    onAbbrechen: () -> Unit,
    onUebernehmen: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Color(0xF2141414))
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            VerhaeltnisChip(stringResource(Res.string.crop_ratio_free), verhaeltnis == null) {
                onVerhaeltnis(null, bildAr)
            }
            VerhaeltnisChip(stringResource(Res.string.crop_ratio_original), bildAr != null && verhaeltnis == bildAr) {
                onVerhaeltnis(bildAr, bildAr)
            }
            for ((name, lang) in VERHAELTNISSE) {
                // Im Hochformat gilt 4:3 als 3:4 — Ausrichtung folgt dem Bild.
                val v = if (bildAr != null && bildAr < 1f) 1f / lang else lang
                VerhaeltnisChip(stringResource(name), verhaeltnis == v && verhaeltnis != bildAr) {
                    onVerhaeltnis(v, bildAr)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onGanz) { Text(stringResource(Res.string.crop_whole), color = MpdMuted) }
            TextButton(onClick = onAbbrechen) { Text(stringResource(Res.string.common_cancel), color = MpdMuted) }
            TextButton(onClick = onUebernehmen) { Text(stringResource(Res.string.crop_apply), color = MpdBlue) }
        }
    }
}

@Composable
private fun VerhaeltnisChip(text: String, aktiv: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (aktiv) MpdBlue else Color(0x33FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text, color = Color.White, fontSize = 13.sp)
    }
}
