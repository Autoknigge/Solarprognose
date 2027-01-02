package de.autoknigge.solarprognose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.border
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

// ---------- Wettersymbol (gezeichnet, ohne Bilddateien) ----------

@Composable
fun WeatherIcon(kind: WeatherKind, modifier: Modifier = Modifier) {
    Canvas(modifier.size(36.dp)) {
        val s = size.minDimension

        fun sun(cx: Float, cy: Float, r: Float) {
            for (k in 0 until 8) {
                val a = Math.toRadians(k * 45.0)
                val c = Math.cos(a).toFloat()
                val sn = Math.sin(a).toFloat()
                drawLine(
                    color = Color(0xFFFFC53D),
                    start = Offset(cx + c * r * 1.35f, cy + sn * r * 1.35f),
                    end = Offset(cx + c * r * 1.8f, cy + sn * r * 1.8f),
                    strokeWidth = s * 0.06f,
                    cap = StrokeCap.Round
                )
            }
            drawCircle(color = Color(0xFFFFB81F), radius = r, center = Offset(cx, cy))
        }

        fun cloud(x: Float, y: Float, w: Float, col: Color) {
            val h = w * 0.55f
            drawCircle(col, h * 0.5f, Offset(x + w * 0.28f, y + h * 0.62f))
            drawCircle(col, h * 0.62f, Offset(x + w * 0.52f, y + h * 0.42f))
            drawCircle(col, h * 0.45f, Offset(x + w * 0.76f, y + h * 0.64f))
            drawRoundRect(col, Offset(x + w * 0.18f, y + h * 0.62f), Size(w * 0.66f, h * 0.45f), CornerRadius(h * 0.22f))
        }

        when (kind) {
            WeatherKind.Sun -> sun(0.5f * s, 0.5f * s, 0.2f * s)
            WeatherKind.SunCloud -> {
                sun(0.36f * s, 0.36f * s, 0.15f * s)
                cloud(0.22f * s, 0.34f * s, 0.72f * s, Color(0xFFF2F6F8))
            }
            WeatherKind.Cloud -> cloud(0.06f * s, 0.24f * s, 0.88f * s, Color(0xFFCBD5DB))
            WeatherKind.Rain -> {
                cloud(0.1f * s, 0.06f * s, 0.8f * s, Color(0xFFB8C4CC))
                val blue = Color(0xFF6CB6F2)
                for (dx in floatArrayOf(0.30f, 0.50f, 0.70f)) {
                    drawLine(blue, Offset(dx * s, 0.66f * s), Offset((dx - 0.05f) * s, 0.86f * s), strokeWidth = s * 0.06f, cap = StrokeCap.Round)
                }
            }
            WeatherKind.Snow -> {
                cloud(0.1f * s, 0.06f * s, 0.8f * s, Color(0xFFB8C4CC))
                for (dx in floatArrayOf(0.30f, 0.50f, 0.70f)) {
                    val cx = dx * s
                    val cy = (if (dx == 0.50f) 0.84f else 0.76f) * s
                    val r = 0.055f * s
                    for (k in 0 until 3) {
                        val a = Math.toRadians(k * 60.0 + 90.0)
                        val ex = (Math.cos(a) * r).toFloat()
                        val ey = (Math.sin(a) * r).toFloat()
                        drawLine(Color.White, Offset(cx - ex, cy - ey), Offset(cx + ex, cy + ey), strokeWidth = s * 0.03f, cap = StrokeCap.Round)
                    }
                }
            }
            WeatherKind.Hail -> {
                cloud(0.1f * s, 0.06f * s, 0.8f * s, Color(0xFF9AA8B2))
                for (p in listOf(0.30f to 0.76f, 0.50f to 0.86f, 0.70f to 0.76f)) {
                    drawCircle(Color(0xFFE8F4FF), 0.045f * s, Offset(p.first * s, p.second * s))
                }
            }
            WeatherKind.Thunder -> {
                cloud(0.1f * s, 0.04f * s, 0.8f * s, Color(0xFF7D8A94))
                val bolt = Path().apply {
                    moveTo(0.54f * s, 0.50f * s)
                    lineTo(0.38f * s, 0.74f * s)
                    lineTo(0.49f * s, 0.74f * s)
                    lineTo(0.42f * s, 0.96f * s)
                    lineTo(0.64f * s, 0.67f * s)
                    lineTo(0.52f * s, 0.67f * s)
                    close()
                }
                drawPath(bolt, Color(0xFFFFD43B))
            }
            WeatherKind.Storm -> {
                val wind = Color(0xFFCBD5DB)
                val st = Stroke(width = s * 0.06f, cap = StrokeCap.Round)
                fun gust(y: Float, x0: Float, x1: Float, curl: Float) {
                    drawLine(wind, Offset(x0 * s, y * s), Offset(x1 * s, y * s), strokeWidth = s * 0.06f, cap = StrokeCap.Round)
                    drawArc(
                        color = wind, startAngle = -90f, sweepAngle = 270f, useCenter = false,
                        topLeft = Offset((x1 - curl) * s, (y - 2 * curl) * s), size = Size(2 * curl * s, 2 * curl * s), style = st
                    )
                }
                gust(0.34f, 0.08f, 0.62f, 0.10f)
                gust(0.56f, 0.20f, 0.74f, 0.09f)
                drawLine(wind, Offset(0.08f * s, 0.78f * s), Offset(0.50f * s, 0.78f * s), strokeWidth = s * 0.06f, cap = StrokeCap.Round)
            }
        }
    }
}

// ---------- Heute im Verlauf ----------

@Composable
private fun Stat(label: String, value: String, unit: String, color: Color = Ink) {
    Column {
        Text(label, fontSize = 11.sp, color = Muted)
        Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
            Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = color)
            Text(" $unit", fontSize = 12.sp, color = Muted, modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

/** Tagesprognose, bisher erzeugte Menge (aus dem Wetter berechnet) und erwarteter Rest, kompakt. */
class ModelRow(val id: String, val name: String, val v0: Double?, val v1: Double?, val s0: Double?, val s1: Double?)

@Composable
fun ModelCard(rows: List<ModelRow>, label0: String, label1: String, selected: String, onSelect: (String) -> Unit) {
    var info by remember { mutableStateOf(false) }
    if (info) androidx.compose.material3.AlertDialog(
        onDismissRequest = { info = false },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { info = false }) { Text("Schließen") } },
        title = { Text("Die Wettermodelle") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Vier große numerische Wettermodelle, auf deren Strahlungs- und Wetterdaten die Ertragsprognose beruht.", fontSize = 13.sp)
                Text("ICON – Globales Modell des Deutschen Wetterdienstes (mit hochauflösenden Ablegern ICON-EU und ICON-D2). Wird mehrmals täglich gerechnet.", fontSize = 13.sp)
                Text("ECMWF – Europäisches Zentrum für mittelfristige Wettervorhersage (Reading). Gilt oft als Referenz, besonders für 3 bis 10 Tage.", fontSize = 13.sp)
                Text("GFS – Globales Modell der US-Wetterbehörde NOAA. Läuft viermal täglich, dient oft als Zweitmeinung.", fontSize = 13.sp)
                Text("Arpège – Modell des französischen Wetterdienstes Météo-France, höher aufgelöst über Europa, vor allem für die nächsten Tage (bis etwa 4).", fontSize = 13.sp)
                Text("Welches ist das beste? Keines gewinnt in jeder Lage. In Mitteleuropa sind ECMWF und ICON meist die verlässliche Basis, Arpège und GFS die Gegenprobe. Springen die Werte stark auseinander, ist die Wetterlage unsicher (Nebel, Wolkenlücken). Am genauesten wird es, wenn man die Prognose mit den echten Erträgen der eigenen Anlage vergleicht.", fontSize = 13.sp)
            }
        }
    )
    SectionCard(title = "Modellvergleich* (reine Modellwerte, kWh)") {
        fun tone(v: Double?, all: List<Double?>): Color {
            val vs = all.filterNotNull()
            if (v == null || vs.size < 2 || vs.max() - vs.min() < 0.05) return Ink
            return if (v == vs.max()) TileToday else if (v == vs.min()) TileTomorrow else Ink
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(" ", fontSize = 12.sp)
                Text(label0, fontSize = 13.sp, color = Muted)
                Text("🌞 Std.", fontSize = 12.sp, color = Muted)
                Text(label1, fontSize = 13.sp, color = Muted)
                Text("🌞 Std.", fontSize = 12.sp, color = Muted)
            }
            for (r in rows) {
                val frame = (if (r.id == selected) Modifier.border(1.5.dp, Gold, RoundedCornerShape(12.dp)) else Modifier).clip(RoundedCornerShape(12.dp)).clickable { onSelect(r.id) }
                Column(frame.padding(horizontal = 6.dp, vertical = 6.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(r.name, fontSize = 12.sp, color = Gold, fontWeight = FontWeight.SemiBold)
                    Text(r.v0?.let { Calc.fmt1(it) } ?: "–", fontSize = 15.sp, color = tone(r.v0, rows.map { it.v0 }), fontWeight = FontWeight.Bold)
                    Text(r.s0?.let { Calc.fmt1(it) + " h" } ?: "–", fontSize = 12.sp, color = Muted)
                    Text(r.v1?.let { Calc.fmt1(it) } ?: "–", fontSize = 15.sp, color = tone(r.v1, rows.map { it.v1 }), fontWeight = FontWeight.Bold)
                    Text(r.s1?.let { Calc.fmt1(it) + " h" } ?: "–", fontSize = 12.sp, color = Muted)
                }
            }
        }
        Text(
            "Die von verschiedenen Anbietern berechnete Einstrahlung wird auf die Prognose der App umgerechnet, wähle das bevorzugte Modell für deine Anwendung. Große Abstände bedeuten: Unsichere Wetterlage.",
            fontSize = 11.sp, color = Muted, lineHeight = 15.sp
        )
        Text("* Was bedeuten ICON, ECMWF, GFS, Arpège?", fontSize = 12.sp, color = Gold, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline, modifier = Modifier.padding(top = 6.dp).clickable { info = true })
    }
}

@Composable
fun TomorrowCard(total: Double, sunTotal: Double?, firstKwh: String?) {
    SectionCard(title = "") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            CompactStat("Prognose morgen", Calc.fmt1(total), "kWh")
            if (firstKwh != null) CompactStat("Erste kWh um", firstKwh, "Uhr", TodayOrange)
            if (sunTotal != null) CompactStat("Sonne", Calc.fmt1(sunTotal), "h", GoldSoft)
        }
        Text(
            "2 Stunden nach Sonnenuntergang: Prognose für morgen.",
            fontSize = 11.sp, color = Muted, lineHeight = 15.sp
        )
    }
}

@Composable
fun TodayCard(total: Double, rest: Double, nowKw: Double? = null, sunTotal: Double? = null, sunRest: Double? = null, satNote: String? = null, diag: String? = null, stationLabel: String? = null, onStation: (() -> Unit)? = null, dampLabel: String? = null, onDamp: (() -> Unit)? = null) {
    val done = (total - rest).coerceAtLeast(0.0)
    val frac = if (total > 0.0) (done / total).toFloat().coerceIn(0f, 1f) else 0f
    SectionCard(title = "") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            if (nowKw != null) CompactStat("Jetzt", Calc.fmt2(nowKw), "kW", TileToday)
            CompactStat("Prognose", Calc.fmt1(total), "kWh")
            CompactStat("bisher", Calc.fmt1(done), "kWh", TodayOrange)
            CompactStat("noch", Calc.fmt1(rest), "kWh", GoldSoft)
        }
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Panel2)) {
            if (frac > 0.001f) Box(Modifier.weight(frac).fillMaxHeight().background(TodayOrange))
            if (frac < 0.999f) Box(Modifier.weight(1f - frac).fillMaxHeight().background(GoldSoft.copy(alpha = 0.35f)))
        }
        Text(
            (if (satNote != null) satNote else "„Bisher“ aus dem Wetter berechnet, nicht gemessen."),
            fontSize = 11.sp, color = Muted, lineHeight = 15.sp
        )
        if (diag != null || onStation != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (diag != null) Text(diag, fontSize = 10.sp, color = Muted.copy(alpha = 0.8f), lineHeight = 13.sp, modifier = Modifier.weight(1f))
            else Spacer(Modifier.weight(1f))
            if (onStation != null) {
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        Modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, Gold, RoundedCornerShape(12.dp))
                            .clickable { onStation() }.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("DWD-Station\nändern", fontSize = 11.sp, lineHeight = 13.sp, color = Gold, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                    if (onDamp != null) Box(
                        Modifier.clip(RoundedCornerShape(12.dp)).border(1.dp, Gold, RoundedCornerShape(12.dp))
                            .clickable { onDamp() }.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Anpassung\n" + (dampLabel ?: ""), fontSize = 11.sp, lineHeight = 13.sp, color = Gold, fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        }
    }
}

/** Stärke der Bewölkungskorrektur: Schieber für die Dämpfung (0 % = volle Anpassung an die Messung, 100 % = keine Anpassung). */
@Composable
fun DampDialog(plant: Plant, onSet: (Double) -> Unit, onDismiss: () -> Unit) {
    var damp by remember { mutableStateOf((plant.corrExp * 100).toFloat().coerceIn(0f, 100f)) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Schließen") } },
        title = { Text("Anpassung ans aktuelle Wetter") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Heute trüber oder heller als vorhergesagt? Die App kann ihre Prognose an die gemessene Bewölkung (Satellit) angleichen. 0 % = reines Wettermodell, 100 % = voll nach der Messung.",
                    fontSize = 13.sp, lineHeight = 17.sp
                )
                Text("Anpassung: " + Calc.fmt0(damp.toDouble()) + " %" + (if (Math.round(damp) == 0) " (Standard)" else ""), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                androidx.compose.material3.Slider(
                    value = damp, onValueChange = { damp = (Math.round(it / 10f) * 10).toFloat() },
                    onValueChangeFinished = { onSet(damp / 100.0) },
                    valueRange = 0f..100f, steps = 9
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("0 % · nur Wettermodell", fontSize = 11.sp, color = Muted)
                    Text("100 % · folgt der Messung", fontSize = 11.sp, color = Muted)
                }
            }
        }
    )
}

/** Auswahl der DWD-Station für die beobachtete Bewölkung: Liste der nächsten Stationen mit Entfernung. */
@Composable
fun ObsStationDialog(plant: Plant, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var list by remember { mutableStateOf<List<Extras.ObsStation>?>(null) }
    var failed by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(plant.id) {
        try { list = Extras.loadObsStations(plant) } catch (e: Exception) { failed = true }
    }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Schließen") } },
        title = { Text("DWD-Station für die Bewölkung") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Die beobachtete Bewölkung dieser Station korrigiert am Morgen die Tagesprognose. Nicht jede Station meldet Bewölkung; dann steht in der Diagnose „keine Daten“.", fontSize = 12.sp)
                Spacer(Modifier.height(6.dp))
                @Composable fun row(label: String, id: String) {
                    val on = plant.obsStation == id
                    Text(
                        (if (on) "✓ " else "") + label, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(id) }.padding(vertical = 8.dp)
                    )
                }
                row("Automatisch (nächste Station mit Bewölkung)", "")
                val l = list
                if (l == null) Text(if (failed) "Stationsliste gerade nicht erreichbar." else "Lade Stationen …", fontSize = 12.sp)
                else if (l.isEmpty()) Text("Keine Stationen im Umkreis gefunden.", fontSize = 12.sp)
                else l.forEach { row(it.name + " · " + Calc.fmt0(it.km) + " km", it.id) }
            }
        }
    )
}

