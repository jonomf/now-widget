package com.jono.nowwidget

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import com.jono.nowwidget.core.Cell
import com.jono.nowwidget.core.Garden
import com.jono.nowwidget.core.Phase
import com.jono.nowwidget.core.PlantState
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** The garden's drawing: a cell per person (widget, panel) and the full plants (the garden view). */
object GardenArt {
    const val BG = 0xFF16281C.toInt()
    const val LAWN = 0xFF2F5D3A.toInt()
    const val SOIL = 0xFF6B4A2F.toInt()
    const val GOLD = 0xFFF2B134.toInt()
    const val LIGHT = 0xFFF3F7EF.toInt()
    const val DARK = 0xFF1D2A20.toInt()

    fun color(c: Cell): Int = when (c) {
        Cell.BLOOM -> GOLD
        Cell.WILT -> 0xFFE07A3F.toInt()
        Cell.DORMANT -> 0xFF5E5044.toInt()
        Cell.THIRSTY -> 0xFFC9B071.toInt()
        Cell.PLAN -> LAWN
        Cell.REST -> 0xFF9CC0D6.toInt()
        Cell.BUD -> 0xFF8CC26F.toInt()
        Cell.GROW -> 0xFF3F7A4C.toInt()
    }

    /** Light writing on this cell's colour. */
    fun dark(c: Cell): Boolean = c == Cell.DORMANT || c == Cell.PLAN || c == Cell.GROW

    fun ink(c: Cell): Int = if (dark(c)) LIGHT else DARK

    fun label(c: Cell): String = when (c) {
        Cell.BLOOM -> "Ready to pick"
        Cell.WILT -> "Past bloom"
        Cell.DORMANT -> "Dormant"
        Cell.THIRSTY -> "Thirsty"
        Cell.PLAN -> "Hang planned"
        Cell.REST -> "Resting"
        Cell.BUD -> "Budding"
        Cell.GROW -> "Growing"
    }

    /** hsl(h, s%, l%) as a colour. */
    fun hsl(h: Int, s: Float, l: Float, a: Int = 255): Int {
        val c = (1 - kotlin.math.abs(2 * l - 1)) * s
        val hp = (h % 360) / 60f
        val x = c * (1 - kotlin.math.abs(hp % 2 - 1))
        val (r, g, b) = when (hp.toInt()) {
            0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
        }
        val m = l - c / 2
        return Color.argb(a, ((r + m) * 255).toInt(), ((g + m) * 255).toInt(), ((b + m) * 255).toInt())
    }

    fun petal(hue: Int): Int = hsl(hue, 0.72f, 0.66f)

    private fun stroke(color: Int, w: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = w; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; this.color = color
    }

    private fun fill(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }

    // --- The small symbol: a 24-unit drawing, as in the prototype ---

