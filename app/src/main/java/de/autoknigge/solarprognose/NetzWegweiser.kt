package de.autoknigge.solarprognose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

private val WG_GREEN = Color(0xFF2E9E4F)
private val WG_GOLD = Color(0xFFE8B923)
private val WG_RED = Color(0xFFC8321E)
private val WG_LINE = Color(0xFF6E001D)
private val WG_BG = Color(0xFF5A3E2B)
private val WG_INK = Color(0xFFFFF3DC)
private val WG_MUTED = Color(0xFFE6D5B8)
private const val WG_MIN_OFF = -60
private const val WG_MAX_OFF = 800

private fun lvColor(l: Int): Color = when (l) { 0 -> WG_GREEN; 2 -> WG_RED; else -> WG_GOLD }

private fun pctText(idx: Double): String {
    val p = ((idx - 1.0) * 100).roundToInt()
    return if (p >= 0) "+$p %" else "−${abs(p)} %"
}

/**
 * Netz-Wegweiser: Wann ist das Netz entspannt? Streifen = Statistik (Wahrscheinlichkeit je Stufe), Linie = bekannter oder gemessener Preisindex.
 * Preise erscheinen nur als Index gegenüber dem gleitenden Mittel, nie als Betrag. Seitlich wischen wechselt den Tag.
 */