@Composable
private fun CompactStat(label: String, value: String, unit: String, color: Color = Ink) {
    Column {
        Text(label, fontSize = 10.5.sp, color = Muted)
        Row(verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
            Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = color)
            Text(" $unit", fontSize = 11.sp, color = Muted, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

// ---------- Jahresprognose ----------

@Composable
fun YearCard(kwp: Double, data: YearData, marks: List<Double>? = null) {
    val perKwp = data.perKwp
    var sel by remember { mutableStateOf<Int?>(null) }
    val months = perKwp.map { it * kwp }
    val total = months.sum()
    val names = arrayOf("Januar", "Februar", "März", "April", "Mai", "Juni", "Juli", "August", "September", "Oktober", "November", "Dezember")
    val today = LocalDate.now()
    SectionCard(title = "Prognose 01.01.-31.12." + java.time.LocalDate.now().year + " (bei angegebener Verschattung): " + Calc.fmt0(total) + " kWh", modifier = Modifier.clickable { sel = null }) {
        val s = sel
        val ytdSum = marks?.take(today.monthValue)?.sum()
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (s != null && s < months.size) {
                val days = YearMonth.of(today.year, s + 1).lengthOfMonth()
                val mk = marks?.getOrNull(s)?.takeIf { s <= today.monthValue - 1 }
                Text(names[s] + ": Prognose " + Calc.fmt0(months[s]) + " kWh · Ø " + Calc.fmt1(months[s] / days) + " kWh pro Tag", fontSize = 12.5.sp, color = Muted, lineHeight = 17.sp, modifier = Modifier.clickable { sel = null })
                if (mk != null) Text(
                    "Erzielt " + today.year + (if (s == today.monthValue - 1) " bisher" else "") + ": " + Calc.fmt0(mk) + " kWh · " +
                        Calc.fmt0(if (months[s] > 0) mk / months[s] * 100.0 else 0.0) + " % der Prognose erreicht",
                    fontSize = 12.5.sp, color = Color(0xFFFF9A2E), lineHeight = 17.sp, modifier = Modifier.clickable { sel = null }
                )
            } else {
                if (ytdSum != null && total > 0) {
                    val mi = today.monthValue - 1
                    val frac = ((today.dayOfMonth - 1) + java.time.LocalTime.now().hour / 24.0) / YearMonth.of(today.year, mi + 1).lengthOfMonth()
                    val expected = months.take(mi).sum() + months[mi] * frac
                    if (expected > 0) {
                        val dev = (ytdSum / expected - 1.0) * 100.0
                        val heute = String.format(Locale.GERMANY, "%02d.%02d.", today.dayOfMonth, today.monthValue)
                        Text(
                            "Prognose 01.01. bis " + heute + ": " + Calc.fmt0(expected) + " kWh",
                            fontSize = 12.5.sp, color = Color.White, lineHeight = 17.sp
                        )
                        Text(
                            "Theoretisch erzielt bis " + heute + ": " + Calc.fmt0(ytdSum) + " kWh (" + (if (dev >= 0) Calc.fmt1(dev) + "% über" else Calc.fmt1(-dev) + "% unter") + " der Prognose bis heute).",
                            fontSize = 12.5.sp, color = Color(0xFFFF9A2E), lineHeight = 17.sp
                        )
                        Text(
                            "Deine Anlage hat " + (if (ytdSum >= total) "bereits jetzt " else "") + Calc.fmt0(ytdSum / total * 100.0) + "% der Vorhersage für das gesamte Jahr " + today.year + " erzielt.",
                            fontSize = 12.5.sp, color = Color(0xFFFF9A2E), lineHeight = 17.sp
                        )
                        val proj = ytdSum + (total - expected)
                        val devY = (proj / total - 1.0) * 100.0
                        Text(
                            "Hochrechnung bis Jahresende: " + Calc.fmt0(proj) + " kWh (Stand heute + Restprognose von " + Calc.fmt0(total - expected) + " kWh), damit läge das Jahresergebnis " +
                                (if (devY >= 0) Calc.fmt1(devY) + "% über" else Calc.fmt1(-devY) + "% unter") + " der ursprünglichen Jahresprognose.",
                            fontSize = 12.5.sp, color = Color.White, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
            if (marks != null) Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    withStyle(androidx.compose.ui.text.SpanStyle(color = Color.White, fontWeight = FontWeight.Bold)) { append("Weiß = Prognose") }
                    append(". ")
                    withStyle(androidx.compose.ui.text.SpanStyle(color = Color(0xFFFF9A2E), fontWeight = FontWeight.Bold)) { append("Orange & Strich: Ergebnis bis heute") }
                },
                fontSize = 11.5.sp, color = Muted
            )
        }
        MonthChart(values = months, currentMonth = today.monthValue - 1, selected = sel, onSelect = { sel = if (sel == it) null else it }, marks = marks)
        val yrs = Regex("Jahre (\\d{4}) bis (\\d{4})").find(data.label)
        Text(
            if (data.label.contains("Open-Meteo") && yrs != null)
                "Berechneter Durchschnitt incl. deiner Verschattung und Wechselrichter-Grenze, ohne Schnee, aus Daten der Jahre " +
                    yrs.groupValues[1] + " bis " + yrs.groupValues[2] + " (Open-Meteo)."
            else data.label + ", ohne Verschattung, Schnee und Wechselrichter-Grenze.",
            fontSize = 11.5.sp, color = Muted, lineHeight = 16.sp
        )
    }
}

// ---------- Börsenstrompreis ----------

private fun priceHourText(p: PriceHour, zone: ZoneId): String {
    val z = Instant.ofEpochSecond(p.start).atZone(zone)
    return String.format(Locale.GERMANY, "%02d–%02d Uhr", z.hour, (z.hour + 1) % 24)
}

@Composable
fun PriceCard(spot: List<PriceHour>, nowSec: Long) {
    var sel by remember { mutableStateOf<Int?>(null) }
    var withSur by remember { mutableStateOf(false) }
    var surInfo by remember { mutableStateOf(false) }
    val sur = Extras.surcharge
    val useSur = withSur && sur != null && sur.netCt > 0.0
    val prices = if (useSur && sur != null) spot.map { PriceHour(it.start, (it.ct + sur.netCt) * (1.0 + sur.vat / 100.0)) } else spot
    val zone = remember { ZoneId.of("Europe/Berlin") }
    val today = LocalDate.now(zone)
    fun dateOf(p: PriceHour): LocalDate = Instant.ofEpochSecond(p.start).atZone(zone).toLocalDate()
    val cur = prices.firstOrNull { nowSec >= it.start && nowSec < it.start + 3600 }
    val todays = prices.filter { dateOf(it) == today }
    val hasTomorrow = prices.any { dateOf(it) == today.plusDays(1) }
    // Ausblick statt Rückblick: günstigste und teuerste Stunde ab der laufenden Stunde, bis zu 24 Stunden voraus (soweit die Preise vorliegen)
    val hourStart = nowSec / 3600 * 3600
    val ahead = prices.filter { it.start >= hourStart && it.start < hourStart + 24 * 3600 }
    val cheapest = ahead.minByOrNull { it.ct }
    val dearest = ahead.maxByOrNull { it.ct }
    // Erfahrungswert: günstigstes Drei-Stunden-Fenster im Mittel der vollständigen Tage bis heute (je Uhrzeit gemittelt)
    val typical: String? = run {
        val byDay = prices.filter { dateOf(it) <= today }.groupBy { dateOf(it) }.filter { it.value.size >= 24 }
        if (byDay.isEmpty()) null else {
            val avg = DoubleArray(24)
            for ((_, l) in byDay) for (p in l) avg[Instant.ofEpochSecond(p.start).atZone(zone).hour] += p.ct / byDay.size
            var best = 0; var bv = Double.MAX_VALUE
            for (h in 0..23) { val v = avg[h] + avg[(h + 1) % 24] + avg[(h + 2) % 24]; if (v < bv) { bv = v; best = h } }
            String.format(Locale.GERMANY, "%02d–%02d", best, (best + 3) % 24)
        }
    }
    fun dayWord(p: PriceHour): String = when (dateOf(p)) { today -> "heute"; today.plusDays(1) -> "morgen"; else -> Calc.weekday(dateOf(p).toString()) }

    SectionCard(title = "Börsenstrompreis (ct/kWh)", bg = CardPrice, borderColor = Color(0xFFE8B923), inkColor = Color.Black, mutedColor = Color.Black,
        brush = androidx.compose.ui.graphics.Brush.linearGradient(0f to Color(0xFFD24E01), 0.55f to Color(0xFFFFAD00), 1f to Color(0xFFFF9913))) {
        if (surInfo && sur != null) androidx.compose.material3.AlertDialog(
            onDismissRequest = { surInfo = false },
            containerColor = Panel,
            shape = RoundedCornerShape(22.dp),
            confirmButton = {
                Box(Modifier.clip(RoundedCornerShape(50)).background(Gold).clickable { surInfo = false }.padding(horizontal = 22.dp, vertical = 9.dp)) {
                    Text("Schließen", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            },
            title = {
                Column {
                    Text("💡 Wie der Aufschlag entsteht", color = Gold, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth().height(2.dp).background(Gold))
                }
            },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Der Börsenpreis ist nur ein Teil dessen, was Haushalte zahlen. Dazu kommen feste Posten je kWh (netto, Durchschnitt für Haushalte, Stand ${sur.year}):", color = Ink, fontSize = 13.sp, lineHeight = 18.sp)
                    SurRow("🔌", "Netzentgelte", "Betrieb und Ausbau der Stromnetze. Je nach Netzbetreiber verschieden, hier der Bundesdurchschnitt.", sur.netz)
                    SurRow("🏘️", "Konzessionsabgabe", "Entgelt an die Gemeinde für die Leitungswege.", sur.konz)
                    SurRow("⚖️", "Umlagen", "Offshore-Netzumlage, KWKG-Umlage und Aufschlag für besondere Netznutzung (§ 19 StromNEV), bundesweit einheitlich.", sur.umlagen)
                    SurRow("🏛️", "Stromsteuer", if (sur.steuer < 1.0) "Für 2027 befristet auf das EU-Mindestmaß gesenkt (zuvor 2,05 ct)." else "Steuer auf den Stromverbrauch.", sur.steuer)
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Forest).border(1.5.dp, Gold, RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Summe netto: " + Calc.fmt2(sur.netCt) + " ct", color = GoldSoft, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Mit " + Calc.fmt0(sur.vat) + " % Mehrwertsteuer: " + Calc.fmt2(sur.netCt * (1.0 + sur.vat / 100.0)) + " ct", color = Ink, fontSize = 13.sp)
                        Text("Die Mehrwertsteuer wird auf Börsenpreis und Aufschläge zusammen berechnet.", color = Muted, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                    val c = spot.firstOrNull { nowSec >= it.start && nowSec < it.start + 3600 }
                    if (c != null) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Panel2).padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Beispiel jetzt", color = Gold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text("(" + Calc.fmt2(c.ct) + " + " + Calc.fmt2(sur.netCt) + ") × " + String.format(Locale.GERMANY, "%.2f", 1.0 + sur.vat / 100.0), color = Ink, fontSize = 13.sp)
                        Text("= " + Calc.fmt2((c.ct + sur.netCt) * (1.0 + sur.vat / 100.0)) + " ct/kWh", color = GoldSoft, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Text("Nicht enthalten sind Beschaffung, Vertriebskosten und Marge deines Stromanbieters. Dein tatsächlicher Preis weicht deshalb ab.", color = Muted, fontSize = 12.sp, lineHeight = 16.sp)
                    if (sur.source.isNotBlank()) Text("Quelle: " + sur.source + ".", color = Muted, fontSize = 11.sp)
                }
            }
        )
        if (sur != null && sur.netCt > 0.0) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Spotpreis" to false, "incl. Aufschlägen" to true).forEach { (label, v) ->
                    val on = withSur == v
                    Box(
                        Modifier.clip(RoundedCornerShape(50)).background(if (on) Color.Black else Color(0x14000000))
                            .clickable { withSur = v; sel = null }.padding(horizontal = 10.dp, vertical = 5.dp)
                    ) { Text(label, maxLines = 1, softWrap = false, fontSize = 12.sp, color = if (on) Color.White else Color.Black, fontWeight = FontWeight.SemiBold) }
                }
                Box(
                Modifier.clip(RoundedCornerShape(50)).background(Color(0x14000000)).clickable { surInfo = true }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) { Text("Aufschlag?", maxLines = 1, softWrap = false, fontSize = 12.sp, color = Color.Black, fontWeight = FontWeight.SemiBold) }
            }
        }
        val s = sel
        val text = if (s != null && s < prices.size) {
            val p = prices[s]
            val d = dateOf(p).toString()
            Calc.weekday(d) + " " + Calc.dm(d) + ", " + priceHourText(p, zone) + "\n" + Calc.fmt1(p.ct) + " ct/kWh" +
                (if (useSur && sur != null) " (Börse " + Calc.fmt1(spot[s].ct) + " + Aufschläge " + Calc.fmt1(sur.netCt) + ", dazu " + Calc.fmt0(sur.vat) + " % MwSt)" else "")
        } else {
            (if (cur != null) "Jetzt: " + Calc.fmt1(cur.ct) + " ct/kWh" else "Gerade kein aktueller Preis") + "\n" +
                if (cheapest != null && dearest != null) {
                    (if (ahead.size >= 24) "In den nächsten 24 Stunden" else "In den bislang vorhersehbaren Stunden bis " + priceHourText(ahead.last(), zone).substringAfter("–").substringBefore(" Uhr") + " Uhr") +
                        " am günstigsten " + dayWord(cheapest) + " " + priceHourText(cheapest, zone) + " (" + Calc.fmt1(cheapest.ct) + " ct), am teuersten " +
                        dayWord(dearest) + " " + priceHourText(dearest, zone) + " (" + Calc.fmt1(dearest.ct) + " ct)." +
                        // Vor der Veröffentlichung der Preise für morgen: typisch günstige Zeit der letzten Tage und Hinweis auf die Festlegung gegen 13 Uhr
                        (if (ahead.size < 24) typical?.let { " Erfahrungsgemäß günstig: " + it + " Uhr (Mittel der letzten Tage). Die Preise für morgen werden gegen 13 Uhr festgelegt." } ?: " Die Preise für morgen werden gegen 13 Uhr festgelegt." else "")
                } else {
                    " "
                }
        }
        Text(text, fontSize = 12.5.sp, color = Color.Black, lineHeight = 17.sp)
        val fullMax = if (sur != null && sur.netCt > 0.0) spot.maxOfOrNull { (it.ct + sur.netCt) * (1.0 + sur.vat / 100.0) } else null
        val fullMin = if (sur != null && sur.netCt > 0.0) spot.minOfOrNull { (it.ct + sur.netCt) * (1.0 + sur.vat / 100.0) } else null
        PriceChart(
            modifier = Modifier.layout { m, c ->
                val e = 12.dp.roundToPx() // ca. 2 mm nach links
                val pl = m.measure(c.copy(minWidth = c.maxWidth + e, maxWidth = c.maxWidth + e))
                layout(c.maxWidth, pl.height) { pl.place(-e, 0) }
            },
            scaleMax = fullMax, scaleMin = fullMin,
            prices = prices, nowSec = nowSec, selected = sel, onSelect = { sel = it },
            ink = Color.Black, muted = Color.Black, grid = Color(0x33000000), axis = Color(0x99000000),
            barLow = Color(0xFF1E7A45), barHigh = Color(0xFF8E1B10)
        )
        Text(
            (if (!hasTomorrow) "Die Preise für morgen veröffentlicht die Börse gegen 13 Uhr. " else "") +
                (if (useSur && sur != null)
                "Börsenpreis (Day-Ahead, DE-LU) plus durchschnittliche Aufschläge für Haushalte (" + Calc.fmt1(sur.netCt) + " ct/kWh: Netzentgelt, Konzessionsabgabe, Umlagen, Stromsteuer) plus " + Calc.fmt0(sur.vat) + " % MwSt. Nicht enthalten: Vertriebskosten und Marge des Stromanbieters; dein tatsächlicher Preis weicht deshalb ab."
            else "Netto-Börsenpreis (Day-Ahead, Gebotszone DE-LU) ohne Steuern, Abgaben und Netzentgelte.") +
                (prices.lastOrNull()?.let { lp ->
                    val ez = Instant.ofEpochSecond(lp.start + 3600).atZone(ZoneId.of("Europe/Berlin"))
                    val tage = arrayOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")
                    " Daten vorhanden bis " + tage[ez.dayOfWeek.value - 1] + " " + String.format(Locale.GERMANY, "%02d.%02d., %02d:%02d Uhr", ez.dayOfMonth, ez.monthValue, ez.hour, ez.minute) + "."
                } ?: "") +
                (if (Extras.priceDiag.isNotEmpty()) " [Diagnose: " + Extras.priceDiag + "]" else ""),
            fontSize = 11.5.sp, color = Color.Black, lineHeight = 16.sp
        )
    }
}


/** Strommix Deutschland (Energy-Charts): Tag/Woche/Jahr, Schieber für einzelne Zeitpunkte, Import und Export. */
@Composable
fun MixCard(range: Int, series: MixSeries?, failed: Boolean, gas: Extras.GasStorage?, windTrend: Int? = null, onRange: (Int) -> Unit) {
    var showGas by remember { mutableStateOf(false) }
    var showCap by remember { mutableStateOf(false) }
    var cap by remember { mutableStateOf<Extras.Capacity?>(null) }
    var opt by remember { mutableStateOf<Extras.SolarOpt?>(null) }
    LaunchedEffect(Unit) { cap = Extras.loadCapacity(); opt = Extras.loadSolarOptimum() }
    val colors = mapOf(
        "Kohle" to Color(0xFFA9896B), "Erdgas" to Color(0xFFD4714F), "Biomasse" to Color(0xFF2E8B57),
        "Wind" to Color(0xFF4B5A9E), "Wasserkraft" to Color(0xFF5FD0E6), "Pumpspeicher" to Color(0xFF7FA6D9), "Batterie" to Color(0xFFB07CD8), "Solar" to Color(0xFFE3B341), "Sonstige" to Color(0xFFA0A0A0),
        "Import" to Color(0xFFF94001), "Export" to Color(0xFF9DBF5B)
    )
    val zone = remember { ZoneId.of("Europe/Berlin") }
    // Tag: letzter Zeitpunkt (aktuell). Woche und Jahr: zuerst der Durchschnitt des ganzen Zeitraums, ein Zeitpunkt nur nach Antippen.
    var sel by remember(series, range) { mutableStateOf<Int?>(if (range == 0) series?.t?.let { it.size - 1 } else null) }
    // CO2 je kWh: aus dem Erzeugungsmix mit festen Durchschnittsfaktoren geschätzt (Energy-Charts liefert dafür keine Daten)
    var showCo2 by remember { mutableStateOf(false) }
    val co2 = series?.let { sr ->
        val nn = sr.t.size
        val si = sel
        fun a(g: String): Double = sr.v[g]?.let { if (si != null) it[si.coerceIn(0, nn - 1)] else it.average() } ?: 0.0
        val p = MIX_GROUPS_UI.sumOf { a(it) }
        // Kohle getrennt nach Braun- (1105 g/kWh) und Steinkohle (970 g/kWh), sonst Mittelwert
        val brown = a("Braunkohle")
        val hard = a("Steinkohle")
        val coal = if (brown + hard > 0.0) brown * 1105.0 + hard * 970.0 else a("Kohle") * (CO2_G["Kohle"] ?: 0.0)
        if (p > 0.0) (MIX_GROUPS_UI.filter { it != "Kohle" }.sumOf { a(it) * (CO2_G[it] ?: 0.0) } + coal) / p else null
    }
    SectionCard(
        title = "Strommix Deutschland",
        trailing = co2?.let { c -> { Text("≈ " + Calc.fmt0(c) + " g CO₂/kWh", fontSize = 11.sp, color = Color(0xFF9A9A9A), textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline, modifier = Modifier.clickable { showCo2 = true }) } },
        bg = Color.Black, borderColor = Color(0xFF3A3A3A), inkColor = Color(0xFFEDEDED), mutedColor = Color(0xFF9A9A9A), darken = 0f
    ) {
        if (showCo2) androidx.compose.material3.AlertDialog(
            onDismissRequest = { showCo2 = false },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { showCo2 = false }) { Text("Schließen") } },
            title = { Text("CO₂ je kWh") },
            text = {
                Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Der Wert ist eine Schätzung, keine Messung. Er wird aus dem angezeigten Strommix berechnet: Jeder Energieträger hat einen festen Durchschnittswert (Lebenszyklus inklusive Vorkette, Deutschland). Dieser Wert wird mit der jeweiligen Erzeugung multipliziert. Die Summe geteilt durch die gesamte Erzeugung ergibt g CO₂ je kWh.", fontSize = 13.sp)
                    Text("Braunkohle 1105 g, Steinkohle 970 g, Erdgas 460 g, Sonstige 500 g, Biomasse 290 g, Pumpspeicher 86 g, Solar 56 g, Batterie 55 g, Wind und Wasserkraft je 12 g.", fontSize = 13.sp)
                    Text("Importierter Strom ist nicht enthalten. Beim Tag gilt der angetippte Zeitpunkt, bei Woche und Jahr der Durchschnitt des Zeitraums oder der angetippte Punkt.", fontSize = 13.sp)
                }
            }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Tag", "Woche", "Jahr").forEachIndexed { i, label ->
                val on = i == range
                Box(
                    Modifier.clip(RoundedCornerShape(50)).background(if (on) Color(0xFFE3B341) else Color(0xFF262626))
                        .clickable { onRange(i) }.padding(horizontal = 14.dp, vertical = 6.dp)
                ) { Text(label, fontSize = 13.sp, color = if (on) Color.Black else Color(0xFFEDEDED), fontWeight = FontWeight.SemiBold) }
            }
        }
        if (series == null) {
            Text(if (failed) "Die Daten der Netzbetreiber sind gerade unvollständig oder nicht erreichbar." else "Lade Daten …", fontSize = 13.sp, color = LocalMuted.current)
            return@SectionCard
        }
        val n = series.t.size
        val s = sel
        fun avg(g: String): Double = if (s != null) series.v[g]!![s.coerceIn(0, n - 1)] else series.v[g]!!.average()
        val prod = MIX_GROUPS_UI.sumOf { avg(it) }.coerceAtLeast(1.0)
        fun fmt(ts: Long, withTime: Boolean): String {
            val z = Instant.ofEpochSecond(ts).atZone(zone)
            val d = String.format(Locale.GERMANY, "%02d.%02d.%d", z.dayOfMonth, z.monthValue, z.year)
            return if (withTime) d + String.format(Locale.GERMANY, " %02d:%02d Uhr", z.hour, z.minute) else d
        }
        val first = fmt(series.t[0], false)
        val lastT = series.t[n - 1]
        val head = if (s != null) {
            (if (series.estFrom in 0..s) "Jetzt (vorläufig) " else if (s >= n - 1 && range != 2) (if (range == 0 && series.estFrom < 0 && (System.currentTimeMillis() / 1000 - lastT) > 4500L) (if (Instant.ofEpochSecond(lastT).atZone(zone).toLocalDate() != java.time.LocalDate.now(zone)) "Stand " else "Aktuell (Quelle ca. " + String.format(Locale.GERMANY, "%.1f", (System.currentTimeMillis() / 1000 - lastT) / 3600.0) + " Std. verzögert) ") else "Aktuell ") else "") + fmt(series.t[s.coerceIn(0, n - 1)], range != 2)
        } else when (range) {
            0 -> "Heute bis " + String.format(Locale.GERMANY, "%02d:%02d Uhr", Instant.ofEpochSecond(lastT + 900).atZone(zone).hour, Instant.ofEpochSecond(lastT + 900).atZone(zone).minute)
            else -> "Durchschnitt $first bis ${fmt(lastT, false)}"
        }
        // Last = öffentliche Last plus Einspeichern (Pumpspeicher und Akku ziehen Strom aus dem Netz); Abgabe der Speicher steckt in der Erzeugung
        fun mixAt(key: String): Double = series.v[key]?.let { a -> if (s != null) a[s.coerceIn(0, n - 1)] else a.average() } ?: 0.0
        val lastKnown = series.v["Last"]?.let { mixAt("Last") }?.takeIf { it > 1000.0 }?.let { it + mixAt("PumpLaden") + mixAt("BattLaden") }
        Text(head + "", fontSize = 12.sp, color = LocalMuted.current)
        if (range == 0 && series.estFrom < 0 && Instant.ofEpochSecond(lastT).atZone(zone).toLocalDate() != java.time.LocalDate.now(zone))
            Text("Für heute noch keine vollständigen Daten der Netzbetreiber. Letzter Stand: " + fmt(lastT, true), fontSize = 12.sp, color = Color(0xFFE3B341), lineHeight = 15.sp)
        lastKnown?.let { lastMw ->
            val scale = maxOf(lastMw, prod)
            val lf = (lastMw / scale).toFloat().coerceIn(0.02f, 1f)
            val pf = (prod / scale).toFloat().coerceIn(0.02f, 1f)
            val deckt = prod >= lastMw
            val okCol = Color(0xFF6FBF4A); val lowCol = Color(0xFFE3B341)
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) {
                Box(Modifier.fillMaxWidth().height(34.dp)) {
                    Box(Modifier.fillMaxWidth(lf).fillMaxHeight().clip(RoundedCornerShape(6.dp)).background(Color(0x40FFFFFF)))
                    Box(Modifier.fillMaxWidth(pf).fillMaxHeight(0.82f).align(androidx.compose.ui.Alignment.CenterStart).glossBar(if (deckt) okCol else lowCol), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        Text("Erzeugung " + Calc.fmt1(prod / 1000.0) + " GW · " + Calc.fmt0(prod / lastMw * 100.0) + " %", fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = Color.Black, maxLines = 1, softWrap = false)
                    }
                    Row(Modifier.fillMaxSize()) {
                        Spacer(Modifier.weight(lf))
                        Box(Modifier.fillMaxHeight().width(2.dp).background(Color.White))
                        Spacer(Modifier.weight((1f - lf).coerceAtLeast(0.001f)))
                    }
                }
                Text("Erzeugung in % der Last (inkl. Speicher-Laden) von zzt. " + Calc.fmt1(lastMw / 1000.0) + " GW (weißer Strich)", fontSize = 11.sp, color = LocalInk.current, lineHeight = 14.sp, modifier = Modifier.padding(top = 3.dp))
                Text(if (deckt) "Überschuss Erzeugung - Last: " + Calc.fmt1((prod - lastMw) / 1000.0) + " GW" else "Defizit Erzeugung - Last: " + Calc.fmt1((lastMw - prod) / 1000.0) + " GW", fontSize = 12.sp, color = if (deckt) okCol else Color(0xFFE5534B))
            }
        }
        // Geschätzter Zusatzverbrauch: Solarstrom, der hinter dem Zähler direkt verbraucht oder gespeichert wird und deshalb weder in der Einspeisung noch in der Netzlast steht.
        // Rechnung: Dachproduktion (65 % der installierten Leistung x Sonnenstandsverlauf x Wetterfaktor aus Einspeisung/möglicher Einspeisung), gesättigt mit dp/(1+dp/5,4 GW).
        // Eichung: Eigenverbrauch Fraunhofer ISE (2024: 12,3 TWh, 2025 geschätzt ca. 15-17 TWh) = Jahresmittel ca. 1,7 GW, Spitze Sommer ca. 5 GW, Winter bei trübem Wetter ca. 1 GW.
        val capNow = cap
        if (lastKnown != null && capNow != null && series.v["Solar"] != null) {
            val bz = ZoneId.of("Europe/Berlin")
            val todayD = java.time.LocalDate.now(bz)
            val solarArr = series.v["Solar"]!!
            fun refGwAt(tt: Long): Double {
                val o = opt
                val d = Instant.ofEpochSecond(tt).atZone(bz).toLocalDate()
                return if (o != null && !d.isBefore(todayD.minusDays(1)) && !d.isAfter(todayD)) o.gw[((tt % 86400L) / 900L).toInt().coerceIn(0, 95)] else clearSkyGw(tt, capNow.solarGw)
            }
            fun hiddenAt(i: Int): Double {
                val tt = series.t[i]
                val sky = clearSkyGw(tt, capNow.solarGw)
                if (sky <= 0.0) return 0.0
                val ref = refGwAt(tt)
                val w = if (ref > 0.5) (solarArr[i] / 1000.0 / ref).coerceIn(0.0, 1.0) else 0.0
                val dachGw = 0.65 * sky * w // Dachanlagen (ca. 65 % der Leistung), Wetter aus Einspeisung
                return dachGw / (1.0 + dachGw / 5.4) // Sättigung: Aufnahmefähigkeit der Verbraucher, geeicht auf ca. 15 TWh/Jahr
            }
            val hid = if (s != null) hiddenAt(s.coerceIn(0, n - 1)) else (0 until n).map { hiddenAt(it) }.average()
            val netGw = lastKnown / 1000.0
            val total = netGw + hid
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                var showGes by remember { mutableStateOf(false) }
                if (showGes) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showGes = false },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = { showGes = false }) { Text("Schließen") } },
                    title = { Text("Gesamtverbrauch (geschätzt)") },
                    text = {
                        Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Grau: Netzlast, gemessener Verbrauch aus dem öffentlichen Netz.", fontSize = 13.sp)
                            Text("Blau: geschätzter Solarstrom hinter dem Zähler, der direkt verbraucht oder gespeichert wird. Er steht nicht in der Netzlast.", fontSize = 13.sp)
                            Text("Bei viel Sonne bleibt der Zusatz begrenzt, der Rest geht ins Netz.", fontSize = 13.sp)
                            Text("Eichung: Fraunhofer ISE, Eigenverbrauch ca. 15 TWh im Jahr.", fontSize = 13.sp)
                            Text("Nicht enthalten: Eigenerzeugung der Industrie.", fontSize = 13.sp)
                        }
                    }
                )
                Text("Gesamtverbrauch (geschätzt): ca. " + Calc.fmt0(total) + " GW", fontSize = 12.sp, color = LocalMuted.current, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline, modifier = Modifier.clickable { showGes = true })
                Box(Modifier.fillMaxWidth().padding(top = 3.dp).height(26.dp).clip(RoundedCornerShape(6.dp))) {
                    Row(Modifier.fillMaxSize()) {
                        Box(Modifier.weight((netGw / total).toFloat().coerceAtLeast(0.05f)).fillMaxHeight().glossBar(Color(0xFF4F4F4F), 0.dp), contentAlignment = androidx.compose.ui.Alignment.CenterStart) {
                            Text("Netzlast " + Calc.fmt1(netGw) + " GW", fontSize = 12.sp, color = LocalInk.current, modifier = Modifier.padding(start = 6.dp), maxLines = 1, softWrap = false)
                        }
                        if (hid >= 0.3) Box(Modifier.weight((hid / total).toFloat().coerceAtLeast(0.05f)).fillMaxHeight().glossBar(Color(0xFF7FA6D9), 0.dp))
                    }
                }
                if (hid >= 0.3) Text("Blau: + ca. " + Calc.fmt1(hid) + " GW Zusatz", fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = Color(0xFF7FA6D9), modifier = Modifier.padding(top = 3.dp))
            }
        }
        if (lastKnown == null) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) {
                Box(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFE3B341)), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    Text("Erzeugung " + Calc.fmt1(prod / 1000.0) + " GW", fontSize = 13.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = Color.Black, maxLines = 1, softWrap = false)
                }
                Text("Daten zur Last zzt. nicht bekannt", fontSize = 11.sp, color = LocalInk.current, maxLines = 1, softWrap = false, modifier = Modifier.padding(top = 3.dp))
            }
        }
        val top = MIX_GROUPS_UI.maxOf { avg(it) / prod * 100.0 }.coerceAtLeast(1.0)
        @Composable fun bar(name: String, label: String, gwOnly: Boolean = false, tint: Color? = null) {
            val pct = avg(name) / prod * 100.0
            val w = ((pct / top) * 0.78).toFloat().coerceIn(0.01f, 0.78f)
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Row(Modifier.weight(0.34f), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text(label, fontSize = 13.sp, color = LocalInk.current)
                    if ((name == "Wind" || name == "Solar") && cap != null) {
                        Spacer(Modifier.width(8.dp))
                        val capGw = if (name == "Wind") cap!!.windGw else cap!!.solarGw
                        val prodGw = avg(name) / 1000.0
                        val bz = ZoneId.of("Europe/Berlin")
                        val todayD = java.time.LocalDate.now(bz)
                        fun refAt(t: Long): Double {
                            val o = opt
                            val d = java.time.Instant.ofEpochSecond(t).atZone(bz).toLocalDate()
                            return if (o != null && !d.isBefore(todayD.minusDays(1)) && !d.isAfter(todayD)) o.gw[((t % 86400L) / 900L).toInt().coerceIn(0, 95)] else clearSkyGw(t, capGw)
                        }
                        val refGw = if (name == "Solar") {
                            if (s != null) refAt(series.t[s.coerceIn(0, n - 1)]) else series.t.map { refAt(it) }.average()
                        } else capGw
                        val night = name == "Solar" && refGw < 0.5
                        val util = if (night) 0.0 else (prodGw / refGw * 100.0).coerceIn(0.0, 100.0)
                        val st = if (night) -1 else if (name == "Solar") badgeStep(util, listOf(12.0, 25.0, 50.0, 75.0, 90.0)) else badgeStep(util, listOf(7.0, 15.0, 27.0, 40.0, 55.0))
                        GaugeBadge(if (name == "Solar") BadgeKind.SUN else BadgeKind.WIND, (util / 100.0).toFloat(), st, if (night) "0" else Calc.fmt0(util) + "%", if (name == "Solar") "vom derzeit Möglichen" else "der installierten Leistung", if (name == "Wind") 9.5.dp else 0.dp) { showCap = !showCap }
                        if (name == "Wind" && windTrend != null) TrendArrow(windTrend) { showCap = !showCap }
                    }
                    if (name == "Erdgas" && gas != null) {
                        Spacer(Modifier.width(2.dp)) // 1 mm weiter links
                        val diff = gas.avg?.let { gas.full - it }
                        val st = when { diff == null -> -1; diff >= 0.0 -> 5; diff >= -15.0 -> 3; else -> 1 }
                        GaugeBadge(BadgeKind.TANK, (gas.full / 100.0).toFloat().coerceIn(0f, 1f), st, Calc.fmt0(gas.full) + "%", "Füllstand" + (gas.delta?.let { " " + (if (it >= 0) "+" else "−") + Calc.fmt1(Math.abs(it)) + " %" } ?: "")) { showGas = !showGas }
                    }
                }
                Row(Modifier.weight(0.66f), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box(Modifier.weight(w).height(22.dp).background(tint ?: colors[name] ?: Color.Gray))
                    Text(if (gwOnly) Calc.fmt2(avg(name) / 1000.0) + " GW" else Calc.fmt1(pct) + " % · " + Calc.fmt1(avg(name) / 1000.0) + " GW" + (if (name == "Sonstige") " (Müll, Geo, Öl)" else ""), fontSize = 13.sp, color = LocalInk.current, modifier = Modifier.padding(start = 6.dp), maxLines = 1)
                    Box(Modifier.weight((1f - w).coerceAtLeast(0.01f)))
                }
            }
            if ((name == "Wind" || name == "Solar") && cap != null && showCap) {
                val capGw = if (name == "Wind") cap!!.windGw else cap!!.solarGw
                val prodGw = avg(name) / 1000.0
                Text(
                    if (name == "Wind") Calc.fmt1(prodGw) + " GW = " + Calc.fmt1(prodGw / capGw * 100.0) + " % der installierten Leistung (" + Calc.fmt0(capGw) + " GW" + (if (cap!!.estimated) ", Richtwert" else "") + ")" + (if (windTrend != null) "\n\n" + Extras.windTrendExplain() else "")
                    else Calc.fmt1(prodGw) + " GW im Verhältnis zum Optimum bei klarem Himmel zu dieser Uhr- und Jahreszeit (Installiert: " + Calc.fmt0(capGw) + " GW" + (if (cap!!.estimated) ", Richtwert" else "") + ").",
                    fontSize = 11.sp, color = LocalMuted.current, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
                )
            }
            if (name == "Erdgas" && gas != null && showGas) {
                Text(
                    "Gasspeicher Deutschland: " + Calc.fmt1(gas.full) + " % gefüllt (Stand " + gas.date.substring(8, 10) + "." + gas.date.substring(5, 7) + ".)" +
                        (gas.delta?.let { ", zum Vortag " + (if (it >= 0) "+" else "−") + Calc.fmt1(Math.abs(it)) + " Prozentpunkte" } ?: "") + (gas.avg?.let { ", Durchschnitt der letzten 5 Jahre zu dieser Zeit " + Calc.fmt1(it) + " %" } ?: "") + ". Quelle: GIE AGSI+",
                    fontSize = 11.sp, color = LocalMuted.current, modifier = Modifier.padding(start = 4.dp, bottom = 6.dp)
                )
            }
        }
        val scaleGw = (top / 100.0 * prod / 1000.0).coerceAtLeast(0.5)
        @Composable fun storage(label: String, name: String, load: String, color: Color) {
            val PUMP_GW = 6.2
            val l = (series.v[load]?.let { if (s != null) it[s.coerceIn(0, n - 1)] else it.average() } ?: 0.0) / 1000.0
            val gv = avg(name) / 1000.0
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(0.34f)) {
                    Text(label, fontSize = 13.sp, color = LocalInk.current)
                    val sub = if (name == "Batterie") cap?.battGw?.let { g -> "installiert " + Calc.fmt1(g) + " GW" + (cap?.battGwh?.let { h -> " / " + Calc.fmt1(h) + " GWh" } ?: "") }
                        else if (name == "Pumpspeicher") {
                            val now = if (l > 0.005) l else gv
                            (if (l > 0.005) "lädt " else if (gv > 0.005) "gibt ab " else "aktuell ") + Calc.fmt1(now) + " von ca. " + Calc.fmt1(PUMP_GW) + " GW (" + Calc.fmt0(now / PUMP_GW * 100.0) + " %)"
                        } else null
                    if (sub != null) Text(sub, fontSize = 10.sp, color = LocalMuted.current, lineHeight = 12.sp)
                }
                Row(Modifier.weight(0.66f), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Row(Modifier.weight(0.26f).height(16.dp)) {
                        Box(Modifier.weight(0.5f).fillMaxHeight(), contentAlignment = androidx.compose.ui.Alignment.CenterEnd) {
                            if (l > 0.005) Box(Modifier.fillMaxWidth((l / scaleGw * 0.78).toFloat().coerceIn(0.01f, 1f)).height(14.dp).background(color))
                        }
                        Box(Modifier.width(1.dp).fillMaxHeight().background(Color(0xFF6A6A6A)))
                        Box(Modifier.weight(0.5f).fillMaxHeight(), contentAlignment = androidx.compose.ui.Alignment.CenterStart) {
                            if (gv > 0.005) Box(Modifier.fillMaxWidth((gv / scaleGw * 0.78).toFloat().coerceIn(0.01f, 1f)).height(14.dp).background(color))
                        }
                    }
                    Text(
                        if (name == "Batterie") "Einsatz nicht veröffentlicht" else "in " + Calc.fmt1(l) + "/out " + Calc.fmt1(gv) + " GW · " + Calc.fmt1(avg(name) / prod * 100.0) + " %",
                        fontSize = 11.sp, color = LocalInk.current, modifier = Modifier.weight(0.74f).padding(start = 6.dp), maxLines = 1, softWrap = false
                    )
                }
            }
        }
        @Composable fun extraBar(label: String, gw: Double, farbe: Color, onClick: (() -> Unit)? = null) {
            val pctL = gw * 1000.0 / prod * 100.0
            val wL = ((pctL / top) * 0.78).toFloat().coerceIn(0.02f, 0.78f)
            val text = Calc.fmt1(pctL) + " % · " + Calc.fmt1(gw) + " GW"
            Row((if (onClick != null) Modifier.fillMaxWidth().clickable { onClick() } else Modifier.fillMaxWidth()).padding(vertical = 3.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(label, fontSize = if (label.length > 12) 12.sp else 13.sp, color = LocalInk.current, modifier = Modifier.weight(0.34f), maxLines = 1, softWrap = false)
                Row(Modifier.weight(0.66f), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    if (wL >= 0.4f) {
                        // langer Balken: Wert steht im Balken
                        Box(Modifier.weight(wL).height(22.dp).background(farbe), contentAlignment = androidx.compose.ui.Alignment.Center) {
                            Text(text, fontSize = 13.sp, color = Color.White, maxLines = 1)
                        }
                    } else {
                        Box(Modifier.weight(wL).height(22.dp).background(farbe))
                        Text(text, fontSize = 13.sp, color = LocalInk.current, modifier = Modifier.padding(start = 6.dp), maxLines = 1)
                    }
                    Box(Modifier.weight((1f - wL).coerceAtLeast(0.01f)))
                }
            }
        }
        // Vorläufige Zeit: nur Solar, Wind und Last kommen aus der Prognose, alles andere ist der letzte Messwert (mit * gekennzeichnet)
        val vorlaeufig = s != null && series.estFrom in 1..s
        // Tag-Ansicht: Anteile je Energieträger ausblenden, wenn der Stand älter als 6 Stunden ist
        val veraltet = range == 0 && System.currentTimeMillis() / 1000 - lastT > 6 * 3600L
        if (veraltet) Text("Anteile je Energieträger ausgeblendet: Daten älter als 6 Stunden.", fontSize = 12.sp, color = LocalMuted.current, modifier = Modifier.padding(top = 8.dp))
        else {
        Text("Energieträger mit Anteil an der Erzeugung", fontSize = 12.sp, color = LocalMuted.current, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
        MIX_GROUPS_UI.forEach {
            val alt = if (vorlaeufig && it != "Wind" && it != "Solar") "*" else ""
            if (it == "Pumpspeicher") storage(it + alt, it, "PumpLaden", colors[it] ?: Color.Gray)
            else if (it == "Batterie") storage("Akkuspeicher" + alt, it, "BattLaden", colors[it] ?: Color.Gray)
            else bar(it, it + alt)
        }
        }
        var showLuecke by remember { mutableStateOf(false) }
        if (series.hasTrade) {
            val gi = avg("ImportBilanz") / 1000.0
            val ge = avg("ExportBilanz") / 1000.0
            val defizit = gi >= 0.05
            val gw = if (defizit) gi else ge
            if (gw >= 0.05) {
                val farbe = if (defizit) Color(0xFF7F1734) else Color(0xFF06402B)
                extraBar("Unklassifiziert", gw, farbe) { showLuecke = true }
                if (showLuecke) androidx.compose.material3.AlertDialog(
                    onDismissRequest = { showLuecke = false },
                    confirmButton = { androidx.compose.material3.TextButton(onClick = { showLuecke = false }) { Text("OK") } },
                    title = { Text("Unklassifiziert: " + Calc.fmt1(gw) + " GW") },
                    text = {
                        Text(
                            if (defizit) "Es fehlen " + Calc.fmt1(gw) + " GW in der Bilanz. Dieser Strom kommt aus Kohle, Gas, Speichern oder dem Ausland und lässt sich aus den vorläufigen Daten nicht trennen. Echte Werte folgen, sobald Energy-Charts sie meldet. Import/Export sind hier geplante Fahrpläne, keine Messung. Mögliche Ursachen sind außerdem Akkuspeicher (Laden und Entladen werden nicht veröffentlicht; netzdienliche Akkus ab Mittelspannung kommen zusammen auf ca. 3,6 GW), Eigenverbrauch der Industrie und Messunterschiede zwischen den Quellen."
                            else "Rechnerisch ist " + Calc.fmt1(gw) + " GW mehr Erzeugung als Verbrauch und Export da. Kohle und Gas stehen vermutlich noch auf dem alten Messwert und werden schon heruntergefahren. Echte Werte folgen, sobald Energy-Charts sie meldet.",
                            fontSize = 14.sp
                        )
                    }
                )
            }
        }
        if (vorlaeufig) {
            val z = Instant.ofEpochSecond(series.t[series.estFrom - 1]).atZone(zone)
            Text(
                "* Stand " + String.format(Locale.GERMANY, "%02d:%02d Uhr", z.hour, z.minute) + ": noch nicht neu gemeldet, vom letzten Messwert übernommen. Nur Solar, Wind und Last stammen aus der Prognose.",
                fontSize = 11.sp, color = Color(0xFFE3B341), modifier = Modifier.padding(top = 4.dp)
            )
        }
        if (series.hasTrade) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF3A3A3A)))
            bar("Import", "Import", true)
            bar("Export", "Export", true)
            Text(
                "Import/Export: " + (if (series.tradeSrc == "ENTSO-E") "gemessene Flüsse (ENTSO-E) bis zur letzten Meldung, danach geplante Fahrpläne" else if (series.tradeSrc == "Fahrplan") "ENTSO-E für die vorläufigen Zeiten" + (if (Extras.xbStat.isNotBlank()) "; " + Extras.xbStat else "") else if (series.tradeSrc.startsWith("Handel")) "gehandelte Mengen (Fahrpläne), nicht der tatsächliche Stromfluss – oft höher als die echten Flüsse; die Flussdaten sind gerade nicht verfügbar" else if (series.tradeSrc.isEmpty()) "nur Saldo" else "tatsächlicher physikalischer Stromfluss") + (if (range == 1) " · Stundenmittel" else if (range == 2) " · Mittel je 2 Tage" else ""),
                fontSize = 11.sp, color = if (series.tradeSrc.startsWith("Handel")) Color(0xFFF59E1B) else LocalMuted.current
            )
            val net = (avg("Import") - avg("Export")) / 1000.0
            if (Math.abs(net) >= 0.005) extraBar(if (net >= 0) "Netto-Import" else "Netto-Export", Math.abs(net), if (net >= 0) Color(0xFF98111E) else Color(0xFF004C00))
            // Solange keine vorläufigen Punkte entstehen, steht hier der Grund (Kurzdiagnose der Fortschreibung)
            if (range == 0 && series.estFrom < 0 && Extras.mixDiag.isNotBlank()) Text("Fortschreibung: " + Extras.mixDiag, fontSize = 11.sp, color = LocalMuted.current)
        }
        if (n > 1) {
            val gelb = Color(0xFFE3B341)
            val frac = ((s ?: (n - 1)).toFloat() / (n - 1).toFloat()).coerceIn(0f, 1f)
            val gelbGroesser = frac >= 0.5f
            val zeitText = if (s == null) "" else {
                val zz = Instant.ofEpochSecond(series.t[s.coerceIn(0, n - 1)]).atZone(zone)
                when (range) {
                    0 -> String.format(Locale.GERMANY, "%02d:%02d Uhr", zz.hour, zz.minute)
                    1 -> String.format(Locale.GERMANY, "%02d.%02d. %02d:%02d Uhr", zz.dayOfMonth, zz.monthValue, zz.hour, zz.minute)
                    else -> String.format(Locale.GERMANY, "%02d.%02d.%d", zz.dayOfMonth, zz.monthValue, zz.year)
                }
            }
            Box(Modifier.fillMaxWidth()) {
                androidx.compose.material3.Slider(
                    value = (s ?: (n - 1)).toFloat(),
                    onValueChange = { sel = it.toInt().coerceIn(0, n - 1) },
                    valueRange = 0f..(n - 1).toFloat(),
                    colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = gelb, activeTrackColor = gelb, inactiveTrackColor = Color(0xFF3A3A3A))
                )
                if (zeitText.isNotEmpty()) Row(Modifier.matchParentSize().padding(horizontal = 14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Box(Modifier.weight(frac.coerceAtLeast(0.001f)).fillMaxHeight(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        if (gelbGroesser) Text(zeitText, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = Color.Black, maxLines = 1, softWrap = false)
                    }
                    Box(Modifier.weight((1f - frac).coerceAtLeast(0.001f)).fillMaxHeight(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                        if (!gelbGroesser) Text(zeitText, fontSize = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = gelb, maxLines = 1, softWrap = false)
                    }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                Text(
                    if (s == null) "Schieber: einzelnen Zeitpunkt wählen" else "Durchschnitt der Ansicht anzeigen",
                    fontSize = 12.sp, color = if (s == null) LocalMuted.current else Color(0xFFE3B341),
                    modifier = if (s == null) Modifier else Modifier.clickable { sel = null }
                )
            }
        }
        if (series.fcFrom > 0L) FcHinweis(series.fcFrom, Color(0xFFE3B341))
        if (series.estFrom >= 0) Text("Vorläufig: ab " + String.format(Locale.GERMANY, "%02d:%02d Uhr", Instant.ofEpochSecond(series.t[series.estFrom]).atZone(zone).hour, Instant.ofEpochSecond(series.t[series.estFrom]).atZone(zone).minute) + " Solar, Wind und Last aus der Energy-Charts-Prognose" + ", Import/Export aus ENTSO-E, übrige Werte vom letzten Messwert fortgeschrieben.", fontSize = 10.5.sp, color = Color(0xFFE3B341), lineHeight = 14.sp)
    }
}

private val MIX_GROUPS_UI = Extras.MIX_GROUPS

/** Kennzeichnung, wenn Wind und Solar aus der Prognose stammen. */
@Composable
fun FcHinweis(ab: Long, farbe: Color, verlauf: Boolean = false) {
    val z = Instant.ofEpochSecond(ab).atZone(java.time.ZoneId.of("Europe/Berlin"))
    Text(
        if (verlauf) String.format(Locale.GERMANY, "Ab %02d.%02d. %02d:%02d Uhr enthält der Verlauf für Wind und Solar Prognosewerte, wo die Netzbetreiber noch keine Messwerte gemeldet haben.", z.dayOfMonth, z.monthValue, z.hour, z.minute)
        else String.format(Locale.GERMANY, "PROGNOSE: Wind und Solar ab %02d.%02d. %02d:%02d Uhr. Die Netzbetreiber melden dafür noch keine Messwerte.", z.dayOfMonth, z.monthValue, z.hour, z.minute),
        fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = farbe, lineHeight = 15.sp
    )
}

/** Durchschnittliche Emission in g CO₂ je kWh (Lebenszyklus inkl. Vorkette, Deutschland; Kohle = Mittel aus Braun- und Steinkohle nach Strommengen 2025). */
private val CO2_G = mapOf(
    "Kohle" to 1065.0, "Erdgas" to 460.0, "Biomasse" to 290.0, "Wind" to 12.0, "Wasserkraft" to 12.0, "Pumpspeicher" to 86.0, "Batterie" to 55.0, "Solar" to 56.0, "Sonstige" to 500.0
)

/** Waagerechter Balken mit dezentem Glanz: Verlauf, helle Oberkante, dunkle Unterkante. */
fun Modifier.glossBar(color: Color, radius: androidx.compose.ui.unit.Dp = 6.dp): Modifier = this
    .clip(RoundedCornerShape(radius))
    .drawBehind {
        drawRect(Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(color, Color.White, 0.20f), color, androidx.compose.ui.graphics.lerp(color, Color.Black, 0.28f))))
        drawRect(Brush.verticalGradient(listOf(Color(0x40FFFFFF), Color(0x00FFFFFF))), size = Size(size.width, size.height * 0.45f))
        drawRect(Color(0x33000000), topLeft = Offset(0f, size.height - 1.5.dp.toPx()), size = Size(size.width, 1.5.dp.toPx()))
    }

