package de.bgghome.mpd.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import de.bgghome.mpd.data.EditorRegeln

/*
 * Zuschnitt-Editor. Die normierte CropBox bezieht sich aufs Bild NACH
 * exif_transpose → rotate → flips → straighten (core/photo_edit.py) —
 * deshalb wird die Vorschau hier mit exakt derselben Pipeline vorberechnet
 * (inkl. einbeschriebenem Rechteck beim Geraderichten, Formel wie
 * _largest_inscribed_rect / stackoverflow.com/q/16702966).
 */

/** Groesstes achsparalleles Rechteck in einem um [angleRad] gedrehten w×h. */
internal fun largestInscribedRect(w: Float, h: Float, angleRad: Double): Pair<Float, Float> {
    if (w <= 0f || h <= 0f) return 0f to 0f
    var a = abs(angleRad) % Math.PI
    if (a > Math.PI / 2) a = Math.PI - a
    val sinA = sin(a).toFloat()
    val cosA = cos(a).toFloat()
    val widthIsLonger = w >= h
    val long = if (widthIsLonger) w else h
    val short = if (widthIsLonger) h else w
    return if (short <= 2f * sinA * cosA * long || abs(sinA - cosA) < 1e-10f) {
        val x = 0.5f * short
        if (widthIsLonger) (x / sinA) to (x / cosA) else (x / cosA) to (x / sinA)
    } else {
        val cos2a = cosA * cosA - sinA * sinA
        ((w * cosA - h * sinA) / cos2a) to ((h * cosA - w * sinA) / cos2a)
    }
}

/**
 * Vorschau-Bitmap mit der Server-Transformationskette (ohne Farb-Filter).
 * Gerechnet auf einem Compose-Canvas statt mit android.graphics.Matrix,
 * damit derselbe Code auf dem Desktop laeuft (22.09.2026).
 */
internal fun cropPreviewBitmap(
    src: ImageBitmap,
    rotation: Int,
    flipH: Boolean,
    flipV: Boolean,
    straighten: Float,
): ImageBitmap {
    var bmp = src
    if (rotation != 0 || flipH || flipV) {
        val quer = ((rotation % 360) + 360) % 360 in setOf(90, 270)
        val w = if (quer) bmp.height else bmp.width
        val h = if (quer) bmp.width else bmp.height
        val out = ImageBitmap(w, h)
        val canvas = Canvas(out)
        canvas.translate(w / 2f, h / 2f)
        canvas.rotate(rotation.toFloat())
        canvas.scale(if (flipH) -1f else 1f, if (flipV) -1f else 1f)
        canvas.translate(-bmp.width / 2f, -bmp.height / 2f)
        canvas.drawImage(bmp, Offset.Zero, Paint())
        bmp = out
    }
    if (abs(straighten) > 0.01f) {
        val w = bmp.width.toFloat()
        val h = bmp.height.toFloat()
        val rad = Math.toRadians(straighten.toDouble())
        val bw = (abs(w * cos(rad)) + abs(h * sin(rad))).toInt().coerceAtLeast(1)
        val bh = (abs(w * sin(rad)) + abs(h * cos(rad))).toInt().coerceAtLeast(1)
        val rotated = ImageBitmap(bw, bh)
        Canvas(rotated).apply {
            translate(bw / 2f, bh / 2f)
            rotate(straighten)
            translate(-w / 2f, -h / 2f)
            drawImage(bmp, Offset.Zero, Paint())
        }
        val (wr, hr) = largestInscribedRect(w, h, rad)
        val cw = wr.toInt().coerceIn(1, bw)
        val ch = hr.toInt().coerceIn(1, bh)
        val out = ImageBitmap(cw, ch)
        Canvas(out).drawImage(
            rotated,
            Offset(-((bw - cw) / 2).coerceAtLeast(0).toFloat(), -((bh - ch) / 2).coerceAtLeast(0).toFloat()),
            Paint(),
        )
        bmp = out
    }
    return bmp
}

/**
 * Rahmen-Editor: Ecken und Kanten ziehen, Innenflaeche verschiebt.
 * [crop] und [onCropChange] arbeiten normiert (0..1) im transformierten
 * Bildraum. [verhaeltnis] = festes normiertes Seitenverhaeltnis (w/h im
 * 0..1-Raum, s. EditorRegeln.normiert), null = frei.
 */
