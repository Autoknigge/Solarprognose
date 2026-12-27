package de.autoknigge.solarprognose

import android.graphics.Paint
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

private val GridColor = Color(0xFF2B5848).copy(alpha = 0.55f)
private val AxisColor = Color(0xFF2B5848)

/** Tagesname relativ zu heute. */
fun dayName(rel: Int, date: String): String = when (rel) {
    -2 -> "Vorgestern"
    -1 -> "Gestern"
    0 -> "Heute"
    1 -> "Morgen"
    else -> Calc.weekday(date)
}

private class ChartPaints(sizeTick: Float, sizeDay: Float, ink: Color = Ink, muted: Color = Muted) {
    private fun paint(color: Color, size: Float, align: Paint.Align, bold: Boolean = false) = Paint().apply {
        isAntiAlias = true
        this.color = color.toArgb()
        textSize = size
        textAlign = align
        isFakeBoldText = bold
    }

    val tickRight = paint(muted, sizeTick, Paint.Align.RIGHT)
    val tickCenter = paint(muted, sizeTick, Paint.Align.CENTER)
    val tickLeft = paint(muted, sizeTick, Paint.Align.LEFT)
    val day = paint(ink, sizeDay, Paint.Align.CENTER)
    val dayToday = paint(ink, sizeDay, Paint.Align.CENTER, bold = true)
    val now = paint(muted, sizeTick, Paint.Align.CENTER)
    val barLabel = paint(ink, sizeDay, Paint.Align.CENTER, bold = true)
}