    /** The cell's symbol in a [size]-pixel square centred on ([cx], [cy]). */
    fun glyph(c: Canvas, cell: Cell, hue: Int, cx: Float, cy: Float, size: Float) {
        val ink = ink(cell)
        val st = stroke(ink, 2f)
        val pet = fill(petal(hue))
        val line = stroke(ink, 0.8f)
        c.save()
        c.translate(cx - size / 2, cy - size / 2)
        c.scale(size / 24f, size / 24f)
        fun p(b: Path.() -> Unit) = Path().apply(b)
        fun flower(fx: Float, fy: Float, r: Float, n: Int) {
            for (i in 0 until n) {
                val a = i.toDouble() / n * Math.PI * 2
                val x = fx + (sin(a) * r).toFloat()
                val y = fy - (cos(a) * r).toFloat()
                c.drawCircle(x, y, r * .75f, pet)
                c.drawCircle(x, y, r * .75f, line)
            }
            c.drawCircle(fx, fy, r * .6f, fill(0xFFFFF6D8.toInt()))
            c.drawCircle(fx, fy, r * .6f, line)
        }
        when (cell) {
            Cell.GROW -> c.drawPath(p { moveTo(12f, 21f); lineTo(12f, 12f); moveTo(12f, 14f); quadTo(7f, 13f, 6f, 8f); moveTo(12f, 13f); quadTo(17f, 12f, 18f, 7f) }, st)
            Cell.THIRSTY -> c.drawPath(p { moveTo(12f, 21f); lineTo(12f, 13f); quadTo(11f, 10f, 7f, 10f); moveTo(12f, 15f); quadTo(14f, 12f, 18f, 13f) }, st)
            Cell.BUD -> {
                c.drawLine(12f, 21f, 12f, 11f, st)
                val bud = p { moveTo(12f, 3f); quadTo(16f, 8f, 12f, 11f); quadTo(8f, 8f, 12f, 3f); close() }
                c.drawPath(bud, pet)
                c.drawPath(bud, stroke(ink, 1f))
            }
            Cell.BLOOM -> {
                c.drawLine(12f, 22f, 12f, 13f, st)
                flower(12f, 9f, 3.6f, 5)
            }
            Cell.WILT -> {
                c.drawPath(p { moveTo(10f, 22f); quadTo(12f, 12f, 17f, 13f) }, st)
                flower(17f, 15.5f, 2.6f, 3)
            }
            Cell.DORMANT -> c.drawPath(p { moveTo(12f, 21f); lineTo(12f, 14f); moveTo(12f, 16f); lineTo(8f, 12f); moveTo(12f, 15f); lineTo(15f, 11f) }, st)
            Cell.REST -> {
                val dome = p { moveTo(5f, 21f); lineTo(5f, 12f); quadTo(5f, 4f, 12f, 4f); quadTo(19f, 4f, 19f, 12f); lineTo(19f, 21f); close() }
                c.drawPath(dome, fill(0x59FFFFFF))
                c.drawPath(dome, st)
                c.drawPath(p { moveTo(12f, 20f); lineTo(12f, 14f); moveTo(12f, 15f); quadTo(9f, 14f, 9f, 12f); moveTo(12f, 15f); quadTo(15f, 14f, 15f, 12f) }, st)
            }
            Cell.PLAN -> {
                c.drawLine(9f, 22f, 9f, 4f, st)
                c.drawPath(p { moveTo(9f, 4f); lineTo(18f, 7.5f); lineTo(9f, 11f); close() }, fill(GOLD))
                c.drawPath(p { moveTo(14f, 22f); lineTo(14f, 17f); quadTo(12f, 16f, 11f, 14f); moveTo(14f, 18f); quadTo(16f, 17f, 17f, 15f) }, st)
            }
        }
        c.restore()
    }

    // --- The widget: one cell per person ---

    private class Fit(val cols: Int, val rows: Int, val z: Float)

    private fun fit(n: Int, w: Float, h: Float, gap: Float): Fit {
        var best = Fit(1, n, 0f)
        for (c in 1..n) {
            val r = ceil(n / c.toFloat()).toInt()
            val z = min((w - (c - 1) * gap) / c, (h - (r - 1) * gap) / r)
            if (z > best.z) best = Fit(c, r, z)
        }
        return best
    }

