package de.autoknigge.solarprognose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.ZoneOffset

enum class BadgeKind { SUN, WIND, TANK }

/** 0 dunkelrot, 1 hellrot, 2 orange, 3 gold, 4 hellgrün, 5 dunkelgrün, sonst grau. */
fun badgeColor(state: Int): Color = when (state) {
    0 -> Color(0xFF9B1C1C)
    1 -> Color(0xFFEF4B43)
    2 -> Color(0xFFF57C00)
    3 -> Color(0xFFFFC21A)
    4 -> Color(0xFF8BD04F)
    5 -> Color(0xFF1B9A52)
    else -> Color(0xFF8A8A8A)
}

/** Stufe 0..5 aus Prozent und fünf Grenzen (aufsteigend). */
fun badgeStep(util: Double, cuts: List<Double>): Int = cuts.count { util >= it }

/**
 * Runde Anzeige mit Rand und Symbol in der Zustandsfarbe. Das Symbol (Sonne, Windrad-Mast, Speicher) füllt sich von unten
 * wie ein Barometer bis [frac] (0..1). Zeichnung in einem 100×100-Raster.
 */
@Composable
fun GaugeBadge(kind: BadgeKind, frac: Float, state: Int, label: String, caption: String? = null, symbolShift: androidx.compose.ui.unit.Dp = 0.dp, onClick: () -> Unit) {
    val col = if (kind == BadgeKind.SUN && state in 0..5) listOf(Color(0xFFF94001), Color(0xFFF96209), Color(0xFFF4730B), Color(0xFFF68A06), Color(0xFFED9D0B), Color(0xFFFFBD31))[state] else if (kind == BadgeKind.WIND) Color(0xFF00569D) else badgeColor(state)
    val inkArgb = LocalInk.current.toArgb()
    val f = frac.coerceIn(0f, 1f)
    // Windrad: Rotorblätter drehen sich, je mehr Leistung, desto schneller (bei „Nacht“/keine Daten fast Stillstand)
    val angle = remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    if (kind == BadgeKind.WIND) {
        val speed = if (state < 0) 8f else 20f + 300f * f
        LaunchedEffect(speed) {
            var last = 0L
            while (true) {
                withFrameNanos { t ->
                    if (last != 0L) angle.floatValue = (angle.floatValue + (t - last) / 1e9f * speed) % 360f
                    last = t
                }
            }
        }
    }
    androidx.compose.foundation.layout.Column(Modifier.clickable { onClick() }, horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.offset(x = -symbolShift).size(50.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val s = size.minDimension / 100f
            fun o(x: Float, y: Float) = Offset(x * s, y * s)
            if (kind == BadgeKind.TANK) {
                // Außenring Gold, schmaler farbiger Rand mit Verlauf (3D), Innenring Gold, dunkle Scheibe
                val gold = Color(0xFFE8B923)
                val goldHi = Color(0xFFFFE08A)
                val goldLo = Color(0xFFB8860B)
                drawCircle(Brush.linearGradient(listOf(goldHi, gold, goldLo), start = o(20f, 10f), end = o(80f, 92f)), radius = 49.5f * s, center = o(50f, 50f))
                drawCircle(
                    Brush.radialGradient(listOf(androidx.compose.ui.graphics.lerp(col, Color.White, 0.40f), col, androidx.compose.ui.graphics.lerp(col, Color.Black, 0.35f)), center = o(36f, 26f), radius = 85f * s),
                    radius = 47.5f * s, center = o(50f, 50f)
                )
                drawCircle(Brush.linearGradient(listOf(goldLo, gold, goldHi), start = o(20f, 10f), end = o(80f, 92f)), radius = 41.5f * s, center = o(50f, 50f))
                drawCircle(
                    Brush.radialGradient(listOf(Color(0xFF454545), Color(0xFF050505)), center = o(40f, 34f), radius = 70f * s),
                    radius = 39.5f * s, center = o(50f, 50f)
                )
            }
            val dim = col.copy(alpha = 0.35f)
            when (kind) {
                BadgeKind.SUN -> {
                    // Form wächst mit der Auslastung (state 0..5; Nacht = 0)
                    val shape = state.coerceIn(0, 5).let { if (it == 4) 5 else if (it == 5) 4 else it } // Stufe 5 = Vollsonne, Stufe 6 = glänzende Sonne
                    fun ray(c: Color, deg: Double, r0: Float, r1: Float, w0: Float, w1: Float) {
                        val a = Math.toRadians(deg)
                        val cx = Math.cos(a).toFloat(); val cy = Math.sin(a).toFloat()
                        val px = -cy; val py = cx
                        val path = Path().apply {
                            moveTo(50f * s + (cx * r0 + px * w0 / 2f) * s, 50f * s + (cy * r0 + py * w0 / 2f) * s)
                            lineTo(50f * s + (cx * r1 + px * w1 / 2f) * s, 50f * s + (cy * r1 + py * w1 / 2f) * s)
                            lineTo(50f * s + (cx * r1 - px * w1 / 2f) * s, 50f * s + (cy * r1 - py * w1 / 2f) * s)
                            lineTo(50f * s + (cx * r0 - px * w0 / 2f) * s, 50f * s + (cy * r0 - py * w0 / 2f) * s)
                            close()
                        }
                        drawPath(path, c)
                    }
                    fun disc(c: Color, r: Float, shadow: Boolean) {
                        if (shadow) { drawCircle(c, radius = r * s, center = o(50f, 50f)); return }
                        drawCircle(
                            Brush.radialGradient(
                                listOf(androidx.compose.ui.graphics.lerp(c, Color.White, 0.45f), c, androidx.compose.ui.graphics.lerp(c, Color.Black, 0.28f)),
                                center = o(41f, 38f), radius = r * 1.9f * s
                            ),
                            radius = r * s, center = o(50f, 50f)
                        )
                    }
                    fun sunShape(c: Color, shadow: Boolean) {
                        when (shape) {
                            0 -> { // kleine Sonne, acht dünne Strahlen
                                disc(c, 20f, shadow)
                                for (k in 0 until 8) ray(c, k * 45.0, 25f, 41f, 6f, 1f)
                            }
                            1 -> { // zehn kurze, breite Strahlen
                                disc(c, 26f, shadow)
                                for (k in 0 until 10) ray(c, -90.0 + k * 36.0, 31f, 46f, 10f, 7f)
                            }
                            2 -> { // sechzehn Strahlen mit runden Enden, lang und kurz im Wechsel
                                disc(c, 25f, shadow)
                                for (k in 0 until 16) {
                                    val a = Math.toRadians(-90.0 + k * 22.5)
                                    val len = if (k % 2 == 0) 46f else 40f
                                    drawLine(c, o(50f + Math.cos(a).toFloat() * 32f, 50f + Math.sin(a).toFloat() * 32f), o(50f + Math.cos(a).toFloat() * len, 50f + Math.sin(a).toFloat() * len), strokeWidth = 5f * s, cap = StrokeCap.Round)
                                }
                            }
                            3 -> { // sechzehn spitze Strahlen, lang und kurz im Wechsel
                                disc(c, 26f, shadow)
                                for (k in 0 until 16) ray(c, -90.0 + k * 22.5, 31f, if (k % 2 == 0) 48f else 41f, 7f, 1.5f)
                            }
                            4 -> { // glänzende Sonne: breite, weich auslaufende Strahlen und Glanzlicht
                                for (k in 0 until 30) {
                                    val dg = -90.0 + k * 12.0
                                    ray(c, dg, 28f, 47f, 9f, 3.5f)
                                }
                                disc(c, 29f, shadow)
                                if (!shadow) drawCircle(Color.Black.copy(alpha = 0.18f), radius = 29f * s, center = o(50f, 50f), style = Stroke(1.6f * s))
                                if (!shadow) drawOval(Color.White.copy(alpha = 0.25f), topLeft = o(34f, 27f), size = Size(32f * s, 20f * s))
                            }
                            else -> { // Vollsonne: 36 schmale Strahlen
                                disc(c, 23f, shadow)
                                for (k in 0 until 36) ray(c, -90.0 + k * 10.0, 25f, 48f, 5.5f, 1.5f)
                            }
                        }
                    }
                    fun sun(c: Color) {
                        // kleiner Schlagschatten und Farbverlauf auf der Scheibe für einen leichten 3D-Effekt
                        translate(1.6f * s, 2.4f * s) { sunShape(Color.Black.copy(alpha = 0.30f), true) }
                        sunShape(c, false)
                    }
                    sun(col) // immer volle Farbe, keine Füllstandsanzeige
                }
                BadgeKind.WIND -> {
                    val mast = Path().apply {
                        moveTo(47.5f * s, 36f * s); lineTo(52.5f * s, 36f * s); lineTo(55f * s, 80f * s); lineTo(45f * s, 80f * s); close()
                    }
                    drawPath(mast, col) // immer volle Farbe, keine Füllstandsanzeige
                    drawRect(col, o(38f, 80f), Size(24f * s, 3.5f * s))
                    for (k in 0 until 3) {
                        val a = Math.toRadians(270.0 + k * 120.0 + angle.floatValue)
                        drawLine(col, o(50f, 33f), o(50f + Math.cos(a).toFloat() * 25f, 33f + Math.sin(a).toFloat() * 25f), strokeWidth = 4.5f * s, cap = StrokeCap.Round)
                    }
                    drawCircle(Color.White, radius = 4f * s, center = o(50f, 33f))
                    drawCircle(col, radius = 2.4f * s, center = o(50f, 33f))
                }
                BadgeKind.TANK -> {
                    val disc = Path().apply { addOval(androidx.compose.ui.geometry.Rect(o(10.5f, 10.5f), Size(79f * s, 79f * s))) }
                    val yl = (89f - f * 78f) * s
                    fun wavePath(closed: Boolean) = Path().apply {
                        if (closed) { moveTo(8f * s, 95f * s); lineTo(8f * s, yl) } else moveTo(8f * s, yl)
                        var x = 8f
                        while (x < 92f) {
                            quadraticBezierTo((x + 5f) * s, yl - 3.2f * s, (x + 10f) * s, yl)
                            quadraticBezierTo((x + 15f) * s, yl + 3.2f * s, (x + 20f) * s, yl)
                            x += 20f
                        }
                        if (closed) { lineTo(92f * s, 95f * s); close() }
                    }
                    clipPath(disc) {
                        // Füllung mit leichtem Verlauf, darüber dünne goldene Wellenlinie als Trennlinie
                        drawPath(wavePath(true), Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(col, Color.White, 0.25f), col, androidx.compose.ui.graphics.lerp(col, Color.Black, 0.25f)), startY = yl, endY = 90f * s))
                        drawPath(wavePath(false), Color(0xFFFFD35A), style = Stroke(1.7f * s, cap = StrokeCap.Round))
                    }
                    // Glanzlicht oben links für den 3D-Eindruck
                    drawOval(Color.White.copy(alpha = 0.16f), topLeft = o(22f, 15f), size = Size(40f * s, 17f * s))
                }
            }
            // Prozentzahl mittig: über der gefüllten Fläche dunkel mit weißem Rand, sonst weiß mit schwarzem Rand
            val yLine = (when (kind) { BadgeKind.SUN -> 95f - f * 90f; BadgeKind.WIND -> 80f - f * 44f; BadgeKind.TANK -> 89f - f * 78f }) * s
            val ts = (if (kind == BadgeKind.TANK) (if (label.length >= 4) 23f else 28f) else if (kind == BadgeKind.SUN) (if (label.length >= 4) 15f else 19f) else (if (label.length >= 4) 17f else 22f)) * s
            // Tank: Zahl steht ganz in einem Bereich, bei Füllstand unter 50 % im leeren oberen, sonst im gefüllten unteren Teil (nie auf der Trennlinie)
            val tankLine = 89f - f * 78f
            val ty = (if (kind == BadgeKind.WIND) 68f else if (kind == BadgeKind.TANK) (if (f < 0.5f) (10.5f + tankLine) / 2f else (tankLine + 89.5f) / 2f) else 50f) * s
            drawIntoCanvas { cv ->
                val nc = cv.nativeCanvas
                fun pass(top: Float, bottom: Float, fill: Int, edge: Int) {
                    nc.save()
                    nc.clipRect(0f, top, size.width, bottom)
                    val pt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        textAlign = android.graphics.Paint.Align.CENTER
                        typeface = android.graphics.Typeface.DEFAULT_BOLD
                        textSize = ts
                    }
                    val base = ty + ts / 3f
                    pt.style = android.graphics.Paint.Style.STROKE
                    pt.strokeWidth = (if (kind == BadgeKind.WIND) 3.0f else 3.2f) * s
                    pt.strokeJoin = android.graphics.Paint.Join.ROUND
                    pt.color = edge
                    nc.drawText(label, 50f * s, base, pt)
                    pt.style = android.graphics.Paint.Style.FILL
                    pt.color = fill
                    nc.drawText(label, 50f * s, base, pt)
                    nc.restore()
                }
                if (kind == BadgeKind.SUN) {
                    // Ohne Hintergrund: über der Füllung in Textfarbe der App, auf der Füllung weiß (dunkle Töne) bzw. schwarz (helle Töne)
                    val lin = { v: Float -> if (v <= 0.03928f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat() }
                    val lum = 0.2126f * lin(col.red) + 0.7152f * lin(col.green) + 0.0722f * lin(col.blue)
                    val onFill = if (lum < 0.30f) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
                    pass(0f, size.height, onFill, 0)
                } else if (kind != BadgeKind.WIND) {
                    if (f < 0.5f) {
                        // leerer (schwarzer) Bereich oben: weiße Schrift
                        pass(0f, size.height, 0xFFFFFFFF.toInt(), 0xFF000000.toInt())
                    } else {
                        // gefüllter Bereich unten: kontrastreiche Schrift je nach Farbe der Füllung
                        val lin = { v: Float -> if (v <= 0.03928f) v / 12.92f else Math.pow(((v + 0.055f) / 1.055f).toDouble(), 2.4).toFloat() }
                        val lum = 0.2126f * lin(col.red) + 0.7152f * lin(col.green) + 0.0722f * lin(col.blue)
                        pass(0f, size.height, if (lum < 0.30f) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), 0)
                    }
                } else {
                    // Windrad: weiße Schrift mit dunkelblauem Rand, auf Mast, Farbfläche und Hintergrund lesbar
                    pass(0f, size.height, 0xFFFFFFFF.toInt(), 0xFF00243F.toInt())
                }
            }
        }
    }
    if (caption != null) {
        val left = kind != BadgeKind.TANK
        if (left) {
            // zarter weißer Pfeil vom Symbol zum Beschriftungsanfang (ganz links)
            Canvas(Modifier.wrapContentWidth(androidx.compose.ui.Alignment.Start, unbounded = true).offset(x = (-44).dp).size(width = 90.dp, height = 9.dp)) {
                val w = Color(0xCCFFFFFF)
                // Maße in dp ab Textanfang: Solar unter der Zahl in der Sonne bis über das „z“ von „derzeit“, Wind neben der Zahl bis über das „ll“ von „installierten“
                val tail = if (kind == BadgeKind.SUN) Offset((72.dp - symbolShift).toPx(), -19.dp.toPx()) else Offset((74.dp - symbolShift).toPx(), -6.dp.toPx())
                val tip = Offset((if (kind == BadgeKind.SUN) 42.5f else 59f).dp.toPx(), 6.dp.toPx())
                drawLine(w, tail, tip, strokeWidth = 1.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                val ang = Math.atan2((tip.y - tail.y).toDouble(), (tip.x - tail.x).toDouble())
                for (d in listOf(0.5, -0.5)) {
                    val a = ang + Math.PI + d
                    drawLine(w, tip, Offset(tip.x + (Math.cos(a) * 4.dp.toPx()).toFloat(), tip.y + (Math.sin(a) * 4.dp.toPx()).toFloat()), strokeWidth = 1.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                }
            }
        }
        Text(caption, fontSize = 9.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFFF2F2F2), lineHeight = 11.sp, maxLines = 1, softWrap = false,
            textAlign = androidx.compose.ui.text.style.TextAlign.Start,
            modifier = if (left) Modifier.wrapContentWidth(androidx.compose.ui.Alignment.Start, unbounded = true).offset(x = (-44).dp) else Modifier.wrapContentWidth(androidx.compose.ui.Alignment.Start, unbounded = true).offset(x = (-34).dp))
    }
    }
}

/** Bei klarem Himmel mögliche Solarleistung (GW) zu einem Zeitpunkt: hängt von Uhrzeit und Jahreszeit ab (Mitteldeutschland, grob). */
fun clearSkyGw(tSec: Long, capGw: Double): Double {
    val z = Instant.ofEpochSecond(tSec).atZone(ZoneOffset.UTC)
    val decl = Math.toRadians(23.44) * Math.sin(2.0 * Math.PI * (284 + z.dayOfYear) / 365.0)
    val hours = z.hour + z.minute / 60.0
    val ha = Math.toRadians(15.0 * (hours + 10.0 / 15.0 - 12.0))
    val lat = Math.toRadians(51.0)
    val sinEl = Math.sin(lat) * Math.sin(decl) + Math.cos(lat) * Math.cos(decl) * Math.cos(ha)
    return capGw * 0.65 * Math.max(0.0, sinEl)
}