/** Stundenkurve der erwarteten Leistung. [count] = 48 (zwei Tage) oder alle Stunden (sieben Tage). */
@Composable
fun HourlyChart(
    f: Forecast,
    count: Int,
    nowC: Double?,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    ink: Color = Ink,
    muted: Color = Muted,
    grid: Color = GridColor,
    axis: Color = AxisColor,
    lineColor: Color = Color(0xFFFFF3C4),
    /** Kachelfarbe: dann Tag/Nacht-Hintergrund in ihrem Farbton, Goldlinie und Spitzenplakette. */
    face: Color? = null,
    /** Tag/Nacht-Hintergrund zeichnen (sonst nur Goldlinie und Plakette). */
    shade: Boolean = true,
    /** Datum (yyyy-MM-dd) -> Sonnenaufgang und -untergang in Stunden. */
    sunOf: ((String) -> Pair<Float, Float>?)? = null
) {
    val density = LocalDensity.current
    val paints = remember(density, ink, muted) { ChartPaints(with(density) { 11.sp.toPx() }, with(density) { 12.sp.toPx() }, ink, muted) }
    val n = minOf(count, f.hours.size)
    val two = n <= 48

    fun indexAt(x: Float, width: Float, ml: Float, mr: Float): Int {
        val iw = width - ml - mr
        val c = (x - ml) / iw * n
        return Math.round(c + 0.5).toInt().coerceIn(1, n - 1)
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(250.dp)
            .pointerInput(n) {
                detectTapGestures { off ->
                    onSelect(indexAt(off.x, size.width.toFloat(), 44.dp.toPx(), 8.dp.toPx()))
                }
            }
            .pointerInput(n) {
                detectHorizontalDragGestures { change, _ ->
                    onSelect(indexAt(change.position.x, size.width.toFloat(), 44.dp.toPx(), 8.dp.toPx()))
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val ml = 44.dp.toPx()
        val mr = 8.dp.toPx()
        val mt = 12.dp.toPx()
        val mb = (if (two) 46 else 42).dp.toPx()
        val iw = w - ml - mr
        val ih = h - mt - mb
        val nativeCanvas = drawContext.canvas.nativeCanvas

        var maxP = 0.0
        for (i in 1 until n) maxP = maxOf(maxP, f.hours[i].power)
        val (step, top) = Calc.niceScale(maxP, doubleArrayOf(100.0, 200.0, 250.0, 500.0, 1000.0, 2000.0, 2500.0, 5000.0, 10000.0), 4)

        fun xOf(c: Double): Float = ml + (c / n * iw).toFloat()
        fun yOf(v: Double): Float = mt + ih - (v / top * ih).toFloat()

        // Tag/Nacht-Hintergrund im Farbton der Kachel: nachts dunkler, zum Mittag heller
        if (shade && face != null && sunOf != null) {
            val night = androidx.compose.ui.graphics.lerp(face, Color.Black, 0.24f)
            val dayC = androidx.compose.ui.graphics.lerp(face, Color.White, 0.16f)
            val sunCache = HashMap<String, Pair<Float, Float>?>()
            val stepC = 0.25f
            var c = 0f
            while (c < n) {
                val k = minOf(c.toInt() + 1, f.hours.size - 1)
                val hr = f.hours[k]
                val sun = sunCache.getOrPut(hr.date) { sunOf(hr.date) }
                val tod = hr.hour + (c - c.toInt())
                var lf = 0f
                if (sun != null) {
                    val a0 = sun.first - 2f; val a1 = sun.second + 2f
                    if (tod in a0..a1) lf = Math.sin(Math.PI * (tod - a0) / (a1 - a0)).toFloat()
                }
                val t = (lf * 1.5f).coerceIn(0f, 1f)
                drawRect(androidx.compose.ui.graphics.lerp(night, dayC, t), Offset(xOf(c.toDouble()), mt), androidx.compose.ui.geometry.Size(stepC / n * iw + 1f, ih))
                c += stepC
            }
        }

        // Raster und Beschriftung der Leistungsachse
        var v = 0.0
        while (v <= top + 0.001) {
            drawLine(
                color = if (v == 0.0) axis else if (face != null) grid.copy(alpha = grid.alpha * 0.55f) else grid,
                start = Offset(ml, yOf(v)),
                end = Offset(w - mr, yOf(v)),
                strokeWidth = (if (face != null) 0.7f else 1f).dp.toPx()
            )
            nativeCanvas.drawText(Calc.fmt0(v), ml - 6.dp.toPx(), yOf(v) + 4.dp.toPx(), paints.tickRight)
            v += step
        }

        // Tage: Trennlinien und Beschriftung
        val base = mt + ih
        f.days.filter { it.start < n }.forEachIndexed { k, d ->
            if (d.start > 0) {
                drawLine(
                    color = if (face != null) axis.copy(alpha = axis.alpha * 0.5f) else axis,
                    start = Offset(xOf(d.start.toDouble()), mt),
                    end = Offset(xOf(d.start.toDouble()), base),
                    strokeWidth = (if (face != null) 0.6f else 1f).dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f))
                )
            }
            val cx = xOf((d.start + minOf(d.end, n)) / 2.0)
            val dayPaint = if (k == f.todayIndex) paints.dayToday else paints.day
            if (two) {
                for (hh in intArrayOf(6, 12, 18)) {
                    if (d.start + hh < n) {
                        nativeCanvas.drawText(hh.toString(), xOf((d.start + hh).toDouble()), base + 15.dp.toPx(), paints.tickCenter)
                    }
                }
                val name = dayName(k - f.todayIndex, d.date)
                nativeCanvas.drawText(name + " · " + Calc.weekday(d.date) + " " + Calc.dm(d.date), cx, base + 36.dp.toPx(), dayPaint)
            } else {
                nativeCanvas.drawText(if (k == f.todayIndex) "Heute" else Calc.weekday(d.date), cx, base + 17.dp.toPx(), dayPaint)
                nativeCanvas.drawText(Calc.dm(d.date), cx, base + 31.dp.toPx(), paints.tickCenter)
            }
        }

        // Kurve und Fläche
        val line = Path()
        val area = Path()
        for (i in 1 until n) {
            val x = xOf(i - 0.5)
            val y = yOf(f.hours[i].power)
            if (i == 1) {
                line.moveTo(x, y)
                area.moveTo(x, yOf(0.0))
                area.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                area.lineTo(x, y)
            }
        }
        area.lineTo(xOf(n - 1.5), yOf(0.0))
        area.close()
        drawPath(
            area,
            brush = Brush.verticalGradient(
                colors = if (face != null && face.luminance() > 0.3f) listOf(Color(0xFFA32A0C).copy(alpha = 0.92f), Color(0xFF8A2208).copy(alpha = 0.85f), Color(0xFF5E1606).copy(alpha = 0.75f))
                else if (face != null) listOf(Color(0xFFFFD36A).copy(alpha = 0.85f), Color(0xFFE5822A).copy(alpha = 0.6f), Color(0xFF7A1E0C).copy(alpha = 0.4f))
                else listOf(Gold.copy(alpha = 0.55f), Gold.copy(alpha = 0.04f)),
                startY = mt,
                endY = base
            )
        )
        if (face != null) {
            drawPath(line, color = Color(0xCC000000), style = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(line, color = Color(0xFFFFE08A), style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // Spitzenwert als Plakette
            var pi = 1
            for (i in 1 until n) if (f.hours[i].power > f.hours[pi].power) pi = i
            val pk = f.hours[pi].power
            if (pk > 0.0) {
                val txt = Calc.fmt1(pk / 1000.0) + " kW"
                val tp = Paint().apply { isAntiAlias = true; color = 0xFFFFE9A0.toInt(); textSize = 12.sp.toPx(); textAlign = Paint.Align.CENTER; isFakeBoldText = true }
                val tw = tp.measureText(txt)
                val cx = xOf(pi - 0.5).coerceIn(ml + tw / 2 + 8.dp.toPx(), w - mr - tw / 2 - 8.dp.toPx())
                val cy = maxOf(yOf(pk) - 14.dp.toPx(), mt + 12.dp.toPx())
                val tl0 = Offset(cx - tw / 2 - 7.dp.toPx(), cy - 14.dp.toPx())
                val sz = androidx.compose.ui.geometry.Size(tw + 14.dp.toPx(), 22.dp.toPx())
                drawRoundRect(Color(0xE6140F04), tl0, sz, androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()))
                drawRoundRect(Color(0xFFE6C464), tl0, sz, androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()), style = Stroke(1.2.dp.toPx()))
                nativeCanvas.drawText(txt, cx, cy + 2.dp.toPx(), tp)
            }
        } else
        drawPath(line, color = lineColor, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Jetzt-Markierung
        if (nowC != null && nowC > 0 && nowC < n) {
            val x = xOf(nowC)
            drawLine(
                color = muted,
                start = Offset(x, mt),
                end = Offset(x, base),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 9f))
            )
            nativeCanvas.drawText("jetzt", x, mt - 2.dp.toPx(), paints.now)
            if (face != null) { drawCircle(Color(0xFF140F04), 5.dp.toPx(), Offset(x, mt)); drawCircle(Color(0xFFFFD36A), 3.5.dp.toPx(), Offset(x, mt)) }
        }

        // Auswahl
        if (selected != null && selected in 1 until n) {
            val x = xOf(selected - 0.5)
            val y = yOf(f.hours[selected].power)
            drawLine(color = ink.copy(alpha = 0.7f), start = Offset(x, mt), end = Offset(x, base), strokeWidth = 1.dp.toPx())
            drawCircle(color = Forest, radius = 7.dp.toPx(), center = Offset(x, y))
            drawCircle(color = GoldSoft, radius = 5.dp.toPx(), center = Offset(x, y))
        }
    }
}