@Composable
fun NetzWegweiserCard(wg: WgData?, prices: List<PriceHour>?, failed: Boolean = false, onRetry: () -> Unit = {}) {
    val zone = remember { ZoneId.of("Europe/Berlin") }
    SectionCard(
        title = "Netz-Wegweiser: Wann ist das Netz entspannt?",
        bg = WG_BG, borderColor = Color(0xFFE8B923), inkColor = WG_INK, mutedColor = WG_MUTED, darken = 0.25f
    ) {
        if (wg == null) {
            if (failed) Text("Der Server baut die Statistik gerade auf (beim ersten Mal einige Minuten). Die App fragt automatisch nach. Zum sofortigen Neuladen hier tippen.", fontSize = 13.sp, color = LocalMuted.current,
                modifier = Modifier.clickable { onRetry() })
            else Text("Lade die Statistik … (beim ersten Mal kann es bis zu einer Minute dauern)", fontSize = 13.sp, color = LocalMuted.current)
            return@SectionCard
        }
        val today = remember { LocalDate.now(zone) }
        var off by remember { mutableStateOf(0) }
        val date = today.plusDays(off.toLong())
        val day = remember(wg, date) { Wegweiser.day(wg, date) }
        var sel by remember(date) { mutableStateOf<Int?>(null) }
        val nowHour = LocalTime.now(zone).hour
        val shown = sel ?: if (off == 0) nowHour else null

        // bekannter oder gemessener Preisindex je Stunde (Preise der App für heute ±2 Tage, sonst der Server)
        val known = remember(wg, prices, date) {
            val byStart = HashMap<Long, Double>()
            prices?.forEach { byStart[it.start] = it.ct }
            DoubleArray(24) { h ->
                val start = date.atTime(h, 0).atZone(zone).toEpochSecond()
                val ct = byStart[start]
                if (ct != null && wg.m > 0) ct * 10.0 / wg.m
                else {
                    val v = wg.recent[date]?.get(h) ?: -1
                    if (v >= 0) v / 100.0 else Double.NaN
                }
            }
        }

        val ink = LocalInk.current
        val muted = LocalMuted.current
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.pointerInput(Unit) {
                var acc = 0f
                detectHorizontalDragGestures(
                    onDragStart = { acc = 0f },
                    onDragEnd = {
                        if (acc < -60f) off = (off + 1).coerceAtMost(WG_MAX_OFF)
                        else if (acc > 60f) off = (off - 1).coerceAtLeast(WG_MIN_OFF)
                    },
                    onHorizontalDrag = { _, d -> acc += d }
                )
            }
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("‹", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ink,
                    modifier = Modifier.clickable { off = (off - 1).coerceAtLeast(WG_MIN_OFF) }.padding(horizontal = 14.dp, vertical = 2.dp))
                Box(Modifier.weight(1f).clickable { off = 0 }, contentAlignment = Alignment.Center) {
                    val kurz = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")[date.dayOfWeek.value - 1]
                    val zusatz = when (off) { 0 -> " · heute"; 1 -> " · morgen"; -1 -> " · gestern"; else -> "" }
                    Text(
                        "$kurz ${date.dayOfMonth}.${date.monthValue}.${date.year}$zusatz",
                        fontSize = 15.sp, fontWeight = FontWeight.Bold, color = ink
                    )
                }
                Text("›", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ink,
                    modifier = Modifier.clickable { off = (off + 1).coerceAtMost(WG_MAX_OFF) }.padding(horizontal = 14.dp, vertical = 2.dp))
            }
            Text(
                Wegweiser.typeName(date) + " · " + Wegweiser.basis(day),
                fontSize = 12.sp, color = muted, lineHeight = 16.sp
            )

            val density = LocalDensity.current
            val labelPx = with(density) { 11.sp.toPx() }
            Canvas(
                Modifier.fillMaxWidth().height(62.dp).pointerInput(date) {
                    detectTapGestures { o -> sel = ((o.x / size.width) * 24).toInt().coerceIn(0, 23) }
                }
            ) {
                val stripH = size.height - 16.dp.toPx()
                val cw = size.width / 24f
                val gap = 1.dp.toPx()
                for (h in 0 until 24) {
                    val hs = day.hours[h]
                    val c = if (hs.n == 0) Color(0x33FFFFFF) else lvColor(hs.level).copy(alpha = (0.35 + 0.65 * hs.certainty).toFloat())
                    drawRect(c, Offset(h * cw + gap / 2, 0f), Size(cw - gap, stripH))
                }
                // Hilfslinie beim Mittelwert (Index 1,0)
                fun yOf(idx: Double) = (stripH * (1.0 - (idx / 2.0).coerceIn(0.0, 1.0))).toFloat()
                drawLine(Color(0x66FFFFFF), Offset(0f, yOf(1.0)), Offset(size.width, yOf(1.0)), 0.8.dp.toPx())
                // bekannter oder gemessener Verlauf
                val segs = ArrayList<Path>()
                var cur: Path? = null
                for (h in 0 until 24) {
                    val v = known[h]
                    if (v.isNaN()) { cur = null; continue }
                    val x = (h + 0.5f) * cw
                    val c = cur
                    if (c == null) { val np = Path(); np.moveTo(x, yOf(v)); segs.add(np); cur = np } else c.lineTo(x, yOf(v))
                }
                for (sgm in segs) {
                    drawPath(sgm, Color.White, style = Stroke(4.6.dp.toPx()))
                    drawPath(sgm, WG_LINE, style = Stroke(2.4.dp.toPx()))
                }
                // aktuelle Uhrzeit
                if (off == 0) {
                    val t = LocalTime.now(zone)
                    val x = (t.hour + t.minute / 60f) * cw
                    drawLine(Color.Black, Offset(x, 0f), Offset(x, stripH), 1.8.dp.toPx())
                }
                shown?.let { h -> drawRect(Color.White, Offset(h * cw + gap / 2, 0f), Size(cw - gap, stripH), style = Stroke(2.dp.toPx())) }
                val p = android.graphics.Paint().apply { color = ink.toArgb(); textSize = labelPx; isAntiAlias = true }
                for (h in 0 until 24 step 3) drawContext.canvas.nativeCanvas.drawText("$h", h * cw + 2.dp.toPx(), size.height - 2.dp.toPx(), p)
            }

            // Legende
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                fun leg(sym: String, c: Color, name: String) = buildAnnotatedString {
                    withStyle(SpanStyle(color = c, fontWeight = FontWeight.Bold)) { append(sym) }
                    withStyle(SpanStyle(color = ink)) { append(" " + name) }
                }
                Text(leg("▇", WG_GREEN, "entlastet"), fontSize = 12.sp)
                Text(leg("▇", WG_GOLD, "normal"), fontSize = 12.sp)
                Text(leg("▇", WG_RED, "angespannt"), fontSize = 12.sp)
                Text(leg("━", Color.White, "Preisindex"), fontSize = 12.sp)
            }

            // Zeiten in Worten
            val ent = Wegweiser.windows(day, 0)
            val ang = Wegweiser.windows(day, 2)
            val worte = buildString {
                if (ent.isNotEmpty()) append("Entlastet: $ent")
                if (ang.isNotEmpty()) { if (isNotEmpty()) append("\n"); append("Angespannt: $ang") }
                if (isEmpty()) append("Keine ausgeprägten Zeiten, der Tag liegt meist im mittleren Bereich.")
            }
            Text(worte, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ink, lineHeight = 18.sp)

            // Auswahl
            val detail = shown?.let { h ->
                val hs = day.hours[h]
                val k = known[h]
                val kopf = String.format(java.util.Locale.GERMANY, "%02d–%02d Uhr: ", h, (h + 1) % 24)
                val stat = if (hs.n == 0) "keine Vergleichsdaten" else
                    "angespannt ${(hs.p[2] * 100).roundToInt()} % · normal ${(hs.p[1] * 100).roundToInt()} % · entlastet ${(hs.p[0] * 100).roundToInt()} %" +
                        " · typisch ${pctText(hs.idx)}"
                val ist = if (k.isNaN()) "" else {
                    val lv = if (k < wg.lo) 0 else if (k > wg.hi) 2 else 1
                    "\n" + (if (off > 0 || (off == 0 && h > nowHour)) "Bereits bekannt: " else "Tatsächlich: ") + Wegweiser.levelName(lv) + " (" + pctText(k) + ")"
                }
                kopf + stat + ist
            } ?: "Tippen auf eine Stunde zeigt die Wahrscheinlichkeiten."
            Text(detail, fontSize = 12.sp, color = muted, lineHeight = 16.sp)

            if (wg.parts < wg.total) Text(
                "Die Statistik wird noch vervollständigt (${wg.parts} von ${wg.total} Zeiträumen). Tage ohne Vergleichsdaten bleiben grau, bis der Server sie nachgeladen hat.",
                fontSize = 11.sp, color = muted, lineHeight = 15.sp
            )
            Text(
                "Streifen: Statistik, je blasser, desto unsicherer (vor allem wegen des Windes) · Seitlich wischen wechselt den Tag. " +
                    "Durchschnitt der letzten 2,5 Jahre mit Feiertagen in Niedersachsen, keine Vorhersage. Der Preisindex misst, wie knapp Strom gerade ist. Die Ladeempfehlung bleibt davon unberührt.",
                fontSize = 11.sp, color = muted, lineHeight = 15.sp
            )
        }
    }
}
