package de.autoknigge.solarprognose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

private val NL_LAST = Color(0xFF6E001D)
private val NL_WIND = Color(0xFF458CCC)
private val NL_ERZ = Color(0xFF39FF14)

/** Netzlast und Erzeugung der letzten 7 Tage als flache, seitlich wischbare Grafik (rechts = jetzt). */
@Composable
fun NetzLastCard(week: MixSeries?, tag: MixSeries?, failed: Boolean = false, onRetry: () -> Unit = {}) {
    val series = remember(week, tag) { if (week != null && tag != null) mergeMix(week, tag) else week }
    val zone = remember { ZoneId.of("Europe/Berlin") }
    SectionCard(
        title = "Netzlast und Erzeugung",
        bg = Color(0xFFD24E01), borderColor = Color(0xFFE8B923), inkColor = Color.Black, mutedColor = Color.Black, darken = 0f,
        brush = androidx.compose.ui.graphics.Brush.linearGradient(0f to Color(0xFFD24E01), 0.55f to Color(0xFFFFAD00), 1f to Color(0xFFFF9913))
    ) {
        if (series == null || series.t.size < 6) {
            if (failed) Text("Die Daten der Netzbetreiber sind gerade unvollständig oder nicht erreichbar. Zum Wiederholen hier tippen.", fontSize = 13.sp, color = LocalMuted.current,
                modifier = Modifier.clickable { onRetry() })
            else Text("Lade die letzten 7 Tage … (beim ersten Mal bis zu einer halben Minute)", fontSize = 13.sp, color = LocalMuted.current)
            return@SectionCard
        }
        if (series.fcFrom > 0L) FcHinweis(series.fcFrom, Color.Black, verlauf = true)
        val n = series.t.size
        val last = series.v["Last"]
        val erz = DoubleArray(n) { i -> Extras.MIX_GROUPS.sumOf { g -> series.v[g]?.get(i)?.takeIf { !it.isNaN() } ?: 0.0 } }
        val wind = DoubleArray(n) { i -> (series.v["Wind"]?.get(i)?.takeIf { !it.isNaN() } ?: 0.0).coerceAtLeast(0.0) }
        val sol = DoubleArray(n) { i -> (series.v["Solar"]?.get(i)?.takeIf { !it.isNaN() } ?: 0.0).coerceAtLeast(0.0) }
        val ws = DoubleArray(n) { wind[it] + sol[it] }
        fun lastAt(i: Int): Double? = last?.get(i)?.takeIf { !it.isNaN() && it > 1000.0 }
        val maxGw = (0 until n).maxOf { maxOf(erz[it], lastAt(it) ?: 0.0, ws[it]) } / 1000.0
        val top = (Math.ceil(maxGw / 10.0) * 10.0).coerceAtLeast(10.0)
        var sel by remember(series) { mutableStateOf<Int?>(null) }
        val s = sel ?: (n - 1)
        fun fmt(ts: Long): String {
            val z = Instant.ofEpochSecond(ts).atZone(zone)
            val tag = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")[z.dayOfWeek.value - 1]
            return String.format(Locale.GERMANY, "%s %02d.%02d. %02d:%02d Uhr", tag, z.dayOfMonth, z.monthValue, z.hour, z.minute)
        }
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
            fun legende(sym: String, c: Color, name: String) = androidx.compose.ui.text.buildAnnotatedString {
                withStyle(androidx.compose.ui.text.SpanStyle(color = c, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)) { append(sym) }
                withStyle(androidx.compose.ui.text.SpanStyle(color = Color.Black, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)) { append(" " + name) }
            }
            Text(legende("━", NL_LAST, "Last"), fontSize = 12.sp)
            Text(legende("━", NL_ERZ, "Erzeugung"), fontSize = 12.sp)
            Text(legende("▇", NL_WIND, "Wind"), fontSize = 12.sp)
            Text(legende("▇", Color(0xFFFFEE88), "Sonne"), fontSize = 12.sp)
        }
        Text(
            fmt(series.t[s]) + (if (series.estFrom in 0..s) " (vorläufig)" else "") + " · Last " + (lastAt(s)?.let { Calc.fmt1(it / 1000.0) + " GW" } ?: "–") +
                " · Erzeugung " + Calc.fmt1(erz[s] / 1000.0) + " GW · Wind + Sonne " + Calc.fmt1(ws[s] / 1000.0) + " GW",
            fontSize = 12.sp, color = LocalMuted.current, lineHeight = 16.sp
        )
        val density = LocalDensity.current
        val scroll = rememberScrollState()
        LaunchedEffect(series) { snapshotFlow { scroll.maxValue }.first { it > 0 }; scroll.scrollTo(scroll.maxValue) }
        val axisPx = with(density) { 11.sp.toPx() }
        val h = 112.dp
        Row(Modifier.fillMaxWidth()) {
            // feste Achse links
            Canvas(Modifier.width(17.dp).height(h)) {
                val p = android.graphics.Paint().apply { color = android.graphics.Color.BLACK; textSize = axisPx; isAntiAlias = true; textAlign = android.graphics.Paint.Align.RIGHT }
                val pad = 14.dp.toPx()
                for (g in listOf(0.0, top / 2, top)) {
                    val y = size.height - pad - (size.height - pad - 4.dp.toPx()) * (g / top).toFloat()
                    drawContext.canvas.nativeCanvas.drawText(Calc.fmt0(g), size.width - 3.dp.toPx(), y + axisPx / 3, p)
                }
            }
            Box(Modifier.weight(1f).horizontalScroll(scroll)) {
                val w = (n * 6.5f).dp
                Canvas(
                    Modifier.width(w).height(h).pointerInput(series) {
                        detectTapGestures { o -> sel = ((o.x / size.width) * n).toInt().coerceIn(0, n - 1) }
                    }
                ) {
                    val pad = 14.dp.toPx()
                    val plotH = size.height - pad - 4.dp.toPx()
                    val dx = size.width / n
                    fun x(i: Int) = (i + 0.5f) * dx
                    fun y(gw: Double) = size.height - pad - plotH * (gw / top).toFloat()
                    // Raster
                    for (g in listOf(0.0, top / 2, top)) drawLine(Color(0x55000000), Offset(0f, y(g)), Offset(size.width, y(g)), 1.dp.toPx())
                    // vorläufige Werte: dezentes Band
                    if (series.estFrom in 0 until n) drawRect(Color(0x1A000000), Offset(x(series.estFrom) - dx / 2, 0f), androidx.compose.ui.geometry.Size(size.width - (x(series.estFrom) - dx / 2), size.height - pad))
                    // Tagesgrenzen mit Wochentag
                    val tp = android.graphics.Paint().apply { color = android.graphics.Color.BLACK; textSize = axisPx; isAntiAlias = true }
                    var prevDay = -1
                    for (i in 0 until n) {
                        val z = Instant.ofEpochSecond(series.t[i]).atZone(zone)
                        if (z.dayOfYear != prevDay) {
                            if (prevDay != -1) drawLine(Color(0x66000000), Offset(i * dx, 0f), Offset(i * dx, size.height - pad), 1.dp.toPx())
                            drawContext.canvas.nativeCanvas.drawText(listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")[z.dayOfWeek.value - 1] + " " + z.dayOfMonth + "." + z.monthValue + ".", i * dx + 3.dp.toPx(), size.height - 2.dp.toPx(), tp)
                            prevDay = z.dayOfYear
                        }
                    }
                    // Wind (unten, blau) und Sonne (darüber) als gestapelte Flächen
                    val windArea = Path().apply {
                        moveTo(x(0), y(0.0))
                        for (i in 0 until n) lineTo(x(i), y(wind[i] / 1000.0))
                        lineTo(x(n - 1), y(0.0)); close()
                    }
                    drawPath(windArea, NL_WIND)
                    val solArea = Path().apply {
                        moveTo(x(0), y(wind[0] / 1000.0))
                        for (i in 0 until n) lineTo(x(i), y(ws[i] / 1000.0))
                        for (i in n - 1 downTo 0) lineTo(x(i), y(wind[i] / 1000.0))
                        close()
                    }
                    drawPath(solArea, Color(0xFFFFEE88))
                    drawPath(solArea, Color.Black, style = Stroke(1.3.dp.toPx()))
                    // feine Linien alle 3 Stunden (ohne Mitternacht, dort steht die Tageslinie)
                    for (i in 0 until n) {
                        val z = Instant.ofEpochSecond(series.t[i]).atZone(zone)
                        if (z.minute == 0 && z.hour % 3 == 0 && z.hour != 0) drawLine(Color(0x33000000), Offset(i * dx, 0f), Offset(i * dx, size.height - pad), 0.7.dp.toPx())
                    }
                    fun line(c: Color, v: (Int) -> Double?) {
                        fun zeichne(p: Path) { drawPath(p, c, style = Stroke(2.2.dp.toPx())) }
                        var path: Path? = null
                        for (i in 0 until n) {
                            val gw = v(i)
                            if (gw == null) { path?.let { zeichne(it) }; path = null; continue }
                            val pt = path
                            if (pt == null) path = Path().apply { moveTo(x(i), y(gw / 1000.0)) } else pt.lineTo(x(i), y(gw / 1000.0))
                        }
                        path?.let { zeichne(it) }
                    }
                    line(NL_ERZ) { erz[it] }
                    line(NL_LAST) { lastAt(it) }
                    // schmale Nulllinie
                    drawLine(Color.Black, Offset(0f, y(0.0)), Offset(size.width, y(0.0)), 1.dp.toPx())
                    // Auswahl
                    sel?.let { si -> drawLine(Color(0xFF111111), Offset(x(si), 0f), Offset(x(si), size.height - pad), 1.dp.toPx()) }
                }
            }
        }
        Text("Seitlich wischen · Tippen zeigt die Werte", fontSize = 11.sp, color = LocalMuted.current)
    }
}


/** Hängt an die (um ein bis zwei Stunden verzögerte) Wochenreihe die Stundenwerte der Tagesreihe samt vorläufiger Fortschreibung an. */
private fun mergeMix(base: MixSeries, ext: MixSeries): MixSeries {
    val lastT = base.t.last()
    val add = ext.t.indices.filter { ext.t[it] > lastT && ext.t[it] % 3600L == 0L }
    if (add.isEmpty()) return base
    val keys = base.v.keys.filter { ext.v.containsKey(it) }
    val t = LongArray(base.t.size + add.size) { if (it < base.t.size) base.t[it] else ext.t[add[it - base.t.size]] }
    val v = keys.associateWith { k ->
        val b = base.v[k]!!; val e = ext.v[k]!!
        DoubleArray(t.size) { if (it < b.size) b[it] else e[add[it - b.size]] }
    }
    val est = if (ext.estFrom >= 0) add.indexOfFirst { it >= ext.estFrom }.let { if (it < 0) -1 else base.t.size + it } else -1
    return MixSeries(t, v, base.hasTrade, estFrom = est, fcFrom = base.fcFrom)
}