/** Balken mit dem Tagesertrag in kWh. */
@Composable
fun DailyChart(
    f: Forecast,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    ink: Color = Ink,
    muted: Color = Muted
) {
    val density = LocalDensity.current
    val paints = remember(density, ink, muted) { ChartPaints(with(density) { 11.sp.toPx() }, with(density) { 12.sp.toPx() }, ink, muted) }
    val days = f.days

    fun dayAt(x: Float, width: Float, m: Float): Int {
        val band = (width - 2 * m) / days.size
        return ((x - m) / band).toInt().coerceIn(0, days.size - 1)
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(210.dp)
            .pointerInput(days.size) {
                detectTapGestures { off -> onSelect(dayAt(off.x, size.width.toFloat(), 8.dp.toPx())) }
            }
            .pointerInput(days.size) {
                detectHorizontalDragGestures { change, _ -> onSelect(dayAt(change.position.x, size.width.toFloat(), 8.dp.toPx())) }
            }
    ) {
        val w = size.width
        val h = size.height
        val m = 8.dp.toPx()
        val mt = 26.dp.toPx()
        val mb = 42.dp.toPx()
        val ih = h - mt - mb
        val band = (w - 2 * m) / days.size
        val bw = minOf(46.dp.toPx(), band * 0.62f)
        val base = mt + ih
        val maxK = maxOf(1.0, days.maxOfOrNull { it.kwh } ?: 1.0)
        val nativeCanvas = drawContext.canvas.nativeCanvas

        drawLine(color = AxisColor, start = Offset(m, base), end = Offset(w - m, base), strokeWidth = 1.dp.toPx())

        days.forEachIndexed { k, d ->
            val cx = m + band * (k + 0.5f)
            val x = cx - bw / 2
            val y = base - (d.kwh / (maxK * 1.12) * ih).toFloat()
            val bh = base - y
            if (bh > 0.5f) {
                val r = minOf(4.dp.toPx(), bh / 2)
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = x, top = y, right = x + bw, bottom = base,
                            topLeftCornerRadius = CornerRadius(r),
                            topRightCornerRadius = CornerRadius(r),
                            bottomRightCornerRadius = CornerRadius.Zero,
                            bottomLeftCornerRadius = CornerRadius.Zero
                        )
                    )
                }
                val ti = f.todayIndex
                val barColor = when {
                    k == ti -> TileToday
                    k < ti -> TileTomorrow
                    else -> {
                        val cnt = days.size - ti - 1
                        val t = if (cnt <= 1) 1f else (k - ti - 1).toFloat() / (cnt - 1)
                        androidx.compose.ui.graphics.lerp(GoldDark, GoldLight, t)
                    }
                }
                bar3d(path, if (selected == null || selected == k) barColor else barColor.copy(alpha = 0.55f), x, y, x + bw, base)
            }
            nativeCanvas.drawText(Calc.fmt1(d.kwh), cx, minOf(y, base - 2.dp.toPx()) - 6.dp.toPx(), paints.barLabel)
            nativeCanvas.drawText(if (k == f.todayIndex) "Heute" else Calc.weekday(d.date), cx, base + 17.dp.toPx(), if (k == f.todayIndex) paints.dayToday else paints.day)
            nativeCanvas.drawText(Calc.dm(d.date), cx, base + 31.dp.toPx(), paints.tickCenter)
        }
    }
}


