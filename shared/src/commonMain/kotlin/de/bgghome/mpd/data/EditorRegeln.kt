package de.bgghome.mpd.data

import androidx.compose.ui.geometry.Rect
import de.bgghome.mpd.api.CropBox
import de.bgghome.mpd.api.PhotoEditParams
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Regeln des Foto-Editors (30.11.2026), getestet in EditorRegelnTest.
 *
 * Der Zuschnitt ist normiert (0..1) und bezieht sich auf das Bild NACH
 * drehen → spiegeln → geraderichten (core/photo_edit.py). Drehen oder
 * Spiegeln nach dem Zuschneiden muss den Rahmen deshalb mitnehmen, sonst
 * meint derselbe Rahmen danach eine andere Bildstelle.
 */

/** Alles, was der Editor einstellt — ein Schritt im Verlauf. */
data class EditStand(
    val rotation: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val straighten: Float = 0f,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    /** Zuschnitt, null = ganzes Bild. */
    val crop: Rect? = null,
) {
    fun params() = PhotoEditParams(
        rotation = ((rotation % 360) + 360) % 360,
        flip = flipH, flipV = flipV,
        straighten = straighten,
        brightness = brightness, contrast = contrast, saturation = saturation,
        crop = crop?.let { CropBox(it.left, it.top, it.width, it.height) },
    )
}

object EditorRegeln {

    val GANZ = Rect(0f, 0f, 1f, 1f)

    /** Kleinste Rahmenkante, normiert. */
    const val MIN_RAHMEN = 0.05f

    /**
     * Um 90° im Uhrzeigersinn drehen, wie man es SIEHT.
     *
     * Der Server dreht erst und spiegelt danach. Ist genau eine Spiegelung
     * aktiv, dreht ein „+90" das sichtbare Bild deshalb gegen den
     * Uhrzeigersinn — der Knopf mit dem Rechtspfeil drehte nach links.
     * Darum dann −90. Der Rahmen dreht sichtbar mit.
     */
    fun drehe90(s: EditStand): EditStand {
        val schritt = if (s.flipH xor s.flipV) -90 else 90
        return s.copy(
            rotation = (((s.rotation + schritt) % 360) + 360) % 360,
            crop = s.crop?.let { r -> Rect(1f - r.bottom, r.left, 1f - r.top, r.right) },
        )
    }

    /** Waagerecht spiegeln, Rahmen mit. */
    fun spiegleH(s: EditStand) = s.copy(
        flipH = !s.flipH,
        crop = s.crop?.let { r -> Rect(1f - r.right, r.top, 1f - r.left, r.bottom) },
    )

    /** Senkrecht spiegeln, Rahmen mit. */
    fun spiegleV(s: EditStand) = s.copy(
        flipV = !s.flipV,
        crop = s.crop?.let { r -> Rect(r.left, 1f - r.bottom, r.right, 1f - r.top) },
    )

    /** Geraderichten in 0,1°-Schritten, ±45° wie der Server erlaubt. */
    fun winkel(grad: Float): Float = ((grad * 10f).roundToInt() / 10f).coerceIn(-45f, 45f)

    /** Voller Rahmen gilt als „kein Zuschnitt". */
    fun alsZuschnitt(r: Rect): Rect? =
        r.takeIf { it.left > 0.001f || it.top > 0.001f || it.right < 0.999f || it.bottom < 0.999f }

    /**
     * Seitenverhaeltnis im Bild: [verhaeltnis] (Breite/Hoehe in Pixeln)
     * als normiertes Verhaeltnis fuer ein Bild mit [bildAr] = w/h.
     */
    fun normiert(verhaeltnis: Float, bildAr: Float) = verhaeltnis / bildAr

    /**
     * Groesster Rahmen mit dem normierten Verhaeltnis [n] (w/h), mittig
     * um die Mitte von [um] und ganz im Bild. So setzt Google Fotos einen
     * neu gewaehlten Rahmen.
     */
    fun rahmenMitVerhaeltnis(n: Float, um: Rect = GANZ): Rect {
        var w = 1f
        var h = w / n
        if (h > 1f) { h = 1f; w = h * n }
        val cx = um.center.x.coerceIn(w / 2, 1f - w / 2)
        val cy = um.center.y.coerceIn(h / 2, 1f - h / 2)
        return Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }

    enum class Griff { OL, OR, UL, UR, L, O, R, U, VERSCHIEBEN, KEINER }