/** Anteil von Solar und Erneuerbaren am aktuellen Strombedarf in Deutschland (Energy-Charts). */
@Composable
fun GridNowCard(m: MixSeries) {
    val solar = m.solarShare
    val ren = m.renShare
    val wind = m.windShare
    if (solar == null || ren == null) return
    val zone = ZoneId.of("Europe/Berlin")
    val jetzt = System.currentTimeMillis() / 1000
    fun veraltet(ts: Long) = jetzt - ts > 6 * 3600L
    fun stand(ts: Long): String {
        val z = Instant.ofEpochSecond(ts).atZone(zone)
        return (if (z.toLocalDate() != java.time.LocalDate.now(zone)) String.format(Locale.GERMANY, "%02d.%02d. ", z.dayOfMonth, z.monthValue) else "") +
            String.format(Locale.GERMANY, "%02d:%02d Uhr", z.hour, z.minute)
    }
    val neuester = maxOf(m.shareT, m.solarT, m.windT)
    SectionCard(
        title = "Anteil am Strombedarf",
        trailing = { if (!veraltet(neuester)) Text(stand(neuester) + (if (m.estFrom in 0 until m.t.size && neuester >= m.t[m.estFrom]) " (vorläufig)" else ""), fontSize = 12.sp, color = Color(0xFFD4E3D2)) },
        tile3d = true, bg = Color(0xFF24704F), borderColor = Color(0xFFE6C464), inkColor = Color(0xFFFFF1CC), mutedColor = Color(0xFFD4E3D2)
    ) {
        listOf(
            Triple("Solarstrom", solar to m.solarT, Color(0xFFF5C84A)),
            Triple("Windstrom", wind to m.windT, Color(0xFF6FA8FF)),
            Triple("Erneuerbare gesamt", ren to m.shareT, Color(0xFF8BE3A8))
        ).filter { it.second.first != null }.forEach { (label, wert, col) ->
            val pct = wert.first ?: 0.0
            val ts = wert.second
            if (veraltet(ts)) Column {
                Text(label, fontSize = 13.sp, color = LocalInk.current)
                Text("Keine aktuellen Daten, letzter Stand: " + stand(ts), fontSize = 12.sp, color = LocalMuted.current, lineHeight = 16.sp)
            } else Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.Bottom) {
                    Text(if (neuester - ts > 3600L) "$label (${stand(ts)})" else label, fontSize = 13.sp, color = LocalInk.current, modifier = Modifier.weight(1f))
                    Text(Calc.fmt1(pct), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = col)
                    Text(" %", fontSize = 13.sp, color = LocalMuted.current, modifier = Modifier.padding(bottom = 4.dp))
                }
                // Messbalken im 3D-Stil: dunkle Rinne mit Goldrand, Füllung mit Verlauf und Glanz
                val gold = androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFFFFF3BD), Color(0xFF8A6418)))
                Box(
                    Modifier.fillMaxWidth().height(18.dp).clip(RoundedCornerShape(9.dp)).background(Color(0xCC06150E))
                        .border(1.5.dp, gold, RoundedCornerShape(9.dp)).padding(2.dp)
                ) {
                    Box(
                        Modifier.fillMaxWidth(fraction = (pct / 100.0).toFloat().coerceIn(0.02f, 1f)).fillMaxHeight().clip(RoundedCornerShape(7.dp))
                            .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(col, Color.White, 0.35f), col, androidx.compose.ui.graphics.lerp(col, Color.Black, 0.35f))))
                    ) {
                        Box(Modifier.fillMaxWidth().height(5.dp).padding(horizontal = 4.dp).padding(top = 1.dp).clip(RoundedCornerShape(3.dp)).background(Color(0x55FFFFFF)))
                    }
                }
            }
        }
        if (m.fcFrom > 0L && neuester >= m.fcFrom) FcHinweis(m.fcFrom, LocalInk.current)
        if (ren > 100.0 && !veraltet(m.shareT)) Text("Über 100 %: Es wird mehr erneuerbarer Strom erzeugt als gerade verbraucht wird.", fontSize = 11.sp, color = LocalInk.current, lineHeight = 15.sp)
    }
}