private val MONTHS = arrayOf("Jan", "Feb", "Mär", "Apr", "Mai", "Jun", "Jul", "Aug", "Sep", "Okt", "Nov", "Dez")

/** Senkrechtes Balkendiagramm der Monatserträge. Der aktuelle Monat ist orange, die anderen laufen von dunklem zu hellem Gold. */
@Composable
fun MonthChart(
    values: List<Double>,
    currentMonth: Int,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    marks: List<Double>? = null
) {
    val density = LocalDensity.current
    val paints = remember(density) { ChartPaints(with(density) { 10.sp.toPx() }, with(density) { 10.5.sp.toPx() }) }
    val n = values.size
    val whitePaint = remember(density) {
        android.graphics.Paint().apply { isAntiAlias = true; color = 0xFFFFFFFF.toInt(); textSize = with(density) { 9.5.sp.toPx() }; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true }
    }
    val redPaint = remember(density) {
        android.graphics.Paint().apply { isAntiAlias = true; color = 0xFFB00020.toInt(); textSize = with(density) { 9.5.sp.toPx() }; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true }
    }
    val orangePaint = remember(density) {
        android.graphics.Paint().apply { isAntiAlias = true; color = 0xFFFF9A2E.toInt(); textSize = with(density) { 10.5.sp.toPx() }; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true }
    }

    fun monthAt(x: Float, width: Float, m: Float): Int {
        val band = (width - 2 * m) / n
        return ((x - m) / band).toInt().coerceIn(0, n - 1)
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .height(208.dp)
            .pointerInput(n) {
                detectTapGestures { off -> onSelect(monthAt(off.x, size.width.toFloat(), 4.dp.toPx())) }
            }
            .pointerInput(n) {
                detectHorizontalDragGestures { change, _ -> onSelect(monthAt(change.position.x, size.width.toFloat(), 4.dp.toPx())) }
            }
    ) {
        val w = size.width
        val h = size.height
        val m = 4.dp.toPx()
        val mt = 30.dp.toPx()
        val mb = 22.dp.toPx()
        val ih = h - mt - mb
        val band = (w - 2 * m) / n
        val bw = band * 0.72f
        val base = mt + ih
        val maxV = maxOf(1.0, values.maxOrNull() ?: 1.0, marks?.take(currentMonth + 1)?.maxOrNull() ?: 0.0)
        val nativeCanvas = drawContext.canvas.nativeCanvas

        // Zahlen bis 4 Stellen (unter 10.000 kWh je Monat, ca. bis 70 kWp) passen in eine Zeile, sonst versetzt
        val stagger = maxV >= 10000.0
        drawLine(color = AxisColor, start = Offset(m, base), end = Offset(w - m, base), strokeWidth = 1.dp.toPx())

        var prevTy: Float? = null
        values.forEachIndexed { k, v ->
            val cx = m + band * (k + 0.5f)
            val x = cx - bw / 2
            val mk = marks?.getOrNull(k)?.takeIf { k <= currentMonth }
            val y = base - (v / (maxV * 1.12) * ih).toFloat()
            val bh = base - y
            val c0 = if (k == currentMonth) TodayOrange else Color(0xFF6CC57F)
            val c = if (selected == null || selected == k) c0 else c0.copy(alpha = 0.55f)
            if (bh > 0.5f) {
                val r = minOf(3.dp.toPx(), bh / 2)
                val path = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = x, top = y, right = x + bw, bottom = base,
                            topLeftCornerRadius = CornerRadius(r),
                            topRightCornerRadius = CornerRadius(r),
                            bottomRightCornerRadius = CornerRadius.Zero,
                            bottomLeftCornerRadius = CornerRadius.Zero
                        )
                    )
                }
                bar3d(path, c, x, y, x + bw, base)
            }
            // Prognosewert rot (im aktuellen Monat weiß auf Orange), alle auf gleicher Höhe unten im Balken
            nativeCanvas.drawText(String.format(Locale.GERMANY, "%.0f", v), cx, base - 5.dp.toPx() - (if (stagger && k % 2 == 1) 13.dp.toPx() else 0f), whitePaint)
            // Strich: Stand der Erzeugung (schwarz innerhalb der Prognose, orange darüber), Zahl in Orange oben
            if (mk != null) {
                val ym = base - (mk / (maxV * 1.12) * ih).toFloat()
                val col = if (mk <= v) Color.Black else Color(0xFFFF9A2E)
                drawLine(col, Offset(x - 2.dp.toPx(), ym), Offset(x + bw + 2.dp.toPx(), ym), strokeWidth = 1.5.dp.toPx())
                // direkt über dem Strich; nur wenn die Zahl des Vormonats zu nah liegt, eine oder zwei Zeilen höher (nie in den Balken)
                val line = 13.dp.toPx()
                val natural = minOf(y, ym) - 5.dp.toPx()
                var ty = natural
                val pv = prevTy
                if (pv != null) {
                    for (st in 0..3) {
                        ty = natural - st * line
                        if (Math.abs(ty - pv) >= line) break
                    }
                }
                prevTy = ty
                if (natural - ty > 1f) drawLine(Color(0xAAFF9A2E), Offset(cx, ty + 3.dp.toPx()), Offset(cx, natural + 3.dp.toPx()), strokeWidth = 1.dp.toPx())
                nativeCanvas.drawText(String.format(Locale.GERMANY, "%.0f", mk), cx, ty, orangePaint)
            }
            nativeCanvas.drawText(MONTHS[k], cx, base + 15.dp.toPx(), if (k == currentMonth) paints.dayToday else paints.tickCenter)
        }
    }
}