    /**
     * The whole widget at [w]×[h] pixels ([d]: pixels per dp): a summary line (from 2×1 up) over a grid
     * of cells that use all the room. The smallest cells are dots; then the symbol; then initials; then
     * the name and a few words. Nobody in the garden yet: an invitation to add people.
     */
    fun widget(c: Canvas, w: Float, h: Float, d: Float, people: List<GardenData.Person>) {
        val pad = 8 * d
        val bg = RectF(0f, 0f, w, h)
        c.drawRoundRect(bg, 20 * d, 20 * d, fill(BG))
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = LIGHT; textSize = 13 * d; typeface = Typeface.DEFAULT_BOLD }
        if (people.isEmpty()) {
            val s = min(w, h) * 0.45f
            glyph(c, Cell.GROW, 120, w / 2, h / 2 - (if (h > 90 * d) 10 * d else 0f), s)
            if (h > 90 * d) {
                val t = TextUtils.ellipsize("Tap to plant people", text, w - 2 * pad, TextUtils.TruncateAt.END).toString()
                c.drawText(t, (w - text.measureText(t)) / 2, h - pad - 2 * d, text)
            }
            return
        }
        val head = w > 120 * d && h > 50 * d || w > 160 * d
        val hh = if (head) 20 * d else 0f
        if (head) {
            val sum = Garden.summary(people.map { it.state }, compact = w < 260 * d)
            val t = TextUtils.ellipsize(sum, text, w - 2 * pad, TextUtils.TruncateAt.END).toString()
            c.drawText(t, pad + 2 * d, pad + 13 * d, text)
        }
        val gap = 4 * d
        val aw = w - 2 * pad
        val ah = h - 2 * pad - hh
        val f = fit(people.size, aw, ah, gap)
        val zdp = f.z / d
        val tier = when { zdp < 26 -> 0; zdp < 50 -> 1; zdp < 74 -> 2; else -> 3 }
        val cw = if (tier == 0) f.z else (aw - (f.cols - 1) * gap) / f.cols
        val ch = if (tier == 0) f.z else min((ah - (f.rows - 1) * gap) / f.rows, cw * 1.4f)
        val gridW = f.cols * cw + (f.cols - 1) * gap
        val gridH = f.rows * ch + (f.rows - 1) * gap
        val x0 = pad + (aw - gridW) / 2
        val y0 = pad + hh + (ah - gridH) / 2
        val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * d; typeface = Typeface.DEFAULT_BOLD }
        val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * d }
        people.forEachIndexed { i, p ->
            val cell = Garden.cell(p.state)
            val x = x0 + (i % f.cols) * (cw + gap)
            val y = y0 + (i / f.cols) * (ch + gap)
            val r = RectF(x, y, x + cw, y + ch)
            if (tier == 0) {
                c.drawCircle(r.centerX(), r.centerY(), cw / 2, fill(color(cell)))
                if (cell == Cell.PLAN) c.drawCircle(r.centerX(), r.centerY(), cw / 2 - d, stroke(GOLD, 2 * d))
                return@forEachIndexed
            }
            val rad = min(cw, ch) * 0.3f
            c.drawRoundRect(r, rad, rad, fill(color(cell)))
            if (cell == Cell.PLAN) c.drawRoundRect(RectF(r.left + d, r.top + d, r.right - d, r.bottom - d), rad, rad, stroke(GOLD, 2 * d))
            val lines = when (tier) { 1 -> 0; 2 -> 1; else -> 2 }
            val textH = lines * 13 * d
            val gs = min(cw * 0.62f, ch - textH - 6 * d).coerceAtLeast(cw * 0.3f)
            val gy = r.top + (ch - textH - gs) / 2 + gs / 2
            glyph(c, cell, p.hue, r.centerX(), gy, gs)
            val ink = ink(cell)
            if (lines >= 1) {
                name.color = ink
                val label = if (tier == 2) p.link.title.take(2) else p.link.title
                val t = TextUtils.ellipsize(label, name, cw - 4 * d, TextUtils.TruncateAt.END).toString()
                c.drawText(t, r.centerX() - name.measureText(t) / 2, gy + gs / 2 + 12 * d, name)
            }
            if (lines >= 2) {
                small.color = ink
                val t = TextUtils.ellipsize(Garden.short(p.state), small, cw - 4 * d, TextUtils.TruncateAt.END).toString()
                c.drawText(t, r.centerX() - small.measureText(t) / 2, gy + gs / 2 + 25 * d, small)
            }
        }
    }

    // --- The full garden: one plant (a port of the prototype's drawing) ---

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun leaf(dry: Float): Int = hsl(lerp(118f, 42f, dry).toInt(), lerp(.42f, .38f, dry), lerp(.38f, .48f, dry))

    /**
     * A plant standing on the ground at ([x], [y]); [k] pixels per unit (about a dp). [side] (±1) is
     * the way it leans when it droops, alternating along a row.
     */
    fun plant(c: Canvas, x: Float, y: Float, k: Float, s: PlantState, hue: Int, side: Int) {
        val z = s.size.toFloat() * k
        val dormant = s.phase == Phase.DORMANT
        val dry = if (dormant) 1f else ((s.w.toFloat() - 1) / 1.5f).coerceIn(0f, 1f)
        val g = s.r.toFloat().coerceIn(0f, 1f)
        val h = (if (dormant) 22f else 22f + 64f * g) * z
        val pw = s.pw.toFloat()
        val leanDeg = side * ((s.w.toFloat() - 1).coerceIn(0f, 1.5f) * 16f + if (s.phase == Phase.WILT) 8f * pw else 0f)
        val lean = Math.toRadians(leanDeg.toDouble())
        val tx = (sin(lean) * h).toFloat()
        val ty = (-cos(lean) * h).toFloat()
        val cy = -h * 0.6f
        c.save()
        c.translate(x, y)
        val wet = (1 - s.w.toFloat()).coerceIn(0f, 1f)
        c.drawOval(RectF(-26 * z, 3 * k - 7 * z, 26 * z, 3 * k + 7 * z), fill(hsl(28, lerp(.30f, .42f, wet), lerp(.44f, .22f, wet))))
        val stemColor = if (dormant) 0xFF7A5B3A.toInt() else leaf(dry * 0.7f)
        c.drawPath(Path().apply { moveTo(0f, 0f); quadTo(0f, cy, tx, ty) }, stroke(stemColor, 3.2f * z))
        val n = if (dormant) 2 else 1 + Math.round(g * 4)
        for (i in 0 until n) {
            val t = (i + 1f) / (n + 1) * 0.85f
            val lx = t * t * tx
            val ly = 2 * (1 - t) * t * cy + t * t * ty
            val sd = if (i % 2 == 1) 1 else -1
            val len = (13 + 7 * s.size.toFloat()) * k * (if (dormant) 0.7f else 1f)
            val up = 35 - dry * 45
            val ang = (if (sd > 0) -up else 180 + up) + leanDeg
            c.save()
            c.translate(lx, ly)
            c.rotate(ang)
            c.drawPath(Path().apply { moveTo(0f, 0f); quadTo(len * .5f, -len * .32f, len, 0f); quadTo(len * .5f, len * .32f, 0f, 0f); close() },
                fill(if (dormant) 0xFF8B6A43.toInt() else leaf(dry)))
            c.restore()
        }
        val pet = if (s.phase == Phase.WILT) hsl(hue, lerp(.70f, .25f, pw), lerp(.64f, .58f, pw)) else petal(hue)
        val pr = 10 * z
        // Fallen petals on the ground.
        if (s.phase == Phase.WILT) {
            val keep = Math.round(7 * (1 - pw))
            for (i in keep until 7) {
                val fx = (side * (14 + (i * 9) % 22) - 8) * z
                val fy = -1f - (i % 2) * 2
                c.save(); c.translate(fx, fy); c.rotate(i * 37f)
                c.drawOval(RectF(-pr * .45f, -pr * .22f, pr * .45f, pr * .22f), fill(pet))
                c.restore()
            }
        }
        c.save()
        c.translate(tx, ty)
        c.rotate(leanDeg + if (s.phase == Phase.WILT) side * 70 * pw else 0f)
        when (s.phase) {
            Phase.GROW -> c.drawPath(Path().apply {
                moveTo(0f, 0f); quadTo(-6 * z, -8 * z, -10 * z, -4 * z); moveTo(0f, 0f); quadTo(6 * z, -8 * z, 10 * z, -4 * z)
            }, stroke(leaf(dry), 3 * z))
            Phase.BUD -> {
                val b = (4 + 7 * (s.r.toFloat() - 0.6f) / 0.4f) * z
                c.drawPath(Path().apply { moveTo(0f, -b * 2.2f); quadTo(b, -b, 0f, 0f); quadTo(-b, -b, 0f, -b * 2.2f); close() }, fill(pet))
                c.drawPath(Path().apply { moveTo(0f, 0f); quadTo(-b, -b * .9f, -b * .6f, -b * 1.6f); moveTo(0f, 0f); quadTo(b, -b * .9f, b * .6f, -b * 1.6f) }, stroke(leaf(dry), 2.4f * z))
            }
            Phase.BLOOM, Phase.WILT -> {
                if (s.phase == Phase.BLOOM && s.plan == null && !s.resting) {
                    c.drawCircle(0f, 0f, pr * 2.2f, stroke(GOLD, 2 * z).apply { pathEffect = DashPathEffect(floatArrayOf(3 * z, 4 * z), 0f); strokeCap = Paint.Cap.BUTT })
                }
                val keep = if (s.phase == Phase.WILT) Math.round(7 * (1 - pw)) else 7
                for (i in 0 until keep) {
                    c.save(); c.rotate(i / 7f * 360f); c.translate(0f, -pr)
                    c.drawOval(RectF(-pr * .55f, -pr * .95f, pr * .55f, pr * .95f), fill(pet))
                    c.restore()
                }
                c.drawCircle(0f, 0f, pr * .62f, fill(if (s.phase == Phase.WILT) 0xFFC79A3A.toInt() else GOLD))
            }
            Phase.DORMANT -> {}
        }
        c.restore()
        if (s.plan != null) {
            val fx = 22 * k
            val top = -56 * k
            c.drawLine(fx, 2f, fx, top, stroke(0xFF8B6A43.toInt(), 2.4f * k))
            c.drawPath(Path().apply { moveTo(fx, top); lineTo(fx + 16 * k, top + 6 * k); lineTo(fx, top + 12 * k); close() }, fill(GOLD))
        }
        if (s.resting) {
            val w = 34 * k
            val hc = maxOf(h + 26 * z, 70 * k)
            val dome = Path().apply {
                moveTo(-w, 4f); lineTo(-w, -hc * .55f); quadTo(-w, -hc, 0f, -hc); quadTo(w, -hc, w, -hc * .55f); lineTo(w, 4f); close()
            }
            c.drawPath(dome, fill(0x2EDCF0FF))
            c.drawPath(dome, stroke(0xD9EBF5FF.toInt(), 1.6f * k))
            c.drawPath(Path().apply { moveTo(-w * .6f, -hc * .6f); quadTo(-w * .55f, -hc * .85f, -w * .2f, -hc * .9f) }, stroke(0xCCFFFFFF.toInt(), 2 * k))
        }
        c.restore()
    }
}