/**
 * Eine Tageskachel: Leistungskurve (gemeinsame Skala für alle Tage) und Temperaturverlauf.
 * [k] = Index des Tages in [f]; Skalen kommen von außen, damit die Tage vergleichbar sind.
 */
@Composable
fun DayCard(f: Forecast, k: Int, topW: Double, stepW: Double, tMin: Double, tMax: Double, base: Color) {
    val d = f.days[k]
    val dark = base.luminance() > 0.25f
    val ink = if (dark) Color(0xFF2B1600) else Color.White
    val muted = if (dark) Color(0xFF4A2D0C) else Color(0xFFFFF1DE)
    val tempCol = if (dark) Color(0xFF0E2F4F) else Color(0xFF10263D)
    val shape = RoundedCornerShape(14.dp)
    val hs = (d.start until d.end).mapNotNull { f.hours.getOrNull(it) }
    val tLo = hs.minOfOrNull { it.temp }
    val tHi = hs.maxOfOrNull { it.temp }
    val rel = k - f.todayIndex
    Column(
        Modifier.fillMaxWidth().tile3dBackground(base, 0.22f).padding(start = 14.dp, top = 12.dp, end = 19.dp, bottom = 21.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                (if (rel in -2..1) dayName(rel, d.date).uppercase(Locale.GERMAN) + " · " else "") + Calc.weekday(d.date) + " " + Calc.dm(d.date),
                fontSize = 13.sp, letterSpacing = 0.6.sp, color = muted, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
            )
            Text(Calc.fmt1(d.kwh), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = ink)
            Text(" kWh", fontSize = 13.sp, color = muted, modifier = Modifier.padding(start = 2.dp, end = 10.dp, top = 8.dp))
            WeatherIcon(Extras.kindOf(d))
        }
        Text(
            "Spitze " + Calc.fmt1(d.peak / 1000.0) + " kW gegen " + d.peakHour + " Uhr" +
                (d.sunH?.let { " · Sonne " + Calc.fmt1(it) + " h" } ?: "") +
                (d.cloudAvg?.let { " · Wolken " + Calc.fmt0(it) + " %" } ?: "") +
                (if (d.rainMm >= 0.1) " · Regen " + Calc.fmt1(d.rainMm) + " mm" else "") +
                (if (tLo != null && tHi != null) " · " + Calc.fmt0(tLo) + " bis " + Calc.fmt0(tHi) + " °C" else ""),
            fontSize = 12.sp, color = muted, lineHeight = 16.sp
        )
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("▇ Leistung (kW, links)", fontSize = 11.sp, color = muted)
            Text("━ Temperatur (°C, rechts)", fontSize = 11.sp, color = tempCol, fontWeight = FontWeight.SemiBold)
        }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val tick = remember(density, muted) {
            android.graphics.Paint().apply {
                isAntiAlias = true; color = muted.toArgb(); textSize = with(density) { 10.5.sp.toPx() }
            }
        }
        val tickTemp = remember(density, tempCol) {
            android.graphics.Paint().apply {
                isAntiAlias = true; color = tempCol.toArgb(); textSize = with(density) { 10.5.sp.toPx() }; isFakeBoldText = true
            }
        }
        var selH by remember(k) { mutableStateOf<Int?>(null) }
        Canvas(Modifier.fillMaxWidth().height(180.dp)) {
            val w = size.width
            val h = size.height
            val ml = 24.dp.toPx()
            val mr = 22.dp.toPx()
            val mt = 8.dp.toPx()
            val mb = 22.dp.toPx()
            val iw = w - ml - mr
            val ih = h - mt - mb
            val nc = drawContext.canvas.nativeCanvas
            val lo = 4
            val hi = 22
            fun xOf(o: Int): Float = ml + (o - lo).toFloat() / (hi - lo) * iw
            fun yP(v: Double): Float = mt + ih - (v / topW * ih).toFloat()
            val span = (tMax - tMin).coerceAtLeast(4.0)
            fun yT(v: Double): Float = mt + ih - ((v - tMin) / span * ih).toFloat()
            // Raster und linke Achse (Watt)
            var gv = 0.0
            tick.textAlign = android.graphics.Paint.Align.RIGHT
            while (gv <= topW + 0.001) {
                drawLine(
                    color = muted.copy(alpha = if (gv == 0.0) 0.6f else 0.25f), start = Offset(ml, yP(gv)), end = Offset(w - mr, yP(gv)),
                    strokeWidth = 1.dp.toPx()
                )
                nc.drawText(if (stepW >= 1000.0) Calc.fmt0(gv / 1000.0) else Calc.fmt1(gv / 1000.0), ml - 4.dp.toPx(), yP(gv) + 4.dp.toPx(), tick)
                gv += stepW
            }
            // Rechte Achse (Temperatur): Mitte und Ränder
            tickTemp.textAlign = android.graphics.Paint.Align.LEFT
            nc.drawText(Calc.fmt0(tMin + span), w - mr + 4.dp.toPx(), mt + 10.dp.toPx(), tickTemp)
            nc.drawText(Calc.fmt0(tMin), w - mr + 4.dp.toPx(), mt + ih, tickTemp)
            // Stundenmarken
            tick.textAlign = android.graphics.Paint.Align.CENTER
            for (hh in intArrayOf(6, 9, 12, 15, 18, 21)) nc.drawText(hh.toString(), xOf(hh), h - 5.dp.toPx(), tick)
            // Leistung
            val area = Path()
            val line = Path()
            var first = true
            for ((idx, x) in hs.withIndex()) {
                val o = idx
                if (o < lo || o > hi) continue
                val px = xOf(o)
                val py = yP(x.power)
                if (first) { line.moveTo(px, py); area.moveTo(px, yP(0.0)); area.lineTo(px, py); first = false }
                else { line.lineTo(px, py); area.lineTo(px, py) }
            }
            if (!first) {
                area.lineTo(xOf(minOf(hi, hs.size - 1)), yP(0.0))
                area.close()
                drawPath(area, color = Color.White.copy(alpha = if (dark) 0.45f else 0.30f))
                drawPath(line, color = if (dark) Color(0xFF2B1600) else Color.White, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
            // Temperatur
            val tl = Path()
            var tf = true
            for ((idx, x) in hs.withIndex()) {
                if (idx < lo || idx > hi) continue
                val px = xOf(idx)
                val py = yT(x.temp)
                if (tf) { tl.moveTo(px, py); tf = false } else tl.lineTo(px, py)
            }
            if (!tf) drawPath(tl, color = tempCol, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 6f))))
            selH?.let { o ->
                if (o in lo..hi && o < hs.size) {
                    val px = xOf(o)
                    drawLine(ink, Offset(px, mt), Offset(px, mt + ih), strokeWidth = 1.5.dp.toPx())
                    drawCircle(ink, 4.dp.toPx(), Offset(px, yP(hs[o].power)))
                }
            }
        }
        val sLo = 4
        val sHi = minOf(22, hs.size - 1)
        if (sHi > sLo) {
            val pk = hs.indexOfFirst { it.hour == d.peakHour }.coerceIn(sLo, sHi)
            androidx.compose.material3.Slider(
                value = (selH ?: pk).toFloat(),
                onValueChange = { selH = Math.round(it).coerceIn(sLo, sHi) },
                valueRange = sLo.toFloat()..sHi.toFloat(),
                steps = sHi - sLo - 1,
                colors = androidx.compose.material3.SliderDefaults.colors(
                    thumbColor = ink, activeTrackColor = ink, inactiveTrackColor = muted.copy(alpha = 0.35f),
                    activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent
                )
            )
            val sh = selH?.let { hs.getOrNull(it) }
            Text(
                if (sh != null) (sh.hour - 1).toString() + "–" + sh.hour + " Uhr · " + Calc.fmt2(sh.power / 1000.0) + " kW · " + Calc.fmt0(sh.temp) + " °C · Wolken " + Calc.fmt0(sh.cloud) + " %" +
                    (if (sh.precip >= 0.1) " · Regen " + Calc.fmt1(sh.precip) + " mm" else "")
                else "Schieber: einzelne Stunde anzeigen",
                fontSize = 12.sp, color = muted, lineHeight = 16.sp
            )
        }
    }
}