/** Balken mit dezenter 3D-Wirkung: weicher Schatten, leichter Verlauf (oben heller, unten dunkler), helle Kante links und oben. */
fun DrawScope.bar3d(path: Path, color: Color, left: Float, top: Float, right: Float, bottom: Float, soft: Boolean = false) {
    val a = color.alpha
    val base = color.copy(alpha = 1f)
    // soft: schmale Balken (Börsenpreis) bleiben scharf, nur ein ganz leichter Verlauf
    val hi = androidx.compose.ui.graphics.lerp(base, Color.White, if (soft) 0.10f else 0.22f).copy(alpha = a)
    val lo = androidx.compose.ui.graphics.lerp(base, Color.Black, if (soft) 0.10f else 0.24f).copy(alpha = a)
    if (!soft) translate(1.5.dp.toPx(), 1.5.dp.toPx()) { drawPath(path, color = Color.Black.copy(alpha = 0.22f * a)) }
    drawPath(path, brush = Brush.verticalGradient(listOf(hi, color, lo), startY = top, endY = bottom))
    val edge = 1.5.dp.toPx()
    if (!soft && right - left > edge * 3 && bottom - top > edge * 3) {
        drawRect(Color.White.copy(alpha = 0.28f * a), Offset(left, top + edge), Size(edge, bottom - top - edge))
        drawRect(Color.White.copy(alpha = 0.22f * a), Offset(left + edge, top), Size(right - left - 2 * edge, edge * 0.8f))
    }
}