    /**
     * Rahmen [r] am [griff] um (dx, dy) ziehen, normiert. Mit festem
     * Verhaeltnis [n] folgt die zweite Kante: an Ecken bleibt die
     * gegenueberliegende Ecke stehen, an Kanten waechst der Rahmen
     * mittig zur anderen Richtung.
     */
    fun ziehen(r: Rect, griff: Griff, dx: Float, dy: Float, n: Float? = null): Rect {
        if (griff == Griff.KEINER) return r
        if (griff == Griff.VERSCHIEBEN) {
            val l = (r.left + dx).coerceIn(0f, 1f - r.width)
            val t = (r.top + dy).coerceIn(0f, 1f - r.height)
            return Rect(l, t, l + r.width, t + r.height)
        }
        var l = r.left; var t = r.top; var rr = r.right; var b = r.bottom
        when (griff) {
            Griff.OL -> { l += dx; t += dy }
            Griff.OR -> { rr += dx; t += dy }
            Griff.UL -> { l += dx; b += dy }
            Griff.UR -> { rr += dx; b += dy }
            Griff.L -> l += dx
            Griff.R -> rr += dx
            Griff.O -> t += dy
            Griff.U -> b += dy
            else -> Unit
        }
        // Nur die bewegte Kante begrenzen, gegen die stehende Gegenkante.
        // (Beide gegeneinander zu klemmen warf bei einem weiten Zug ueber
        // die Gegenkante hinaus eine Ausnahme — leerer Bereich.)
        if (l != r.left) l = l.coerceIn(0f, r.right - MIN_RAHMEN)
        if (rr != r.right) rr = rr.coerceIn(r.left + MIN_RAHMEN, 1f)
        if (t != r.top) t = t.coerceIn(0f, r.bottom - MIN_RAHMEN)
        if (b != r.bottom) b = b.coerceIn(r.top + MIN_RAHMEN, 1f)
        if (n == null) return Rect(l, t, rr, b)
        return erzwinge(Rect(l, t, rr, b), griff, n)
    }

    /** Verhaeltnis [n] nach einem Zug am [griff] herstellen, im Bild bleiben. */
    private fun erzwinge(r: Rect, griff: Griff, n: Float): Rect {
        val kante = griff == Griff.L || griff == Griff.R || griff == Griff.O || griff == Griff.U
        // Massgeblich ist die Seite, an der gezogen wurde.
        var w: Float
        var h: Float
        if (griff == Griff.O || griff == Griff.U) { h = r.height; w = h * n }
        else if (kante) { w = r.width; h = w / n }
        else if (r.width / r.height > n) { h = r.height; w = h * n }
        else { w = r.width; h = w / n }
        // Ankerpunkt: gegenueberliegende Ecke bzw. Kantenmitte
        val ax = when (griff) {
            Griff.OL, Griff.UL, Griff.L -> r.right
            Griff.OR, Griff.UR, Griff.R -> r.left
            else -> r.center.x
        }
        val ay = when (griff) {
            Griff.OL, Griff.OR, Griff.O -> r.bottom
            Griff.UL, Griff.UR, Griff.U -> r.top
            else -> r.center.y
        }
        // Platz bis zum Bildrand vom Anker aus in Zugrichtung begrenzt die Groesse
        val maxW = when (griff) {
            Griff.OL, Griff.UL, Griff.L -> ax
            Griff.OR, Griff.UR, Griff.R -> 1f - ax
            else -> 2f * minOf(ax, 1f - ax)
        }
        val maxH = when (griff) {
            Griff.OL, Griff.OR, Griff.O -> ay
            Griff.UL, Griff.UR, Griff.U -> 1f - ay
            else -> 2f * minOf(ay, 1f - ay)
        }
        if (w > maxW) { w = maxW; h = w / n }
        if (h > maxH) { h = maxH; w = h * n }
        val l = when (griff) {
            Griff.OL, Griff.UL, Griff.L -> ax - w
            Griff.OR, Griff.UR, Griff.R -> ax
            else -> ax - w / 2
        }
        val t = when (griff) {
            Griff.OL, Griff.OR, Griff.O -> ay - h
            Griff.UL, Griff.UR, Griff.U -> ay
            else -> ay - h / 2
        }
        return Rect(l, t, l + w, t + h)
    }

    /**
     * Darf ein Geraetefoto bearbeitet werden? Nur JPEG (30.11.2026): Der
     * Editor auf dem Geraet schreibt JPEG zurueck (LocalPhotoEdit), und
     * das bearbeitete Bild ist das neue Original — wie auf dem Server,
     * der seit demselben Tag ebenfalls nur JPEG bearbeitet.
     */
    fun lokalBearbeitbar(dateiname: String): Boolean =
        dateiname.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "jfif")

    /** Ist [a] bis auf Rundung gleich [b]? Fuer Tests und den Verlauf. */
    fun gleich(a: Rect?, b: Rect?, eps: Float = 1e-4f): Boolean =
        if (a == null || b == null) a == b
        else abs(a.left - b.left) < eps && abs(a.top - b.top) < eps &&
            abs(a.right - b.right) < eps && abs(a.bottom - b.bottom) < eps
}

/**
 * Verlauf fuer Rueckgaengig/Wiederherstellen. Jeder abgeschlossene
 * Schritt (Knopf, losgelassener Regler, uebernommener Rahmen) ist ein
 * Eintrag; ein neuer Schritt verwirft das Wiederherstellbare.
 */
class EditVerlauf(start: EditStand = EditStand()) {
    private val zurueck = ArrayDeque<EditStand>()
    private val vor = ArrayDeque<EditStand>()
    var aktuell: EditStand = start
        private set

    val kannZurueck get() = zurueck.isNotEmpty()
    val kannVor get() = vor.isNotEmpty()

    /** Neuen Stand uebernehmen; gleicher Stand ist kein Schritt. */
    fun setze(neu: EditStand) {
        if (neu == aktuell) return
        zurueck.addLast(aktuell)
        if (zurueck.size > 50) zurueck.removeFirst()
        vor.clear()
        aktuell = neu
    }

    fun zurueck() {
        val s = zurueck.removeLastOrNull() ?: return
        vor.addLast(aktuell)
        aktuell = s
    }

    fun vor() {
        val s = vor.removeLastOrNull() ?: return
        zurueck.addLast(aktuell)
        aktuell = s
    }
}