private const val PROFILE_ROWS = 28 // 0 bis 14 km in 500-m-Schritten

private fun profileCloudAt(d: ProfileData, i: Int, hm: Double): Double {
    if (!d.hasLevels) {
        val v = if (hm < 2000.0) d.low[i] else if (hm < 6000.0) d.mid[i] else d.high[i]
        return if (v.isNaN()) 0.0 else v
    }
    val g = d.gh[i]
    val c = d.cc[i]
    val idx = g.indices.filter { !g[it].isNaN() && !c[it].isNaN() }
    if (idx.isEmpty()) return 0.0
    if (hm <= g[idx.first()]) return c[idx.first()]
    if (hm >= g[idx.last()]) return c[idx.last()]
    for (k in 0 until idx.size - 1) {
        val a = idx[k]
        val b = idx[k + 1]
        if (hm <= g[b]) {
            val span = g[b] - g[a]
            val f = if (span <= 0.0) 0.0 else (hm - g[a]) / span
            return c[a] + (c[b] - c[a]) * f
        }
    }
    return c[idx.last()]
}

/** Niederschlag (mm/h, geglättet) und Wolkenprofil 0 bis 14 km in Wetterkarten-Optik: Tagesköpfe, Tag/Nacht-Bänder, seitlich verschiebbar. */
@Composable
fun ProfileCard(d: ProfileData?, failed: Boolean, lat: Double, lon: Double, temps: Map<String, Double> = emptyMap(), winds: Map<String, Double> = emptyMap()) {
    SectionCard(
        title = "Niederschlag, Temperatur, Wolken und Wind",
        tile3d = true, bevel = true, bg = Color(0xFF5E7A1A), borderColor = Color(0xFFF0D58A), inkColor = Color(0xFFFFF1CC), mutedColor = Color(0xFFE6E8BE)
    ) {
        if (d == null || d.time.isEmpty()) {
            Text(if (failed) "Daten gerade nicht erreichbar." else "Lade Daten …", fontSize = 13.sp, color = LocalMuted.current)
            return@SectionCard
        }
        val n = d.time.size
        var sel by remember(d) { mutableStateOf<Int?>(null) }
        val grid = remember(d) { Array(n) { i -> DoubleArray(PROFILE_ROWS) { r -> profileCloudAt(d, i, (r + 0.5) * 500.0) } } }
        val nowIdx = remember(d) {
            val z = try { ZoneId.of(d.timezone) } catch (e: Exception) { ZoneId.systemDefault() }
            val key = java.time.LocalDateTime.now(z).toString().substring(0, 13)
            d.time.indexOfFirst { it.startsWith(key) }
        }
        val todayStr = remember(d) { if (nowIdx >= 0) d.time[nowIdx].substring(0, 10) else "" }
        // Tag/Nacht: je Datum Sonnenaufgang und -untergang in Spalteneinheiten
        val bands = remember(d, lat, lon) {
            d.time.map { it.substring(0, 10) }.distinct().mapNotNull { dt ->
                val i0 = d.time.indexOfFirst { it.startsWith(dt) }
                fun mins(s: String) = s.substring(0, 2).toInt() * 60f + s.substring(3, 5).toInt()
                Calc.sunTimes(lat, lon, d.timezone, java.time.LocalDate.parse(dt))?.let { (i0 + mins(it.first) / 60f) to (i0 + mins(it.second) / 60f) }
            }
        }
        val rainRaw = d.rain.filter { !it.isNaN() }.maxOrNull() ?: 0.0
        val rainTop = when {
            rainRaw <= 1.0 -> 1.0
            rainRaw <= 2.0 -> 2.0
            rainRaw <= 5.0 -> 5.0
            else -> Math.ceil(rainRaw / 5.0) * 5.0
        }
        val rainStep = if (rainTop <= 5.0) 1.0 else 5.0
        val rainTotal = d.rain.filter { !it.isNaN() }.sum()
        val panel = Color(0xFF1E2208)
        val dayBand = Color(0xFF3F4F12)
        val ink = 0xFFFFF1CC.toInt()
        val lo = Color(0xFF3E77B6)
        val hi = Color(0xFF000000)
        val tempArr = remember(d, temps) { DoubleArray(n) { i -> temps[d.time[i].substring(0, 13)] ?: Double.NaN } }
        val tvAll = tempArr.filter { !it.isNaN() }
        val tLoAll = if (tvAll.isEmpty()) 0.0 else Math.floor(tvAll.min()) - 1
        val tHiAll = if (tvAll.isEmpty()) 1.0 else Math.ceil(tvAll.max()) + 1
        val heatImg = remember(d) {
            val bmp = android.graphics.Bitmap.createBitmap(n, PROFILE_ROWS, android.graphics.Bitmap.Config.ARGB_8888)
            for (i in 0 until n) for (r in 0 until PROFILE_ROWS) {
                val v = (grid[i][r] / 100.0).toFloat().coerceIn(0f, 1f)
                bmp.setPixel(i, PROFILE_ROWS - 1 - r, androidx.compose.ui.graphics.lerp(lo, hi, Math.pow(v.toDouble(), 0.85).toFloat()).toArgb())
            }
            bmp.asImageBitmap()
        }
        val windArr = remember(d, winds) { DoubleArray(n) { i -> winds[d.time[i].substring(0, 13)]?.let { Extras.bft(it).toDouble() } ?: Double.NaN } }
        val hasWind = windArr.any { !it.isNaN() }
        val windCol = Color(0xFF0B5E2E)
        val colW = 11.dp
        val hdrH = 44.dp
        val rainH = 140.dp
        val labH = 22.dp
        val gap = 10.dp
        val heatH = 240.dp
        val totalH = hdrH + rainH + labH + gap + heatH + labH
        val scroll = androidx.compose.foundation.rememberScrollState()
        val density = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.runtime.LaunchedEffect(d, nowIdx) {
            val start = (maxOf(nowIdx, 0) - 2).coerceAtLeast(0)
            scroll.scrollTo((start * with(density) { colW.toPx() }).toInt())
        }

        Text(
            "Regen in " + (n / 24) + " Tagen insgesamt " + Calc.fmt1(rainTotal) + " mm",
            fontSize = 12.sp, color = LocalMuted.current
        )
        Row(Modifier.fillMaxWidth().layout { measurable, c ->
            // über den Kartenrand hinaus verbreitern: je 10 dp links und rechts mehr Platz für die Grafik
            val extra = 20.dp.roundToPx()
            val pl = measurable.measure(c.copy(minWidth = c.maxWidth + extra, maxWidth = c.maxWidth + extra))
            layout(c.maxWidth, pl.height) { pl.place(-extra / 2, 0) }
        }) {
            // feste Achsen links, mit gedrehtem Titel
            Canvas(Modifier.size(width = 44.dp, height = totalH)) {
                val white = android.graphics.Paint().apply { isAntiAlias = true; color = 0xFFFFF1CC.toInt(); textSize = 12.sp.toPx(); textAlign = android.graphics.Paint.Align.RIGHT }
                val title = android.graphics.Paint().apply { isAntiAlias = true; color = 0xFFFFF1CC.toInt(); textSize = 12.sp.toPx(); textAlign = android.graphics.Paint.Align.CENTER }
                val nc = drawContext.canvas.nativeCanvas
                val r0 = hdrH.toPx()
                val rh = rainH.toPx()
                val h0 = r0 + rh + labH.toPx() + gap.toPx()
                val hh = heatH.toPx()
                var v = 0.0
                while (v <= rainTop + 0.001) {
                    val y = r0 + rh - (v / rainTop * rh).toFloat()
                    nc.drawText(Calc.fmt0(v), size.width - 4.dp.toPx(), y + 4.dp.toPx(), white)
                    v += rainStep
                }
                for (km in 0..14 step 2) {
                    nc.drawText("$km", size.width - 4.dp.toPx(), h0 + hh - km * 2 * (hh / PROFILE_ROWS) + 4.dp.toPx(), white)
                }
                nc.save()
                nc.rotate(-90f, 12.dp.toPx(), r0 + rh / 2)
                nc.drawText("Niederschlag (mm/h)", 12.dp.toPx(), r0 + rh / 2 + 4.dp.toPx(), title)
                nc.restore()
                nc.save()
                nc.rotate(-90f, 12.dp.toPx(), h0 + hh / 2)
                nc.drawText("Höhe (km)", 12.dp.toPx(), h0 + hh / 2 + 4.dp.toPx(), title)
                nc.restore()
            }
            Box(Modifier.weight(1f).horizontalScroll(scroll)) {
                Canvas(
                    Modifier.size(width = colW * n, height = totalH)
                        .pointerInput(d) {
                            detectTapGestures { o -> sel = (o.x / colW.toPx()).toInt().coerceIn(0, n - 1) }
                        }
                ) {
                    val cw = colW.toPx()
                    val w = cw * n
                    val r0 = hdrH.toPx()
                    val rh = rainH.toPx()
                    val lh = labH.toPx()
                    val h0 = r0 + rh + lh + gap.toPx()
                    val hh = heatH.toPx()
                    val cellH = hh / PROFILE_ROWS
                    val nc = drawContext.canvas.nativeCanvas
                    fun paint(c: Int, sp: Float, bold: Boolean = false) = android.graphics.Paint().apply {
                        isAntiAlias = true; color = c; textSize = sp.sp.toPx(); textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = bold
                    }
                    val tick = paint(ink, 12f)
                    val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3f, 6f))

                    // Tagesköpfe
                    val dates = d.time.map { it.substring(0, 10) }.distinct()
                    for (dt in dates) {
                        val a = d.time.indexOfFirst { it.startsWith(dt) }
                        val b = d.time.indexOfLast { it.startsWith(dt) } + 1
                        val cx = (a + b) / 2f * cw
                        val col = if (dt == todayStr) 0xFFFFD75F.toInt() else ink
                        val dn = java.time.LocalDate.parse(dt).dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.GERMAN)
                        nc.drawText(dn, cx, 18.dp.toPx(), paint(col, 15f))
                        nc.drawText(Calc.dm(dt).trimEnd('.'), cx, 36.dp.toPx(), paint(col, 15f))
                    }

                    // Niederschlag-Feld mit Tag/Nacht-Bändern
                    // Tageslicht-Verlauf: Nacht schwarz, zum Sonnenaufgang grau, orange, mittags gelb, abends wieder zurück
                    fun skyAt(x: Float): Color {
                        var f = 0f
                        for ((s0, s1) in bands) {
                            val a0 = s0 - 1.2f; val a1 = s1 + 1.2f
                            if (x in a0..a1) f = maxOf(f, Math.sin(Math.PI * (x - a0) / (a1 - a0)).toFloat())
                        }
                        val stops = listOf(0f to Color(0xFF07070A), 0.2f to Color(0xFF3A3A3E), 0.45f to Color(0xFF9A4A10), 0.75f to Color(0xFFD9791A), 1f to Color(0xFFF2B53A))
                        for (k in 1 until stops.size) if (f <= stops[k].first) {
                            val (f0, c0) = stops[k - 1]; val (f1, c1) = stops[k]
                            return androidx.compose.ui.graphics.lerp(c0, c1, (f - f0) / (f1 - f0))
                        }
                        return stops.last().second
                    }
                    val sl = 0.25f
                    var sx = 0f
                    while (sx < n) {
                        drawRect(skyAt(sx + sl / 2), Offset(sx * cw, r0), Size(sl * cw + 1f, rh))
                        sx += sl
                    }
                    var gv = 0.0
                    while (gv <= rainTop + 0.001) {
                        val y = r0 + rh - (gv / rainTop * rh).toFloat()
                        drawLine(Color(0x88FFFFFF), Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx(), pathEffect = if (gv > 0.0) dash else null)
                        gv += rainStep
                    }
                    val base = r0 + rh
                    val pts = (0 until n).map { i ->
                        val r = d.rain[i].let { if (it.isNaN()) 0.0 else it }
                        Offset((i + 0.5f) * cw, base - (r / rainTop * rh).toFloat().coerceIn(0f, rh))
                    }
                    val line = Path()
                    line.moveTo(0f, pts[0].y)
                    line.lineTo(pts[0].x, pts[0].y)
                    for (i in 1 until n) {
                        val mx = (pts[i - 1].x + pts[i].x) / 2f
                        line.cubicTo(mx, pts[i - 1].y, mx, pts[i].y, pts[i].x, pts[i].y)
                    }
                    line.lineTo(w, pts[n - 1].y)
                    val area = Path()
                    area.addPath(line)
                    area.lineTo(w, base)
                    area.lineTo(0f, base)
                    area.close()
                    // Farbe nach Regenstärke: wenig = hellblau, viel = dunkelblau (Höhe im Feld = mm/h)
                    fun fr(v: Double) = (1.0 - v / rainTop).toFloat().coerceIn(0f, 1f)
                    val rainStops = listOf(
                        fr(8.0) to Color(0xFF0B2A7A), fr(4.0) to Color(0xFF123F9E), fr(2.0) to Color(0xFF2468CC),
                        fr(0.7) to Color(0xFF5AA6EE), fr(0.0) to Color(0xFFBFE4FF)
                    ).sortedBy { it.first }.let { l -> l.filterIndexed { i, x -> i == 0 || x.first > l[i - 1].first } }
                    val rainBrush = androidx.compose.ui.graphics.Brush.verticalGradient(
                        colorStops = (if (rainStops.first().first > 0f) listOf(0f to rainStops.first().second) else emptyList<Pair<Float, Color>>()).plus(rainStops).toTypedArray(),
                        startY = r0, endY = base
                    )
                    drawPath(area, rainBrush)
                    drawPath(line, Color(0xFFEAF6FF), style = Stroke(width = 1.4.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))

                    // Wetter-Symbole: Schnee (Regen bei bis 0,5 °C), Starkregen (ab 4 mm/h), Sturm (ab Windstärke 8)
                    run {
                        val ip = android.graphics.Paint().apply { isAntiAlias = true; textSize = 15.sp.toPx(); textAlign = android.graphics.Paint.Align.CENTER }
                        fun runs(pred: (Int) -> Boolean): List<Float> {
                            val out = ArrayList<Float>(); var i = 0
                            while (i < n) {
                                if (pred(i)) { var j = i; while (j + 1 < n && pred(j + 1)) j++; out.add((i + j + 1) / 2f); i = j + 1 } else i++
                            }
                            return out
                        }
                        fun rainAt(i: Int) = d.rain[i].let { if (it.isNaN()) 0.0 else it }
                        val snow = runs { rainAt(it) > 0.1 && !tempArr[it].isNaN() && tempArr[it] <= 0.5 }
                        val heavy = runs { rainAt(it) >= 4.0 && !(!tempArr[it].isNaN() && tempArr[it] <= 0.5) }
                        val storm = runs { !windArr[it].isNaN() && windArr[it] >= 8.0 }
                        val iy = r0 + 20.dp.toPx()
                        fun badge(sym: String, cx: Float, yy: Float) {
                            val bw = 24.dp.toPx()
                            val tl0 = Offset(cx * cw - bw / 2, yy - 17.dp.toPx())
                            drawRoundRect(Color(0xE6140F04), tl0, Size(bw, 24.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()))
                            drawRoundRect(Color(0xFFE6C464), tl0, Size(bw, 24.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()), style = Stroke(1.2.dp.toPx()))
                            nc.drawText(sym, cx * cw, yy, ip)
                        }
                        // Mondphase einmal pro Nacht, in der Nachtmitte (Nordhalbkugel, Reihenfolge der Emojis)
                        run {
                            val zid = try { ZoneId.of(d.timezone) } catch (e: Exception) { ZoneId.systemDefault() }
                            val moons = listOf("🌑", "🌒", "🌓", "🌔", "🌕", "🌖", "🌗", "🌘")
                            val segs = ArrayList<Pair<Float, Float>>()
                            var prev = 0f
                            for ((s0, s1) in bands.sortedBy { it.first }) { if (s0 > prev) segs.add(prev to s0); prev = maxOf(prev, s1) }
                            if (prev < n) segs.add(prev to n.toFloat())
                            val mp = android.graphics.Paint().apply { isAntiAlias = true; textSize = 17.sp.toPx(); textAlign = android.graphics.Paint.Align.CENTER }
                            val pp = android.graphics.Paint().apply { isAntiAlias = true; textSize = 10.sp.toPx(); color = 0xFFD8D8D8.toInt(); textAlign = android.graphics.Paint.Align.LEFT }
                            for ((x0, x1) in segs) {
                                if (x1 - x0 < 5f) continue
                                val mid = (x0 + x1) / 2f
                                val idx = mid.toInt().coerceIn(0, n - 1)
                                val epochDays = try {
                                    java.time.LocalDateTime.parse(d.time[idx] + (if (d.time[idx].length == 13) ":00" else "")).atZone(zid).toEpochSecond() / 86400.0
                                } catch (e: Exception) { continue }
                                val age = ((epochDays - 10962.7597) % 29.530588 + 29.530588) % 29.530588  // Tage seit Neumond (6.1.2000 18:14 UTC)
                                // Mond ein paar mm rechts neben die Tagestrennlinie (0 Uhr) setzen, sonst Nachtmitte
                                val null0 = (x0.toInt()..minOf(x1.toInt(), n - 1)).firstOrNull { it > 0 && d.time[it].substring(11, 13) == "00" }
                                val mondX = if (null0 != null) null0 * cw + 24.dp.toPx() else mid * cw
                                nc.drawText(moons[((age / 29.530588 * 8) + 0.5).toInt() % 8], mondX, r0 + 24.dp.toPx(), mp)
                                // Beleuchteter Anteil der Mondscheibe, Pfeil: ↑ zunehmend, ↓ abnehmend
                                val hell = (1.0 - kotlin.math.cos(2.0 * Math.PI * age / 29.530588)) / 2.0 * 100.0
                                nc.drawText(Calc.fmt0(hell) + " %" + (if (age < 29.530588 / 2) " ↑" else " ↓"), mondX + 13.dp.toPx(), r0 + 22.dp.toPx(), pp)
                            }
                        }
                        snow.forEach { badge("❄️", it, iy) }
                        heavy.forEach { badge("🌧️", it, iy) }
                        storm.forEach { badge("💨", it, iy + 30.dp.toPx()) }
                    }

                    // Temperaturkurve (geglättet) über dem Regenfeld
                    val tv = tempArr.filter { !it.isNaN() }
                    if (tv.size > 3) {
                        val sm = DoubleArray(n) { i ->
                            var sum = 0.0; var c = 0
                            for (j in maxOf(0, i - 2)..minOf(n - 1, i + 2)) if (!tempArr[j].isNaN()) { sum += tempArr[j]; c++ }
                            if (c > 0) sum / c else Double.NaN
                        }
                        val tLo = tLoAll
                        val tHi = tHiAll
                        fun ty(t: Double) = r0 + rh * 0.92f - ((t - tLo) / (tHi - tLo) * rh * 0.84f).toFloat()
                        val tp = (0 until n).filter { !sm[it].isNaN() }.map { Offset((it + 0.5f) * cw, ty(sm[it])) }
                        val tl = Path()
                        tl.moveTo(tp[0].x, tp[0].y)
                        for (i in 1 until tp.size) {
                            val mx = (tp[i - 1].x + tp[i].x) / 2f
                            tl.cubicTo(mx, tp[i - 1].y, mx, tp[i].y, tp[i].x, tp[i].y)
                        }
                        drawPath(tl, Color(0xCC000000), style = Stroke(width = 4.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        drawPath(tl, Color(0xFFFFF1CC), style = Stroke(width = 2.2.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        val tPaint = paint(0xFFFFC24A.toInt(), 12f, true)
                        val belegt = ArrayList<androidx.compose.ui.geometry.Rect>()
                        fun tLabel(txt: String, x0: Float, y: Float) {
                            val x = x0.coerceIn(20.dp.toPx(), w - 20.dp.toPx())
                            tPaint.style = android.graphics.Paint.Style.FILL; tPaint.textSize = 14.sp.toPx(); tPaint.color = 0xFFFFE9A0.toInt()
                            val tw = tPaint.measureText(txt)
                            val ph = 10.dp.toPx(); val pv = 11.dp.toPx()
                            val tl0 = Offset(x - tw / 2 - ph / 2, y - pv - 4.dp.toPx())
                            val sz = Size(tw + ph, pv + 8.dp.toPx())
                            // Überlappende Schilder (z. B. Tiefstwert um 23 und 0 Uhr) nur einmal zeichnen
                            val feld = androidx.compose.ui.geometry.Rect(tl0, sz)
                            if (belegt.any { it.overlaps(feld) }) return
                            belegt.add(feld)
                            drawRoundRect(Color(0xE6140F04), tl0, sz, androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()))
                            drawRoundRect(Color(0xFFE6C464), tl0, sz, androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()), style = Stroke(1.2.dp.toPx()))
                            nc.drawText(txt, x, y + 1.dp.toPx(), tPaint)
                        }
                        for (dt in dates) {
                            val ids = (0 until n).filter { d.time[it].startsWith(dt) && !sm[it].isNaN() }
                            if (ids.isEmpty()) continue
                            val iMax = ids.maxByOrNull { sm[it] }!!
                            val iMin = ids.minByOrNull { sm[it] }!!
                            tLabel(Calc.fmt0(sm[iMax]) + "°", (iMax + 0.5f) * cw, ty(sm[iMax]) - 12.dp.toPx())
                            if (iMin != iMax) tLabel(Calc.fmt0(sm[iMin]) + "°", (iMin + 0.5f) * cw, ty(sm[iMin]) + 26.dp.toPx())
                        }
                    }

                    // Wolken-Wärmebild (weich interpoliert)
                    drawImage(heatImg, dstOffset = androidx.compose.ui.unit.IntOffset(0, h0.toInt()), dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), hh.toInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
                    for (km in 2..14 step 2) {
                        val y = h0 + hh - km * 2 * cellH
                        drawLine(Color(0x33FFFFFF), Offset(0f, y), Offset(w, y), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                    }

                    // Windstärke (Bft 0-12, geglättet) im Wolkenfeld
                    if (hasWind) {
                        val ws = DoubleArray(n) { i ->
                            var sum = 0.0; var c = 0
                            for (j in maxOf(0, i - 1)..minOf(n - 1, i + 1)) if (!windArr[j].isNaN()) { sum += windArr[j]; c++ }
                            if (c > 0) sum / c else Double.NaN
                        }
                        val wp = (0 until n).filter { !ws[it].isNaN() }.map { Offset((it + 0.5f) * cw, h0 + hh - (ws[it] / 12.0 * hh).toFloat().coerceIn(0f, hh)) }
                        if (wp.size > 1) {
                            val wl = Path()
                            wl.moveTo(wp[0].x, wp[0].y)
                            for (i in 1 until wp.size) {
                                val mx = (wp[i - 1].x + wp[i].x) / 2f
                                wl.cubicTo(mx, wp[i - 1].y, mx, wp[i].y, wp[i].x, wp[i].y)
                            }
                            drawPath(wl, Color(0xAA000000), style = Stroke(width = 4.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
                            drawPath(wl, Color(0xFFFFE600), style = Stroke(width = 2.2.dp.toPx(), join = androidx.compose.ui.graphics.StrokeJoin.Round))
                        }
                    }

                    // Achsen: Stundenmarken unter beiden Feldern, Tagesgrenzen
                    for ((axisY, top) in listOf(base to r0, (h0 + hh) to h0)) {
                        drawLine(Color(0xFFFFF1CC), Offset(0f, axisY), Offset(w, axisY), strokeWidth = 1.dp.toPx())
                        for (i in 0 until n) {
                            val hr = d.time[i].substring(11, 13).toInt()
                            if (hr % 3 == 0) {
                                val x = i * cw
                                drawLine(Color(0xFFFFF1CC), Offset(x, axisY), Offset(x, axisY + 7.dp.toPx()), strokeWidth = 1.dp.toPx())
                                val lab = when (hr) { 6 -> "06"; 12 -> "12"; 18 -> "18"; 0 -> Calc.weekday(d.time[i].substring(0, 10)); else -> null }
                                if (lab != null) nc.drawText(lab, x, axisY + 19.dp.toPx(), tick)
                            }
                        }
                        for (i in 1 until n) {
                            if (d.time[i].substring(11, 13) == "00") drawLine(Color(0x66FFFFFF), Offset(i * cw, top), Offset(i * cw, axisY), strokeWidth = 1.dp.toPx())
                        }
                    }
                    // Jetzt und Auswahl über beide Felder
                    if (nowIdx >= 0) {
                        val x = (nowIdx + 0.5f) * cw
                        val de = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 7f))
                        drawLine(Color(0xFFE5304A), Offset(x, r0), Offset(x, base), strokeWidth = 2.dp.toPx(), pathEffect = de)
                        drawLine(Color(0xFFE5304A), Offset(x, h0), Offset(x, h0 + hh), strokeWidth = 2.dp.toPx(), pathEffect = de)
                    }
                    sel?.let { s ->
                        val x = (s + 0.5f) * cw
                        drawLine(Color.White, Offset(x, r0), Offset(x, base), strokeWidth = 2.dp.toPx())
                        drawLine(Color.White, Offset(x, h0), Offset(x, h0 + hh), strokeWidth = 2.dp.toPx())
                    }
                }
            }
            // eine gemeinsame Achsenspalte rechts: Temperatur oben, Wind unten (verschiedene Höhen, daher passt beides in eine Spalte)
            Box(Modifier.size(width = 36.dp, height = totalH)) {
            if (hasWind) Canvas(Modifier.fillMaxSize()) {
                val wpt = android.graphics.Paint().apply { isAntiAlias = true; color = 0xFF03321A.toInt(); textSize = 11.sp.toPx(); textAlign = android.graphics.Paint.Align.LEFT; isFakeBoldText = true }
                val nc = drawContext.canvas.nativeCanvas
                val h0 = hdrH.toPx() + rainH.toPx() + labH.toPx() + gap.toPx()
                val hh = heatH.toPx()
                fun windText(txt: String, x: Float, y: Float) {
                    wpt.style = android.graphics.Paint.Style.STROKE; wpt.strokeWidth = 3.dp.toPx(); wpt.strokeJoin = android.graphics.Paint.Join.ROUND; wpt.color = 0xCC000000.toInt()
                    nc.drawText(txt, x, y, wpt)
                    wpt.style = android.graphics.Paint.Style.FILL; wpt.color = 0xFFFFE600.toInt()
                    nc.drawText(txt, x, y, wpt)
                }
                for (b in 0..12 step 2) {
                    val y = h0 + hh - (b / 12f * hh)
                    windText("$b", 4.dp.toPx(), y + 4.dp.toPx())
                }
                nc.save()
                nc.rotate(90f, 24.dp.toPx(), h0 + hh / 2)
                wpt.textAlign = android.graphics.Paint.Align.CENTER
                windText("Wind (Bft)", 24.dp.toPx(), h0 + hh / 2 + 4.dp.toPx())
                nc.restore()
            }
            if (tvAll.size > 3) Canvas(Modifier.fillMaxSize()) {
                val tp = android.graphics.Paint().apply { isAntiAlias = true; color = 0xFFFFC24A.toInt(); textSize = 11.sp.toPx(); textAlign = android.graphics.Paint.Align.LEFT; isFakeBoldText = true }
                val nc = drawContext.canvas.nativeCanvas
                fun tempText(txt: String, x: Float, y: Float) {
                    tp.style = android.graphics.Paint.Style.STROKE; tp.strokeWidth = 3.dp.toPx(); tp.strokeJoin = android.graphics.Paint.Join.ROUND; tp.color = 0xCC000000.toInt()
                    nc.drawText(txt, x, y, tp)
                    tp.style = android.graphics.Paint.Style.FILL; tp.color = 0xFFFFC24A.toInt()
                    nc.drawText(txt, x, y, tp)
                }
                val r0 = hdrH.toPx()
                val rh = rainH.toPx()
                val span = tHiAll - tLoAll
                val st = if (span <= 8) 2.0 else if (span <= 20) 5.0 else 10.0
                var t = Math.ceil(tLoAll / st) * st
                while (t <= tHiAll) {
                    val y = r0 + rh * 0.92f - ((t - tLoAll) / span * rh * 0.84f).toFloat()
                    tempText(Calc.fmt0(t + 0.0) + "°", 4.dp.toPx(), y + 4.dp.toPx())
                    t += st
                }
                nc.save()
                nc.rotate(90f, 24.dp.toPx(), r0 + rh / 2)
                tp.textAlign = android.graphics.Paint.Align.CENTER
                tempText("Temperatur (°C)", 24.dp.toPx(), r0 + rh / 2 + 4.dp.toPx())
                nc.restore()
            }
            }
        }
        val s = sel
        if (s != null) {
            val t = d.time[s]
            val r = d.rain[s]
            Text(
                Calc.weekday(t.substring(0, 10)) + " " + Calc.dm(t.substring(0, 10)) + " " + t.substring(11, 13) + " Uhr · " + (temps[t.substring(0, 13)]?.let { Calc.fmt0(it) + " °C · " } ?: "") + (winds[t.substring(0, 13)]?.let { "Wind " + Extras.bft(it) + " Bft · " } ?: "") + "Regen " +
                    (if (r.isNaN()) "–" else Calc.fmt1(r) + " mm/h") + " · Wolken tief " + (if (d.low[s].isNaN()) "–" else Calc.fmt0(d.low[s]) + " %") +
                    ", mittel " + (if (d.mid[s].isNaN()) "–" else Calc.fmt0(d.mid[s]) + " %") +
                    ", hoch " + (if (d.high[s].isNaN()) "–" else Calc.fmt0(d.high[s]) + " %"),
                fontSize = 12.sp, color = LocalInk.current
            )
        } else {
            Text("Nach links wischen für die kommenden Tage, antippen für Einzelwerte. Rot gestrichelt: jetzt. Hintergrund: Tag (gelb/orange) und Nacht (schwarz). Regen: hellblau = wenig, dunkelblau = viel; ❄️ Schnee, 🌧️ Starkregen, 💨 Sturm; helle Linie: Temperatur (°C, Tageshoch/-tief beschriftet).", fontSize = 12.sp, color = LocalMuted.current)
        }
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Wolken klar", fontSize = 11.sp, color = LocalMuted.current)
            Box(Modifier.size(width = 120.dp, height = 10.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(lo, hi))))
            Text("bedeckt", fontSize = 11.sp, color = LocalMuted.current)
        }
        Text(
            if (d.hasLevels) "Wolkenanteil je Höhe aus den Druckflächen-Daten des Wettermodells, Höhen gerechnet."
            else "Höhendaten gerade nicht verfügbar: vereinfachte Darstellung mit tiefen, mittleren und hohen Wolken.",
            fontSize = 10.5.sp, color = LocalMuted.current, lineHeight = 14.sp
        )
    }
}