/** Börsenpreis je Stunde (ct/kWh): zwei Tage zurück bis so weit voraus wie veröffentlicht, seitlich wischbar, Start bei heute 0 Uhr. Günstig grün, teuer orange, aktuelle Stunde mit Rahmen. */
@Composable
fun PriceChart(
    prices: List<PriceHour>,
    nowSec: Long,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier
,
    ink: Color = Ink,
    muted: Color = Muted,
    grid: Color = GridColor,
    axis: Color = AxisColor,
    barLow: Color = Color(0xFF6FCF97),
    barHigh: Color = TodayOrange,
    scaleMax: Double? = null,
    scaleMin: Double? = null) {
    val density = LocalDensity.current
    val paints = remember(density, ink, muted) { ChartPaints(with(density) { 10.sp.toPx() }, with(density) { 11.sp.toPx() }, ink, muted) }
    val zone = remember { ZoneId.of("Europe/Berlin") }
    val n = prices.size
    val colW = 10.dp
    val chartH = 210.dp
    val scroll = androidx.compose.foundation.rememberScrollState()
    val today = LocalDate.now(zone)
    val todayIdx = remember(prices.firstOrNull()?.start, n) {
        val dayStart = today.atStartOfDay(zone).toEpochSecond()
        prices.indexOfFirst { it.start >= dayStart }.coerceAtLeast(0)
    }
    // Start immer bei „heute 0 Uhr“ (einmal je Datensatz, ohne bei jeder Aktualisierung zurückzuspringen)
    androidx.compose.runtime.LaunchedEffect(prices.firstOrNull()?.start) {
        scroll.scrollTo(with(density) { (colW * todayIdx).roundToPx() })
    }
    val vals = prices.map { it.ct }
    val lo = vals.minOrNull() ?: 0.0
    val hi = vals.maxOrNull() ?: 1.0
    val maxV = maxOf(1.0, hi, scaleMax ?: 0.0)
    val minV = minOf(0.0, lo, scaleMin ?: 0.0)
    var step = 1.0
    for (st in doubleArrayOf(1.0, 2.0, 5.0, 10.0, 20.0, 25.0, 50.0)) {
        step = st
        if ((maxV - minV) / st <= 5) break
    }
    // Bei großen Schritten darf der höchste Balken die oberste Linie leicht überragen (bis ca. 10 ct), statt die Skala weit aufzuspannen
    val top = Math.ceil(maxV / step - (if (step >= 10.0) 0.4 else 0.0)) * step
    val bot = Math.floor(minV / step) * step
    val mt = 16.dp
    val mb = 36.dp

    androidx.compose.foundation.layout.Row(modifier.fillMaxWidth()) {
        // feste Preisachse links
        Canvas(Modifier.size(width = 34.dp, height = chartH)) {
            val ih = size.height - mt.toPx() - mb.toPx()
            val nc = drawContext.canvas.nativeCanvas
            var g = bot
            while (g <= top + 0.001) {
                val y = mt.toPx() + ((top - g) / (top - bot) * ih).toFloat()
                nc.drawText(Calc.fmt0(g), size.width - 5.dp.toPx(), y + 4.dp.toPx(), paints.tickRight)
                g += step
            }
        }
        androidx.compose.foundation.layout.Box(Modifier.weight(1f).horizontalScroll(scroll)) {
            Canvas(
                Modifier.size(width = colW * n, height = chartH)
                    .pointerInput(n) {
                        detectTapGestures { off -> onSelect((off.x / colW.toPx()).toInt().coerceIn(0, n - 1)) }
                    }
            ) {
                val w = size.width
                val h = size.height
                val ih = h - mt.toPx() - mb.toPx()
                val band = colW.toPx()
                val bw = band * 0.8f
                val gap = (band - bw) / 2
                val base = h - mb.toPx()
                val nativeCanvas = drawContext.canvas.nativeCanvas
                fun yOf(v: Double): Float = mt.toPx() + ((top - v) / (top - bot) * ih).toFloat()
                var g = bot
                while (g <= top + 0.001) {
                    drawLine(
                        color = if (Math.abs(g) < 1e-9) axis else grid,
                        start = Offset(0f, yOf(g)), end = Offset(w, yOf(g)), strokeWidth = 1.dp.toPx()
                    )
                    g += step
                }
                val span = maxOf(hi - lo, 0.001)
                val zeroY = yOf(0.0)
                prices.forEachIndexed { i, p ->
                    val x = band * i + gap
                    val y = yOf(p.ct)
                    val t = ((p.ct - lo) / span).toFloat()
                    val c0 = androidx.compose.ui.graphics.lerp(barLow, barHigh, t)
                    val c = if (selected == null || selected == i) c0 else c0.copy(alpha = 0.55f)
                    val topY = minOf(y, zeroY)
                    val hh = maxOf(Math.abs(zeroY - y), 1f)
                    val rp = Path().apply { addRect(androidx.compose.ui.geometry.Rect(x, topY, x + bw, topY + hh)) }
                    bar3d(rp, c, x, topY, x + bw, topY + hh, soft = true)
                    if (nowSec >= p.start && nowSec < p.start + 3600) {
                        drawRect(color = ink, topLeft = Offset(x - 1f, topY - 1f), size = Size(bw + 2f, hh + 2f), style = Stroke(width = 1.5.dp.toPx()))
                        // Schlanker Pfeil über der aktuellen Stunde, Spitze zeigt auf den Balken
                        val ax = x + bw / 2
                        val tipY = topY - 3.dp.toPx()
                        val headH = 7.dp.toPx()
                        val headW = 4.dp.toPx()
                        val startY = maxOf(tipY - 15.dp.toPx(), 1.dp.toPx())
                        drawLine(color = ink, start = Offset(ax, startY), end = Offset(ax, tipY - headH + 1f), strokeWidth = 1.5.dp.toPx())
                        val head = androidx.compose.ui.graphics.Path().apply {
                            moveTo(ax, tipY); lineTo(ax - headW, tipY - headH); lineTo(ax + headW, tipY - headH); close()
                        }
                        drawPath(head, color = ink)
                    }
                    val z = Instant.ofEpochSecond(p.start).atZone(zone)
                    if (z.hour % 6 == 0) nativeCanvas.drawText(z.hour.toString(), x + bw / 2, base + 14.dp.toPx(), paints.tickCenter)
                    if (z.hour == 0 && i > 0) {
                        drawLine(
                            color = axis, start = Offset(x - gap, mt.toPx()), end = Offset(x - gap, base),
                            strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f))
                        )
                    }
                }
                fun dateAt(i: Int): LocalDate = Instant.ofEpochSecond(prices[i].start).atZone(zone).toLocalDate()
                var i = 0
                while (i < n) {
                    val d = dateAt(i)
                    var j = i
                    while (j < n && dateAt(j) == d) j++
                    val cx = band * (i + j) / 2f
                    val label = when (d) {
                        today -> "Heute"
                        today.plusDays(1) -> "Morgen"
                        today.minusDays(1) -> "Gestern"
                        today.minusDays(2) -> "Vorgestern"
                        else -> Calc.weekday(d.toString()) + " " + Calc.dm(d.toString())
                    }
                    nativeCanvas.drawText(label, cx, base + 30.dp.toPx(), if (d == today) paints.dayToday else paints.day)
                    i = j
                }
            }
        }
    }
}