@Composable
internal fun CropEditor(
    bitmap: ImageBitmap?,
    crop: Rect,
    onCropChange: (Rect) -> Unit,
    modifier: Modifier = Modifier,
    verhaeltnis: Float? = null,
    onZugEnde: () -> Unit = {},
) {
    if (bitmap == null) {
        Box(modifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val density = LocalDensity.current.density

    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        val bild = fitRect(containerW, containerH, bitmap.width, bitmap.height)

        fun toScreen(r: Rect) = Rect(
            bild.left + r.left * bild.width, bild.top + r.top * bild.height,
            bild.left + r.right * bild.width, bild.top + r.bottom * bild.height,
        )

        var griff by remember { mutableStateOf(EditorRegeln.Griff.KEINER) }
        // Der Gestenblock startet nicht neu, wenn sich der Rahmen aendert;
        // rememberUpdatedState reicht den aktuellen Rahmen nach (Fix vom
        // 12.09.2026: sonst rechnete jeder Zug vom Ausgangsrahmen).
        val cropJetzt by rememberUpdatedState(crop)
        val verhaeltnisJetzt by rememberUpdatedState(verhaeltnis)
        val zugEnde by rememberUpdatedState(onZugEnde)

        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(bitmap) {
                    detectDragGestures(
                        onDragStart = { pos ->
                            griff = greife(toScreen(cropJetzt), pos, 28f * density)
                        },
                        onDragEnd = { griff = EditorRegeln.Griff.KEINER; zugEnde() },
                        onDragCancel = { griff = EditorRegeln.Griff.KEINER; zugEnde() },
                    ) { change, drag ->
                        if (griff == EditorRegeln.Griff.KEINER) return@detectDragGestures
                        change.consume()
                        onCropChange(
                            EditorRegeln.ziehen(
                                cropJetzt, griff,
                                drag.x / bild.width, drag.y / bild.height,
                                verhaeltnisJetzt,
                            ),
                        )
                    }
                },
        ) {
            val r = toScreen(crop)
            val scrim = Color(0x99000000)
            // Abdunkeln ausserhalb des Rahmens
            drawRect(scrim, Offset(bild.left, bild.top), Size(bild.width, r.top - bild.top))
            drawRect(scrim, Offset(bild.left, r.bottom), Size(bild.width, bild.bottom - r.bottom))
            drawRect(scrim, Offset(bild.left, r.top), Size(r.left - bild.left, r.height))
            drawRect(scrim, Offset(r.right, r.top), Size(bild.right - r.right, r.height))
            // Rahmen + Drittel-Linien
            drawRect(Color.White, r.topLeft, r.size, style = Stroke(width = 1.5f * density))
            for (i in 1..2) {
                val gx = r.left + r.width * i / 3
                val gy = r.top + r.height * i / 3
                drawLine(Color(0x66FFFFFF), Offset(gx, r.top), Offset(gx, r.bottom), density)
                drawLine(Color(0x66FFFFFF), Offset(r.left, gy), Offset(r.right, gy), density)
            }
            // Griffe: Kreise an den Ecken, Balken mittig an den Kanten
            val hs = 10f * density
            for ((cx, cy) in listOf(
                r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom,
            )) {
                drawCircle(Color.White, hs / 2, Offset(cx, cy))
            }
            val bal = 18f * density
            val dick = 4f * density
            drawLine(Color.White, Offset(r.center.x - bal / 2, r.top), Offset(r.center.x + bal / 2, r.top), dick)
            drawLine(Color.White, Offset(r.center.x - bal / 2, r.bottom), Offset(r.center.x + bal / 2, r.bottom), dick)
            drawLine(Color.White, Offset(r.left, r.center.y - bal / 2), Offset(r.left, r.center.y + bal / 2), dick)
            drawLine(Color.White, Offset(r.right, r.center.y - bal / 2), Offset(r.right, r.center.y + bal / 2), dick)
        }
    }
}

/** Welcher Griff liegt unter [pos]? Ecken vor Kanten vor Innenflaeche. */
private fun greife(r: Rect, pos: Offset, grab: Float): EditorRegeln.Griff {
    fun nah(x: Float, y: Float) = abs(pos.x - x) < grab && abs(pos.y - y) < grab
    val inX = pos.x > r.left - grab && pos.x < r.right + grab
    val inY = pos.y > r.top - grab && pos.y < r.bottom + grab
    return when {
        nah(r.left, r.top) -> EditorRegeln.Griff.OL
        nah(r.right, r.top) -> EditorRegeln.Griff.OR
        nah(r.left, r.bottom) -> EditorRegeln.Griff.UL
        nah(r.right, r.bottom) -> EditorRegeln.Griff.UR
        inY && abs(pos.x - r.left) < grab -> EditorRegeln.Griff.L
        inY && abs(pos.x - r.right) < grab -> EditorRegeln.Griff.R
        inX && abs(pos.y - r.top) < grab -> EditorRegeln.Griff.O
        inX && abs(pos.y - r.bottom) < grab -> EditorRegeln.Griff.U
        r.contains(pos) -> EditorRegeln.Griff.VERSCHIEBEN
        else -> EditorRegeln.Griff.KEINER
    }
}

/** Rechteck eines mit ContentScale.Fit gezeigten Bildes im Container. */
internal fun fitRect(containerW: Float, containerH: Float, bildW: Int, bildH: Int): Rect {
    val ar = bildW.toFloat() / bildH
    val (w, h) = if (containerW / containerH > ar) (containerH * ar) to containerH
    else containerW to (containerW / ar)
    val l = (containerW - w) / 2
    val t = (containerH - h) / 2
    return Rect(l, t, l + w, t + h)
}