/** Eigene Kachel: optimales Ladefenster für E-Mobilität, getrennt nach Wallbox mit eigener Anlage (grün) und Netzstrom (blau). */
@Composable
fun ChargeCard(plan: Extras.ChargePlan, modelName: String? = null) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp)
    val ink = androidx.compose.ui.graphics.Color.Black
    val green = androidx.compose.ui.graphics.Color.Black
    val blue = androidx.compose.ui.graphics.Color.Black
    val gold = androidx.compose.ui.graphics.Color(0xFFE8B923)
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(0f to androidx.compose.ui.graphics.Color(0xFFD24E01), 0.55f to androidx.compose.ui.graphics.Color(0xFFFFAD00), 1f to androidx.compose.ui.graphics.Color(0xFFFF9913)))
            .border(1.dp, gold, shape)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text("Optimales Ladefenster E-Mobilität", fontSize = 16.sp, color = ink, fontWeight = FontWeight.Bold)
        @Composable
        fun row(icon: String, title: String, c: androidx.compose.ui.graphics.Color, res: Pair<String, String>?) {
            if (res == null) return
            Column(Modifier.padding(top = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // Symbol: Sonne in Gelb mit dunklem Schatten (auf Orange sonst schlecht zu sehen), Blitz in Blau
                    Text(
                        icon + "\uFE0E", fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        color = if (icon == "☀") androidx.compose.ui.graphics.Color(0xFFFFE600) else c,
                        style = androidx.compose.ui.text.TextStyle(shadow = androidx.compose.ui.graphics.Shadow(androidx.compose.ui.graphics.Color(0xFF5A3A00), androidx.compose.ui.geometry.Offset(1f, 1f), 3f))
                    )
                    Text(" " + title, fontSize = 14.sp, color = c, fontWeight = FontWeight.Bold)
                }
                Text(res.first, fontSize = if (res.first.endsWith("Uhr")) 26.sp else 16.sp, fontWeight = FontWeight.Bold, color = c)
                if (res.second.isNotEmpty()) Text(res.second, fontSize = 14.sp, color = ink, lineHeight = 17.sp)
            }
        }
        run {
            val sol = plan.solar
            val sentence = if (sol != null) null else run {
                val r = plan.grid?.second ?: ""
                val base = "Deine Solaranlage liefert in den nächsten 3 Tagen kaum Überschuss"
                if (plan.night) "$base, lade deshalb bei Bedarf " + (plan.grid?.first?.substringBefore(" ")?.let { w -> if (w == "morgen" || w == "übermorgen") { val sh = plan.grid?.first?.substringAfter(" ")?.take(2)?.toIntOrNull() ?: 23; if (sh < 6) (if (w == "morgen") "in der kommenden Nacht" else "in der Nacht auf übermorgen") else "$w Nacht" } else if (w in listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")) "in der Nacht auf $w" else "heute Nacht" } ?: "nachts") + " mit Netzstrom, denn " + (plan.windGw?.let { "der Wind liefert laut Prognose im Mittel " + Calc.fmt0(it) + " GW und " } ?: "") + "ab 23 Uhr ist die Netzlast am geringsten."
                else if (r.contains("exportiert")) "$base, lade deshalb jetzt mit Netzstrom, denn " + (plan.windGw?.let { "der Wind liefert gerade ca. " + Calc.fmt0(it) + " GW und " } ?: "") + "Deutschland exportiert gerade viel Strom."
                else if (!plan.gridGood) "$base."
                else if (r.contains("Wind- und Solarstrom")) "$base, lade deshalb mit Netzstrom, denn es gibt viel Wind- und Solarstrom."
                else if (r.contains("Windstrom")) "$base, lade deshalb mit Netzstrom, denn es gibt viel Windstrom."
                else if (r.contains("Solarstrom")) "$base, lade deshalb mit Netzstrom, denn es gibt viel Solarstrom."
                else "$base, lade deshalb mit Netzstrom, denn am ${plan.freeDay.let { if (it == "Feiertag") "Feiertag" else "Wochenende" }} braucht die Industrie weniger Strom."
            }
            Column(Modifier.padding(top = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PvIcon(Modifier.size(width = 36.dp, height = 30.dp))
                    Spacer(Modifier.width(8.dp))
                    if (sol != null) Text(sol.first, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = ink)
                    else Text(sentence ?: "", fontSize = 14.sp, color = ink, lineHeight = 17.sp, modifier = Modifier.weight(1f))
                }
                if (sol != null && sol.second.isNotEmpty()) Text(sol.second, fontSize = 14.sp, color = ink, lineHeight = 17.sp)
            }
        }
        row("⚡", "Netzstrom", blue, plan.grid)
        row("⚡", if ((plan.altRen ?: 0.0) >= 80.0) "Optimal wäre später, bei ausgeprägtem Überangebot" else "Noch besser wäre später", blue, plan.alt)
        if (plan.evening) Text("Hinweis: Zwischen 17 und 20 Uhr ist die Netzlast am höchsten, lade wenn möglich früher oder später.", fontSize = 14.sp, color = ink, lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp))
        if (plan.tip != null) Text(plan.tip, fontSize = 14.sp, color = ink, lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp))
        if (modelName != null) Text("Die Aussage zur eigenen Solaranlage beruht auf dem von dir gewählten Wettermodell (" + modelName + ").", fontSize = 12.sp, color = ink, lineHeight = 15.sp, modifier = Modifier.padding(top = 8.dp))
        if (Extras.renErr.isNotEmpty() || Extras.swErr.isNotEmpty())
            Text("Diagnose: Anteil " + (if (Extras.renErr.isEmpty()) "ok" else Extras.renErr) + "; Wind/Sonne " + (if (Extras.swErr.isEmpty()) "ok" else Extras.swErr), fontSize = 11.sp, color = ink, modifier = Modifier.padding(top = 6.dp))
    }
}