/** Temperatur (Linie, linke Achse) und Bewölkung (Fläche, rechte Achse) pro Stunde. Gleiche Zeitachse wie [HourlyChart]. */
@Composable
fun WeatherChart(
    f: Forecast,
    count: Int,
    nowC: Double?,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    ink: Color = Ink,
    muted: Color = Muted,
    grid: Color = GridColor,
    axis: Color = AxisColor,
    tempColor: Color = TempColor,
    cloudColor: Color = CloudColor
) {
    val density = LocalDensity.current
    val paints = remember(density, ink, muted) { ChartPaints(with(density) { 11.sp.toPx() }, with(density) { 12.sp.toPx() }, ink, muted) }
    val n = minOf(count, f.hours.size)
    val two = n <= 48

    fun indexAt(x: Float, width: Float, ml: Float, mr: Float): Int {
        val iw = width - ml - mr
        val c = (x - ml) / iw * n
        return Math.round(c + 0.5).toInt().coerceIn(1, maxOf(1, n - 1))
    }

    Canvas(
        modifier
            .fillMaxWidth()
            .layout { measurable, c ->
                // 8 dp über den linken Kartenrand hinaus, damit die Grafik mehr Platz bekommt
                val extra = 8.dp.roundToPx()
                val pl = measurable.measure(c.copy(minWidth = c.maxWidth + extra, maxWidth = c.maxWidth + extra))
                layout(c.maxWidth, pl.height) { pl.place(-extra, 0) }
            }
            .height(230.dp)
            .pointerInput(n) {
                detectTapGestures { off -> onSelect(indexAt(off.x, size.width.toFloat(), 30.dp.toPx(), 34.dp.toPx())) }
            }
            .pointerInput(n) {
                detectHorizontalDragGestures { change, _ ->
                    onSelect(indexAt(change.position.x, size.width.toFloat(), 30.dp.toPx(), 34.dp.toPx()))
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val ml = 30.dp.toPx()
        val mr = 34.dp.toPx()
        val mt = 12.dp.toPx()
        val mb = (if (two) 46 else 42).dp.toPx()
        val iw = w - ml - mr
        val ih = h - mt - mb
        val base = mt + ih
        val nativeCanvas = drawContext.canvas.nativeCanvas

        var tMin = Double.MAX_VALUE
        var tMax = -Double.MAX_VALUE
        for (i in 1 until n) {
            tMin = minOf(tMin, f.hours[i].temp)
            tMax = maxOf(tMax, f.hours[i].temp)
        }
        if (tMin > tMax) {
            tMin = 0.0
            tMax = 1.0
        }
        var step = 1.0
        for (s in doubleArrayOf(1.0, 2.0, 5.0, 10.0, 20.0)) {
            step = s
            if ((tMax - tMin) / s <= 5) break
        }
        val lo = Math.floor(tMin / step) * step
        var hi = Math.ceil(tMax / step) * step
        if (hi <= lo) hi = lo + step

        fun xOf(c: Double): Float = ml + (c / n * iw).toFloat()
        fun yT(v: Double): Float = mt + ih - ((v - lo) / (hi - lo) * ih).toFloat()
        fun yC(v: Double): Float = mt + ih - (v.coerceIn(0.0, 100.0) / 100.0 * ih).toFloat()

        // Raster und linke Achse (Temperatur)
        var g = lo
        while (g <= hi + 0.001) {
            drawLine(
                color = if (Math.abs(g) < 1e-9) axis else grid,
                start = Offset(ml, yT(g)),
                end = Offset(w - mr, yT(g)),
                strokeWidth = 1.dp.toPx()
            )
            nativeCanvas.drawText(Calc.fmt0(g), ml - 6.dp.toPx(), yT(g) + 4.dp.toPx(), paints.tickRight)
            g += step
        }
        // rechte Achse (Bewölkung)
        for (p in intArrayOf(0, 50, 100)) {
            nativeCanvas.drawText("$p %", w - mr + 6.dp.toPx(), yC(p.toDouble()) + 4.dp.toPx(), paints.tickLeft)
        }

        // Tage: Trennlinien und Beschriftung
        f.days.filter { it.start < n }.forEachIndexed { k, d ->
            if (d.start > 0) {
                drawLine(
                    color = axis,
                    start = Offset(xOf(d.start.toDouble()), mt),
                    end = Offset(xOf(d.start.toDouble()), base),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f))
                )
            }
            val cx = xOf((d.start + minOf(d.end, n)) / 2.0)
            val dayPaint = if (k == f.todayIndex) paints.dayToday else paints.day
            if (two) {
                for (hh in intArrayOf(6, 12, 18)) {
                    if (d.start + hh < n) {
                        nativeCanvas.drawText(hh.toString(), xOf((d.start + hh).toDouble()), base + 15.dp.toPx(), paints.tickCenter)
                    }
                }
                val name = dayName(k - f.todayIndex, d.date)
                nativeCanvas.drawText(name + " · " + Calc.weekday(d.date) + " " + Calc.dm(d.date), cx, base + 36.dp.toPx(), dayPaint)
            } else {
                nativeCanvas.drawText(if (k == f.todayIndex) "Heute" else Calc.weekday(d.date), cx, base + 17.dp.toPx(), dayPaint)
                nativeCanvas.drawText(Calc.dm(d.date), cx, base + 31.dp.toPx(), paints.tickCenter)
            }
        }

        // Bewölkung als Fläche mit Linie
        val cLine = Path()
        val cArea = Path()
        for (i in 1 until n) {
            val x = xOf(i - 0.5)
            val y = yC(f.hours[i].cloud)
            if (i == 1) {
                cLine.moveTo(x, y)
                cArea.moveTo(x, base)
                cArea.lineTo(x, y)
            } else {
                cLine.lineTo(x, y)
                cArea.lineTo(x, y)
            }
        }
        cArea.lineTo(xOf(n - 1 - 0.5), base)
        cArea.close()
        drawPath(cArea, color = cloudColor.copy(alpha = 0.22f))
        drawPath(cLine, color = cloudColor, style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Temperatur als Linie
        val tLine = Path()
        for (i in 1 until n) {
            val x = xOf(i - 0.5)
            val y = yT(f.hours[i].temp)
            if (i == 1) tLine.moveTo(x, y) else tLine.lineTo(x, y)
        }
        drawPath(tLine, color = tempColor, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

        // Jetzt-Markierung
        if (nowC != null && nowC > 0 && nowC < n) {
            val x = xOf(nowC)
            drawLine(
                color = muted,
                start = Offset(x, mt),
                end = Offset(x, base),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 9f))
            )
            nativeCanvas.drawText("jetzt", x, mt - 2.dp.toPx(), paints.now)
        }

        // Auswahl
        if (selected != null && selected in 1 until n) {
            val x = xOf(selected - 0.5)
            drawLine(color = ink.copy(alpha = 0.7f), start = Offset(x, mt), end = Offset(x, base), strokeWidth = 1.dp.toPx())
            drawCircle(color = Forest, radius = 6.dp.toPx(), center = Offset(x, yT(f.hours[selected].temp)))
            drawCircle(color = tempColor, radius = 4.dp.toPx(), center = Offset(x, yT(f.hours[selected].temp)))
            drawCircle(color = Forest, radius = 6.dp.toPx(), center = Offset(x, yC(f.hours[selected].cloud)))
            drawCircle(color = cloudColor, radius = 4.dp.toPx(), center = Offset(x, yC(f.hours[selected].cloud)))
        }
    }
}