/** Tendenzpfeil: 2 hoch, 1 schräg hoch, 0 waagrecht, -1 schräg runter, -2 runter. */
@Composable
fun TrendArrow(trend: Int, onClick: () -> Unit = {}) {
    val col = Color(0xFF00569D)
    val gold = Color(0xFFE8B923)
    Canvas(Modifier.offset(x = (-14).dp).requiredSize(22.dp).clickable { onClick() }) {
        val c = center
        val len = size.width * 0.40f
        val ang = Math.toRadians(-trend * 45.0)
        val dx = Math.cos(ang).toFloat(); val dy = Math.sin(ang).toFloat()
        val tail = Offset(c.x - dx * len, c.y - dy * len)
        val tip = Offset(c.x + dx * len, c.y + dy * len)
        val hl = len * 0.75f
        fun arrow(color: Color, sw: Float) {
            drawLine(color, tail, tip, strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            for (side in listOf(-1.0, 1.0)) {
                val a = ang + Math.PI + side * 0.6
                drawLine(color, tip, Offset(tip.x + Math.cos(a).toFloat() * hl, tip.y + Math.sin(a).toFloat() * hl), strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
        }
        arrow(gold, 4.4.dp.toPx())
        arrow(col, 2.6.dp.toPx())
    }
}


/** Eigenes Symbol einer PV-Anlage: schräges Modul mit Zellen, Ständer und Sonne dahinter. */
@Composable
fun PvIcon(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width; val h = size.height
        // Sonne mit Strahlen hinter dem Modul
        val sc = Offset(w * 0.72f, h * 0.26f); val sr = h * 0.17f
        for (k in 0 until 10) {
            val a = Math.toRadians(k * 36.0)
            val d = Offset(Math.cos(a).toFloat(), Math.sin(a).toFloat())
            drawLine(Color(0xFFFFB800), sc + d * (sr * 1.35f), sc + d * (sr * 1.95f), strokeWidth = h * 0.05f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
        drawCircle(Color(0xFFFFC21A), sr, sc)
        // Ständer und Boden
        drawRect(Color(0xFF1B3A73), Offset(w * 0.43f, h * 0.78f), Size(w * 0.14f, h * 0.15f))
        drawRect(Color(0xFF2F7D32), Offset(w * 0.06f, h * 0.93f), Size(w * 0.88f, h * 0.06f))
        // Modul (Parallelogramm)
        val p1 = Offset(w * 0.20f, h * 0.36f); val p2 = Offset(w * 0.97f, h * 0.36f)
        val p3 = Offset(w * 0.83f, h * 0.80f); val p4 = Offset(w * 0.04f, h * 0.80f)
        val panel = Path().apply { moveTo(p1.x, p1.y); lineTo(p2.x, p2.y); lineTo(p3.x, p3.y); lineTo(p4.x, p4.y); close() }
        drawPath(panel, Color(0xFF244E9E))
        val line = Color(0xFFBFDDF2)
        fun lerp(a: Offset, b: Offset, t: Float) = Offset(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
        for (t in listOf(1f / 3f, 2f / 3f)) drawLine(line, lerp(p1, p2, t), lerp(p4, p3, t), strokeWidth = h * 0.035f)
        drawLine(line, lerp(p1, p4, 0.5f), lerp(p2, p3, 0.5f), strokeWidth = h * 0.035f)
        drawPath(panel, line, style = Stroke(width = h * 0.05f))
    }
}


/** Beaufort-Tabelle: Bft, km/h, Bezeichnung. */
private val BFT_TABLE = listOf(
    Triple(0, "unter 1", "Windstille"), Triple(1, "1–5", "leiser Zug"), Triple(2, "6–11", "leichte Brise"), Triple(3, "12–19", "schwache Brise"),
    Triple(4, "20–28", "mäßige Brise"), Triple(5, "29–38", "frische Brise"), Triple(6, "39–49", "starker Wind"), Triple(7, "50–61", "steifer Wind"),
    Triple(8, "62–74", "stürmischer Wind"), Triple(9, "75–88", "Sturm"), Triple(10, "89–102", "schwerer Sturm"), Triple(11, "103–117", "orkanartiger Sturm"),
    Triple(12, "ab 118", "Orkan")
)

@Composable
fun WindInfoDialog(currentBft: Int, onClose: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { androidx.compose.material3.TextButton(onClick = onClose) { Text("Schließen") } },
        title = { Text("Windstärke (Beaufort)") },
        text = {
            Column {
                Text("Nicht wundern: Die Windgeschwindigkeit wird für deinen Standort in 100 m Höhe berechnet, weil in dieser Höhe die Windräder arbeiten.", fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                BFT_TABLE.forEach { (b, kmh, name) ->
                    val cur = b == currentBft
                    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                        Text("$b", Modifier.width(28.dp), fontSize = 13.sp, fontWeight = if (cur) FontWeight.Bold else FontWeight.Normal)
                        Text("$kmh km/h", Modifier.width(96.dp), fontSize = 13.sp, fontWeight = if (cur) FontWeight.Bold else FontWeight.Normal)
                        Text(name + (if (cur) "  ◀ jetzt" else ""), fontSize = 13.sp, fontWeight = if (cur) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    )
}

@Composable
fun SunInfoDialog(lat: Double, lon: Double, tz: String, onClose: () -> Unit) {
    val zone = try { java.time.ZoneId.of(tz) } catch (e: Exception) { java.time.ZoneId.systemDefault() }
    val today = java.time.LocalDate.now(zone)
    fun sol(m: Int, y: Int) = java.time.LocalDate.of(y, m, 21)
    val all = listOf(sol(12, today.year - 1), sol(6, today.year), sol(12, today.year), sol(6, today.year + 1), sol(12, today.year + 1))
    val last = all.last { !it.isAfter(today) }
    val next = all.first { it.isAfter(today) }
    val lastIsDec = last.monthValue == 12
    val since = java.time.temporal.ChronoUnit.DAYS.between(last, today)
    val days = java.time.temporal.ChronoUnit.DAYS.between(today, next)
    val fmt = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")
    val nextWord = if (next.monthValue == 12) "kürzesten" else "längsten"
    val headline = when {
        since == 0L && lastIsDec -> "Heute ist der kürzeste Tag des Jahres. Ab jetzt geht es bergauf!"
        since == 0L -> "Heute ist der längste Tag des Jahres, deine PV hat Hochsaison!"
        lastIsDec && since <= 45 -> "Hurra, es geht bergauf, die Tage werden spürbar länger!"
        lastIsDec -> "Die Sonne scheint jeden Tag länger und bringt dir immer bessere PV-Erträge."
        since <= 60 -> "Im Moment werden die Tage zwar schon wieder kürzer, aber die Erträge sind noch auf Hochtouren."
        days <= 45 -> "Bald geschafft, nur noch $days " + (if (days == 1L) "Tag" else "Tage") + " bis zum kürzesten Tag (" + fmt.format(next) + ")!"
        else -> "Die Tage werden kürzer, der Herbst ist da."
    }
    fun mins(d: java.time.LocalDate): Int? = Calc.sunTimes(lat, lon, tz, d)?.let { (a, b) ->
        val ra = a.split(":"); val rb = b.split(":")
        (rb[0].toInt() * 60 + rb[1].toInt()) - (ra[0].toInt() * 60 + ra[1].toInt())
    }
    val m0 = mins(today); val m1 = mins(today.plusDays(1))
    val diff = if (m0 != null && m1 != null) m1 - m0 else null
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { androidx.compose.material3.TextButton(onClick = onClose) { Text("Schließen") } },
        title = { Text("Sonne und Tageslänge") },
        text = {
            Column {
                Text(headline, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text("Noch $days " + (if (days == 1L) "Tag" else "Tage") + " bis zum $nextWord Tag (" + fmt.format(next) + ").", fontSize = 13.sp)
                if (m0 != null) {
                    Spacer(Modifier.height(8.dp))
                    Text("Heute: " + (m0 / 60) + " h " + (m0 % 60) + " min zwischen Sonnenauf- und -untergang" + (diff?.let { ", morgen " + (if (it >= 0) "+" else "") + it + " min" } ?: "") + ".", fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                Text("Die Sonnenwenden fallen auf den 21. Juni und den 21. Dezember (±1 Tag).", fontSize = 11.sp)
            }
        }
    )
}

@androidx.compose.runtime.Composable
private fun SurRow(icon: String, title: String, note: String, ct: Double) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel2).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(icon, fontSize = 22.sp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
            Text(note, color = Muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        Spacer(Modifier.width(8.dp))
        Box(Modifier.clip(RoundedCornerShape(50)).background(Gold).padding(horizontal = 10.dp, vertical = 4.dp)) {
            Text(Calc.fmt2(ct) + " ct", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        }
    }
}
