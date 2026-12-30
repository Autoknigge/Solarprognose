package de.autoknigge.solarprognose

import androidx.lifecycle.repeatOnLifecycle
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

const val PRIVACY_URL = "https://autoknigge.de/solarprognose/datenschutz.html"
const val HOME_URL = "https://autoknigge.de"
const val IMPRINT_URL = "https://autoknigge.de/impressum.html"

enum class Screen { Home, Edit, Settings }

@Composable
fun SolarRoot(activity: ComponentActivity) {
    val vm: MainViewModel = viewModel()
    var screen by remember { mutableStateOf(if (vm.plants.isEmpty()) Screen.Edit else Screen.Home) }
    var editId by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = screen != Screen.Home && vm.plants.isNotEmpty()) { screen = Screen.Home }
    // Nur bei geöffneter App: Beim Öffnen oder Zurückkehren (auch aus dem Standby) werden Daten, die älter als 15 Minuten sind, sofort neu geladen,
    // danach alle 15 Minuten, solange die App im Vordergrund ist. Im Standby und im Hintergrund passiert nichts.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        activity.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                val alt = System.currentTimeMillis() - vm.fetchedAt
                if (vm.plants.isNotEmpty() && vm.running == 0 && alt > 15 * 60_000L) vm.refresh()
                kotlinx.coroutines.delay(60_000L)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Forest).safeDrawingPadding()) {
        Box(Modifier.weight(1f)) {
            when (screen) {
                Screen.Home -> HomeScreen(
                    vm = vm,
                    onAdd = { editId = null; screen = Screen.Edit },
                    onEdit = { editId = vm.selectedId; screen = Screen.Edit },
                    onSettings = { screen = Screen.Settings }
                )
                Screen.Edit -> androidx.compose.runtime.key(editId) {
                    PlantEditScreen(
                        vm = vm,
                        plantId = editId,
                        canCancel = vm.plants.isNotEmpty(),
                        onDone = { screen = Screen.Home },
                        onDeleted = {
                            if (vm.plants.isEmpty()) {
                                editId = null
                                screen = Screen.Edit
                            } else {
                                screen = Screen.Home
                            }
                        }
                    )
                }
                Screen.Settings -> SettingsScreen(vm = vm, activity = activity, onBack = { screen = Screen.Home })
            }
        }
    }
}

// ---------- Bausteine ----------

/** Glänzende 3D-Kachel wie in E-Rechnung: Schatten, Goldrahmen, gewölbte Fläche, Glanzlicht oben. Innenabstand rechts/unten wird mitgerechnet. */
fun Modifier.tile3dBackground(face: androidx.compose.ui.graphics.Color, bottomDark: Float = 0.40f, bevel: Boolean = false): Modifier = this.drawBehind {
    val d = density
    val r = 16f * d
    val w = size.width
    val h = size.height
    val white = androidx.compose.ui.graphics.Color.White
    val black = androidx.compose.ui.graphics.Color.Black
    // Schatten
    drawRoundRect(androidx.compose.ui.graphics.Color(0x99000000), topLeft = Offset(3f * d, 6f * d), size = Size(w - 3f * d, h - 6f * d), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r))
    // Goldrahmen
    drawRoundRect(
        Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color(0xFFFFF3BD), androidx.compose.ui.graphics.Color(0xFFD9A93A), androidx.compose.ui.graphics.Color(0xFF4A2E10)), start = Offset.Zero, end = Offset(w, h)),
        size = Size(w - 3f * d, h - 6f * d), cornerRadius = androidx.compose.ui.geometry.CornerRadius(r)
    )
    // Fläche
    val fs = Size(w - 9f * d, h - 12f * d)
    val fr = androidx.compose.ui.geometry.CornerRadius(r - 3f * d)
    drawRoundRect(
        Brush.verticalGradient(listOf(androidx.compose.ui.graphics.lerp(face, white, 0.06f), face, androidx.compose.ui.graphics.lerp(face, black, bottomDark))),
        topLeft = Offset(3f * d, 3f * d), size = fs, cornerRadius = fr
    )
    drawRoundRect(
        Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color(0x33FFFFFF), androidx.compose.ui.graphics.Color(0x00FFFFFF), androidx.compose.ui.graphics.Color(0x33000000)), start = Offset.Zero, end = Offset(w, h)),
        topLeft = Offset(3f * d, 3f * d), size = fs, cornerRadius = fr
    )
    if (bevel) {
        val tl = Offset(3f * d, 3f * d)
        // weiches Licht links oben
        drawRoundRect(
            Brush.radialGradient(listOf(androidx.compose.ui.graphics.Color(0x55FFFFFF), androidx.compose.ui.graphics.Color(0x00FFFFFF)), center = Offset(w * 0.18f, h * 0.04f), radius = w * 0.75f),
            topLeft = tl, size = fs, cornerRadius = fr
        )
        // dunkle Vignette unten
        drawRoundRect(
            Brush.verticalGradient(listOf(androidx.compose.ui.graphics.Color(0x00000000), androidx.compose.ui.graphics.Color(0x55000000)), startY = h * 0.6f, endY = h),
            topLeft = tl, size = fs, cornerRadius = fr
        )
        // Kante: innen hell oben/links, dunkel unten/rechts (wie eine gewölbte Fläche)
        val inset = 4f * d
        drawRoundRect(
            Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color(0xAAFFFFFF), androidx.compose.ui.graphics.Color(0x00FFFFFF), androidx.compose.ui.graphics.Color(0x88000000)), start = Offset.Zero, end = Offset(w, h)),
            topLeft = Offset(tl.x + inset / 2, tl.y + inset / 2), size = Size(fs.width - inset, fs.height - inset),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(r - 5f * d), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.2f * d)
        )
    }
}

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
    bg: androidx.compose.ui.graphics.Color = Panel,
    borderColor: androidx.compose.ui.graphics.Color = Line,
    inkColor: androidx.compose.ui.graphics.Color = Ink,
    mutedColor: androidx.compose.ui.graphics.Color = Muted,
    darken: Float = 0.45f,
    brush: androidx.compose.ui.graphics.Brush? = null,
    tile3d: Boolean = false,
    bevel: Boolean = false,
    content: @Composable () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        (if (tile3d) modifier.fillMaxWidth().tile3dBackground(bg, bevel = bevel) else modifier
            .fillMaxWidth()
            .clip(shape)
            .background(brush ?: cardBrush(bg, darken))
            .border(1.dp, borderColor, shape))
            .padding(start = 14.dp, top = 14.dp, end = if (tile3d) 20.dp else 14.dp, bottom = if (tile3d) 23.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (title.isNotEmpty() || trailing != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = inkColor, modifier = Modifier.weight(1f))
            trailing?.invoke()
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalInk provides inkColor, LocalMuted provides mutedColor) {
            content()
        }
    }
}

@Composable
fun Tile(
    label: String,
    value: String,
    unit: String?,
    note: String,
    modifier: Modifier = Modifier,
    icon: WeatherKind? = null,
    bg: androidx.compose.ui.graphics.Color = Panel2,
    mutedColor: androidx.compose.ui.graphics.Color = Muted,
    inkColor: androidx.compose.ui.graphics.Color = Ink,
    foot: String? = null
) {
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier
            .clip(shape)
            .background(cardBrush(bg))
            .border(1.dp, Gold.copy(alpha = 0.55f), shape)
            .padding(12.dp)
    ) {
        Column {
            Text(label.uppercase(Locale.GERMAN), fontSize = 11.sp, letterSpacing = 0.8.sp, color = mutedColor, maxLines = 1)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = inkColor)
                if (unit != null) Text(" $unit", fontSize = 13.sp, color = mutedColor, modifier = Modifier.padding(bottom = 4.dp))
            }
            Text(note, fontSize = 12.sp, color = mutedColor, lineHeight = 16.sp)
            if (foot != null) Text(foot, fontSize = 10.5.sp, color = mutedColor.copy(alpha = 0.85f), lineHeight = 14.sp)
        }
        if (icon != null) WeatherIcon(icon, Modifier.align(Alignment.TopEnd))
    }
}

private fun pad2(n: Int) = String.format(Locale.US, "%02d", n)

private fun hourInfo(f: Forecast, i: Int): String {
    val x = f.hours[i]
    return Calc.weekday(x.date) + " " + Calc.dm(x.date) + ", " + pad2((x.hour + 23) % 24) + "–" + pad2(x.hour) + " Uhr\n" +
        Calc.fmt0(x.power) + " W · " + Calc.fmt0(x.gti) + " W/m² · Wolken " + Calc.fmt0(x.cloud) + " % · " + Calc.fmt0(x.temp) + " °C"
}

private fun wxInfo(f: Forecast, i: Int): String {
    val x = f.hours[i]
    return Calc.weekday(x.date) + " " + Calc.dm(x.date) + ", " + pad2((x.hour + 23) % 24) + "–" + pad2(x.hour) + " Uhr · Temperatur " + Calc.fmt0(x.temp) + " °C\n" +
        "Bewölkung " + Calc.fmt0(x.cloud) + " %" +
        (if (x.precip >= 0.1) " · Regen " + Calc.fmt1(x.precip) + " mm" else "")
}

private fun dayInfo(d: Day): String =
    Calc.weekday(d.date) + " " + Calc.dm(d.date) + ": " + Calc.fmt1(d.kwh) + " kWh\n" +
        "Spitze " + Calc.fmt0(d.peak) + " W gegen " + d.peakHour + " Uhr · Wolken " + (d.cloudAvg?.let { Calc.fmt0(it) + " %" } ?: "–") +
        (d.sunH?.let { " · Sonne " + Calc.fmt1(it) + " h" } ?: "")

/** Zeitraum der Stundendiagramme: -2 = zwei Tage zurück bis heute, sonst Tage ab heute. */
@Composable
private fun RangeChips(range: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(-2 to "-2 Tage", 1 to "1 Tag", 3 to "3 Tage", 7 to "7 Tage").forEach { (v, l) ->
            val sel = range == v
            val shape = RoundedCornerShape(12.dp)
            Box(
                Modifier.weight(1f).height(42.dp)
                    .shadow(if (sel) 6.dp else 3.dp, shape)
                    .clip(shape)
                    .background(
                        if (sel) Brush.verticalGradient(listOf(Color(0xFFFFF3BD), Color(0xFFF2C44E), Color(0xFFC98A1E)))
                        else Brush.verticalGradient(listOf(Color(0xFF4A3A22), Color(0xFF2A1B08)))
                    )
                    .border(1.5.dp, Brush.verticalGradient(listOf(Color(0xFFFFF3BD), Color(0xFFD9A93A), Color(0xFF6A4A18))), shape)
                    .clickable { onSelect(v) },
                contentAlignment = Alignment.Center
            ) {
                Text(l, fontSize = 14.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = if (sel) Color(0xFF2A1B08) else Color(0xFFF8E7A4))
            }
        }
    }
}

// ---------- Startseite ----------

@Composable
fun HomeScreen(vm: MainViewModel, onAdd: () -> Unit, onEdit: () -> Unit, onSettings: () -> Unit) {
    val plant = vm.selected ?: return
    val sel = vm.selectedPlants
    val group = sel.size > 1
    var showGroupDialog by remember { mutableStateOf(false) }
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            tick++
        }
    }
    // Tageswechsel um 0 Uhr: Prognose sofort neu zuschneiden und frisch laden
    val ctxUi = LocalContext.current
    var selModel by remember { mutableStateOf(ctxUi.getSharedPreferences("sp_ui", 0).getString("model", "icon_seamless") ?: "icon_seamless") }
    val dayKey = remember(tick) { java.time.LocalDate.now().toString() }
    var lastDay by remember { mutableStateOf(dayKey) }
    LaunchedEffect(dayKey) {
        if (dayKey != lastDay) {
            lastDay = dayKey
            vm.refresh()
        }
    }
    val forecast = remember(vm.raws, sel, dayKey) { Calc.forecastFor(vm.raws, sel, false) }
    // Mit 2 Tagen Rückblick für Ertrag pro Tag, Leistung, Bewölkung/Temperatur und Tabelle
    val full = remember(vm.raws, sel, dayKey) { Calc.forecastFor(vm.raws, sel, true) }
    var range by rememberSaveable { mutableIntStateOf(1) }
    var selHour by remember(plant.id) { mutableStateOf<Int?>(null) }
    var selDay by remember(plant.id) { mutableStateOf<Int?>(null) }
    var selWx by remember(plant.id) { mutableStateOf<Int?>(null) }
    val nowC = remember(forecast, tick) { forecast?.let { Calc.nowCoord(it) } }
    val nowFull = remember(full, tick) { full?.let { Calc.nowCoord(it) } }
    val nowSec = remember(tick) { System.currentTimeMillis() / 1000 }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30 * 60_000L)
            vm.refresh()
        }
    }
    val uri = LocalUriHandler.current
    if (showGroupDialog) GroupDialog(vm) { showGroupDialog = false }

    Column(Modifier.fillMaxSize()) {
        if (vm.loading) LinearProgressIndicator(Modifier.fillMaxWidth()) else Spacer(Modifier.height(4.dp))

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Logo 3 mm höher als zuvor (40 dp + rund 19 dp), daneben klein die Versionsnummer
            Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                Image(
                    painter = painterResource(R.drawable.logo_header),
                    contentDescription = "Solarprognose – autoknigge.de öffnen",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.height(59.dp).aspectRatio(1139f / 537f).clip(RoundedCornerShape(10.dp)).clickable { uri.openUri(HOME_URL) }
                )
                Text(
                    BuildConfig.VERSION_NAME,
                    fontSize = 10.sp,
                    color = Muted,
                    modifier = Modifier.padding(start = 6.dp, bottom = 3.dp)
                )
            }
            val hapticRefresh = androidx.compose.ui.platform.LocalHapticFeedback.current
            val ctxR = androidx.compose.ui.platform.LocalContext.current
            var refreshClicked by remember { mutableStateOf(false) }
            val spin = androidx.compose.animation.core.rememberInfiniteTransition(label = "spin").animateFloat(
                0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(900, easing = androidx.compose.animation.core.LinearEasing)), label = "a"
            )
            LaunchedEffect(vm.loading) {
                if (!vm.loading && refreshClicked) {
                    refreshClicked = false
                    android.widget.Toast.makeText(ctxR, if (vm.error != null) "Aktualisierung fehlgeschlagen" else "Aktualisiert", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
            IconButton(onClick = {
                hapticRefresh.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                refreshClicked = true
                android.widget.Toast.makeText(ctxR, "Wird aktualisiert …", android.widget.Toast.LENGTH_SHORT).show()
                vm.refresh()
            }) { Icon(Icons.Filled.Refresh, contentDescription = "Aktualisieren", tint = if (vm.loading) Gold else Ink, modifier = Modifier.graphicsLayer { rotationZ = if (vm.loading) spin.value else 0f }) }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, contentDescription = "Einstellungen", tint = Ink) }
        }
            Row(verticalAlignment = Alignment.CenterVertically) {
                LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(vm.plants, key = { it.id }) { p ->
                        PlantChip(p.name, p.id in vm.selectedIds) { vm.select(p.id) }
                    }
                    if (vm.plants.size >= 2) {
                        items(vm.groups, key = { "g" + it.id }) { g ->
                            PlantChip("Σ " + g.name, g.ids.toSet() == vm.selectedIds.toSet()) { vm.setSelection(g.ids) }
                        }
                        item(key = "total") {
                            val saved = vm.groups.any { it.ids.toSet() == vm.selectedIds.toSet() }
                            PlantChip(if (vm.groups.isEmpty()) "Σ Gesamt" else "Σ Gruppen", group && !saved) { showGroupDialog = true }
                        }
                    }
                }
                if (!group) IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, contentDescription = "Anlage bearbeiten", tint = Ink) }
                if (vm.plants.size < MainViewModel.MAX_PLANTS) {
                    IconButton(onClick = onAdd) { Icon(Icons.Filled.Add, contentDescription = "Anlage hinzufügen", tint = Ink) }
                }
            }

            val stand = if (vm.fetchedAt > 0) " · Stand " + SimpleDateFormat("HH:mm", Locale.GERMANY).format(Date(vm.fetchedAt)) + " Uhr" else ""
            Text(
                if (group) "Gesamt aus " + sel.size + " Anlagen · " + Calc.fmt1(sel.sumOf { it.kwp }) + " kWp" + stand
                else plant.place + " · " + Calc.fmt1(plant.kwp) + " kWp · " + plant.tilt + "° · " + Calc.azName(plant.az) + stand
                    + (if (plant.shades.isNotEmpty()) " · " + plant.shades.size + " Verschattung" + (if (plant.shades.size > 1) "en" else "") else ""),
                fontSize = 13.sp, color = Muted
            )

            vm.error?.let { msg ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Panel2).padding(start = 14.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(msg, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                    TextButton(onClick = { vm.refresh() }) { Text("Erneut") }
                }
            }

            if (forecast == null || forecast.days.isEmpty()) {
                if (!vm.loading && vm.error == null) Text("Noch keine Daten.", color = Muted)
            } else {
                val d0 = forecast.days[0]
                val d1 = forecast.days.getOrNull(1)
                val sunNow = Calc.sunTimes(plant.lat, plant.lon, forecast.timezone)
                val nowZ = java.time.ZonedDateTime.now(java.time.ZoneId.of(forecast.timezone))
                val setMin = sunNow?.second?.split(":")?.let { (it[0].toInt() * 60 + it[1].toInt()) }
                // 2 h nach Sonnenuntergang: Anzeige springt auf den nächsten Tag
                val eveningSwitch = d1 != null && setMin != null && nowZ.toLocalDate().toString() == d0.date && nowZ.hour * 60 + nowZ.minute >= setMin + 120
                val dayList = if (eveningSwitch) forecast.days.drop(1) else forecast.days
                val t0 = dayList[0]
                val t1 = dayList.getOrNull(1)
                val restModel = nowC?.let { Calc.remainingToday(forecast, it) }
                // Modellauswahl: gewähltes Modell (Rahmen im Modellvergleich) bestimmt die Werte, umgerechnet relativ zu ICON
                val modelsMap = vm.models[plant.id]
                val modelRef = modelsMap?.get("icon_seamless")
                fun cmp(d: Day?, id: String): Double? {
                    if (d == null || modelRef == null) return null
                    val e = modelsMap[id]?.get(d.date) ?: return null
                    val r = modelRef[d.date] ?: return null
                    return if (r < 50.0) null else d.kwh * e / r
                }
                fun spread(d: Day?): String? {
                    val v = Extras.COMPARE_MODELS.mapNotNull { (id, _) -> cmp(d, id) }
                    return if (v.size < 2) null else "Modelle: " + Calc.fmt0(v.min()) + " bis " + Calc.fmt0(v.max()) + " kWh"
                }
                val selName = Extras.COMPARE_MODELS.firstOrNull { it.first == selModel }?.second ?: "ICON"
                val modelFk = if (eveningSwitch || d0.kwh <= 0.0) 1.0 else (cmp(d0, selModel)?.let { it / d0.kwh } ?: 1.0)
                // Satelliten-Korrektur (heute): gemessene Einstrahlung gegen das gewählte Modell; nur bei deutlicher Abweichung
                val satMap = vm.sat[plant.id]
                var dCnt = 0; var dSm = 0.0; var dSs = 0.0; var dSmIcon = 0.0
                val satFactor: Double? = if (satMap == null || nowC == null || eveningSwitch) null else {
                    var sm = 0.0; var ss = 0.0; var cnt = 0; var smi = 0.0
                    for (i in 0..Math.floor(nowC).toInt().coerceAtMost(forecast.hours.size - 1)) {
                        val h = forecast.hours[i]
                        if (h.date != d0.date || h.gti < 40.0) continue
                        val sv = satMap[h.time] ?: continue
                        sm += h.gti * modelFk; smi += h.gti; ss += sv; cnt++
                    }
                    dCnt = cnt; dSm = sm; dSs = ss; dSmIcon = smi
                    if (cnt >= 1 && smi >= 80.0 && sm > 0.0 && (ss / sm < (if (cnt >= 2) 0.85 else 0.7) || ss / sm > (if (cnt >= 2) 1.15 else 1.3))) (ss / sm).coerceIn(0.05, 1.6) else null
                }
                // Frühe Schätzung vor genug Satellitendaten: beobachtete Bewölkung (DWD) gegen Bewölkung des gewählten Modells
                val obs = vm.obsCloud[plant.id]
                var stationDialog by remember { mutableStateOf(false) }
                var dampDialog by remember { mutableStateOf(false) }
                if (dampDialog) DampDialog(plant, { vm.setCorrExp(plant, it) }, { dampDialog = false })
                if (stationDialog) ObsStationDialog(plant, { vm.setObsStation(plant, it); stationDialog = false }, { stationDialog = false })
                var modelCloud: Double? = null
                // Nur nach Sonnenaufgang: eine Beobachtung in der Nacht sagt nichts über die Bewölkung am Tag
                val riseMin = sunNow?.first?.split(":")?.let { (it[0].toInt() * 60 + it[1].toInt()) }
                val beforeRise = riseMin == null || nowZ.hour * 60 + nowZ.minute < riseMin
                val obsFactor: Double? = if (satFactor != null || obs == null || nowC == null || eveningSwitch || beforeRise) null else {
                    var wc = 0.0; var ww = 0.0
                    for (i in (Math.floor(nowC).toInt() + 1) until minOf(d0.end, forecast.hours.size)) {
                        val h = forecast.hours[i]
                        if (h.gti > 50.0) { wc += (modelsMap?.get("$selModel#cloud")?.get(h.time) ?: h.cloud) * h.gti; ww += h.gti }
                    }
                    if (ww <= 0.0) null else {
                        val mc = wc / ww
                        modelCloud = mc
                        fun tr(c: Double) = 1.0 - 0.75 * Math.pow((c / 100.0).coerceIn(0.0, 1.0), 3.4)
                        val f = tr(obs.pct) / tr(mc)
                        if (obs.pct >= 85.0) f.coerceIn(0.15, 1.0) else null
                    }
                }
                // Gedämpft (Exponent 0,4): Satellit und DWD unterschätzen bei dichter Decke das tatsächliche Licht
                val corrDay = Math.pow(satFactor ?: obsFactor ?: 1.0, plant.corrExp)
                // Mit Satellitenmessung: vergangener Teil des Tages aus der Messung. Für den Rest zählt nur die Abweichung der letzten ein bis zwei Stunden:
                // Klart es auf, fällt die Korrektur weg; ziehen Wolken auf, greift sie sofort. Ohne Satellitendaten: Tageswert des Modells (ggf. nach DWD-Bewölkung).
                // Ob die letzten Stunden hell genug für einen Satellitenvergleich waren, wird am Modell-neutralen Wert (ICON) entschieden,
    // sonst hinge die Korrektur davon ab, welches Modell gewählt ist.
    var recentSmi = 0.0
    if (satMap != null && nowC != null && !eveningSwitch) {
        val lastH = Math.floor(nowC).toInt().coerceAtMost(forecast.hours.size - 1)
        for (i in maxOf(0, lastH - 1)..lastH) {
            val h = forecast.hours[i]
            if (h.date != d0.date || h.gti < 40.0 || satMap[h.time] == null) continue
            recentSmi += h.gti
        }
    }
    val haveSat = satMap != null && nowC != null && !eveningSwitch && dCnt >= 1 && recentSmi >= 60.0
                val recentFactor: Double? = if (!haveSat) null else {
                    var sm2 = 0.0; var ss2 = 0.0; var cnt2 = 0
                    val last = Math.floor(nowC!!).toInt().coerceAtMost(forecast.hours.size - 1)
                    for (i in maxOf(0, last - 1)..last) {
                        val h = forecast.hours[i]
                        if (h.date != d0.date || h.gti < 40.0) continue
                        val sv = satMap!![h.time] ?: continue
                        sm2 += h.gti * modelFk; ss2 += sv; cnt2++
                    }
                    if (cnt2 >= 1 && sm2 > 0.0 && (ss2 / sm2 < 0.85 || ss2 / sm2 > 1.15)) (ss2 / sm2).coerceIn(0.05, 1.6) else null
                }
                val corr = if (haveSat) Math.pow(recentFactor ?: 1.0, plant.corrExp) else corrDay
                val satIcon = if (haveSat && dSmIcon > 0.0) (if (satFactor != null) Math.pow(modelFk, 1.0 - plant.corrExp) * Math.pow(dSs / dSmIcon, plant.corrExp) else modelFk) else null
                val restSel = restModel?.let { it * modelFk * corr }
                val todayTotal = if (satIcon != null && restSel != null) (d0.kwh - (restModel ?: 0.0)) * satIcon + restSel else d0.kwh * modelFk * corr
                val fk = if (d0.kwh > 0.0) todayTotal / d0.kwh else 1.0
                // Abgeschlossene Tage (gestern, vorgestern, heute nach dem Abend-Umschalten): ganzer Tag aus der Satellitenmessung statt reinem Modellwert
                fun satDay(d: Day): Double? {
                    val sm = satMap ?: return null
                    var ss = 0.0; var gg = 0.0; var cnt = 0
                    for (h in (full ?: forecast).hours) {
                        if (h.date != d.date || h.gti < 40.0) continue
                        val sv = sm[h.time] ?: continue
                        ss += sv; gg += h.gti; cnt++
                    }
                    if (cnt < 3 || gg < 150.0) return null
                    val r = ss / gg
                    return if (r < 0.85 || r > 1.15) Math.pow(r.coerceIn(0.05, 1.6), plant.corrExp) else 1.0
                }
                // Tageswerte für Diagramme und Summen: gewähltes Modell
                fun adjDay(d: Day): Day {
                    val sun = modelsMap?.get("$selModel#sun")?.get(d.date)
                    val sunScale = if (d.date == d0.date && !eveningSwitch) (if (haveSat && d0.kwh * modelFk > 0.0) todayTotal / (d0.kwh * modelFk) else corr) else if (d.date < d0.date || d.date == d0.date) (satDay(d) ?: 1.0) else 1.0
                    val d2 = if (sun != null) d.copy(sunH = sun * sunScale) else d.copy(sunH = d.sunH?.let { it * sunScale })
                    val done = d.date < d0.date || (d.date == d0.date && eveningSwitch)
                    val sd = if (done) satDay(d) else null
                    val kw = if (d.date == d0.date && !eveningSwitch) todayTotal else if (sd != null) d.kwh * sd else (cmp(d, selModel) ?: d.kwh)
                    return d2.copy(kwh = kw, peak = if (d.kwh > 0.0) d.peak * kw / d.kwh else d.peak)
                }
                val dayListA = dayList.map { adjDay(it) }
                val total = dayListA.sumOf { it.kwh }
                val best = dayListA.maxByOrNull { it.kwh } ?: adjDay(t0)
                val diagText = "Diagnose: DWD-Bewölkung " + (obs?.let { Calc.fmt0(it.pct) + " %" + (it.station?.let { st -> " (" + st + (it.km?.let { k -> ", " + Calc.fmt0(k) + " km" } ?: "") + ")" } ?: "") } ?: "keine Daten") +
                    " · Satellit: " + (if (satMap == null) "keine Daten" else if (dCnt == 0) "noch keine vergleichbare Stunde" else dCnt.toString() + " Std., Messung " + Calc.fmt0(dSs / dCnt) + " gegen Modell " + Calc.fmt0(dSm / dCnt) + " W/m²") +
                    " · Korrektur Resttag " + Calc.fmt2(corr) + " (Anpassung " + Calc.fmt0(plant.corrExp * 100) + " %)"
                val rest = if (satIcon != null) restSel else restModel?.let { it * fk }

                val uvNow = nowC?.let { c ->
                    val cur = forecast.hours.getOrNull(Math.floor(c).toInt() + 1)?.uv ?: 0.0
                    if (cur > 0.0) cur else d0.uvMax
                }?.takeIf { it > 0.0 }
                val curH = nowC?.let { forecast.hours.getOrNull(Math.floor(it).toInt() + 1) }
                if (curH != null) {
                    val shapeJ = RoundedCornerShape(14.dp)
                    Box(
                        Modifier.fillMaxWidth().clip(shapeJ).background(cardBrush(Panel2)).border(1.dp, Gold.copy(alpha = 0.55f), shapeJ).padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Column {
                            Row(Modifier.padding(end = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(Calc.fmt1(curH.temp) + " °C", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Ink)
                                Column {
                                    Text("Wolken " + Calc.fmt0(curH.cloud) + " %", fontSize = 14.sp, color = Muted, lineHeight = 16.sp)
                                    Text(Extras.codeText(curH), fontSize = 14.sp, color = Ink, lineHeight = 16.sp)
                                }
                            }
                            var showWindInfo by remember { mutableStateOf(false) }
                            var showSunInfo by remember { mutableStateOf(false) }
                            var showSunHInfo by remember { mutableStateOf(false) }
                            // Sonnenstunden: Gesamt und Rest stammen aus denselben Stundenwerten (nie Rest größer/kleiner als passend)
                            val sunT = d0.sunH
                            val sunR = nowC?.let { c -> if (d0.sunH == null) null else (Math.floor(c).toInt() + 1 until d0.end).sumOf { forecast.hours.getOrNull(it)?.sunH?.coerceAtLeast(0.0) ?: 0.0 } }
                            val lineTxt = androidx.compose.ui.text.buildAnnotatedString {
                                val link = androidx.compose.ui.text.SpanStyle(color = Gold, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
                                uvNow?.let { append("UV-Index " + Calc.fmt1(it) + " · ") }
                                if (sunNow != null) {
                                    pushStringAnnotation("info", "sun"); withStyle(link) { append("Sonne") }; pop()
                                    append(" ⬆️ " + sunNow.first + "  ⬇️ " + sunNow.second)
                                }
                                if (curH.wind >= 0.0) {
                                    if (length > 0) append("\n")
                                    pushStringAnnotation("info", "wind"); withStyle(link) { append("Wind") }; pop()
                                    append(" " + Extras.windDirText(curH.windDir) + " " + Extras.bft(curH.wind) + " Bft")
                                }
                                if (curH.gust >= 20.0) append((if (curH.wind >= 0.0) " · " else (if (length > 0) "\n" else "")) + "Böen " + Calc.fmt0(curH.gust) + " km/h")
                                if (sunT != null) {
                                    append(if (length > 0) " · " else "")
                                    pushStringAnnotation("info", "sunh"); withStyle(link) { append("Sonne") }; pop()
                                    append(" " + Calc.fmt1(sunT) + " h" + (if (sunR != null) ", noch " + Calc.fmt1(sunR) + " h" else ""))
                                }
                            }
                            androidx.compose.foundation.text.ClickableText(
                                text = lineTxt,
                                style = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = Muted, lineHeight = 16.sp),
                                onClick = { off ->
                                    lineTxt.getStringAnnotations("info", off, off).firstOrNull()?.let { a -> if (a.item == "wind") showWindInfo = true else if (a.item == "sunh") showSunHInfo = true else showSunInfo = true }
                                }
                            )
                            if (showWindInfo) WindInfoDialog(if (curH.wind >= 0.0) Extras.bft(curH.wind) else -1) { showWindInfo = false }
                            if (showSunHInfo) androidx.compose.material3.AlertDialog(
                                onDismissRequest = { showSunHInfo = false },
                                confirmButton = { androidx.compose.material3.TextButton(onClick = { showSunHInfo = false }) { Text("OK") } },
                                title = { Text("Sonnenstunden") },
                                text = {
                                    Text(
                                        "Die Zahl ist die Sonnenscheindauer für heute: Stunden, in denen die Sonne direkt scheint. „noch“ ist der Teil bis Sonnenuntergang, der noch vor dir liegt. " +
                                            "Beide Werte stammen aus denselben Stundenwerten von Open-Meteo (Feld Sonnenscheindauer) für deinen Standort. " +
                                            "Die Sonnenstunden sind unabhängig vom Wettermodell, das du gewählt hast. " +
                                            "Der Wert ist eine Vorhersage, keine Messung. Bei dichter Bewölkung ist er klein oder null.",
                                        fontSize = 14.sp
                                    )
                                }
                            )
                            if (showSunInfo) SunInfoDialog(plant.lat, plant.lon, forecast.timezone) { showSunInfo = false }
                        }
                        WeatherIcon(Extras.kindOfHour(curH), Modifier.align(Alignment.TopEnd))
                    }
                }
                // Erste volle kWh des Tages: Stundenleistung (nach gewähltem Modell und Korrektur) aufsummiert, innerhalb der Stunde interpoliert
                val firstKwh: String? = if (eveningSwitch) null else {
                    var cum = 0.0
                    var res: String? = null
                    for (i in d0.start until minOf(d0.end, forecast.hours.size)) {
                        val e = forecast.hours[i].power / 1000.0 * fk
                        if (e <= 0.0) continue
                        if (cum + e >= 1.0) {
                            val mins = Math.round(((forecast.hours[i].hour - 1) + (1.0 - cum) / e) * 60.0).toInt()
                            res = String.format(Locale.GERMANY, "%02d:%02d", mins / 60, mins % 60)
                            break
                        }
                        cum += e
                    }
                    if (res != null) "1. volle kWh um $res Uhr" else "Heute keine volle kWh"
                }
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile(if (eveningSwitch) "Morgen" else "Heute", Calc.fmt1(if (eveningSwitch) adjDay(t0).kwh else t0.kwh * fk), "kWh", if (eveningSwitch) (spread(t0)?.let { it + "\n" } ?: "") + "Spitze " + Calc.fmt0(t0.peak) + " W gegen " + t0.peakHour + " Uhr" else if (rest != null) "noch " + Calc.fmt1(rest) + " kWh bis Sonnenuntergang" else "ganzer Tag",
                        Modifier.weight(1f).fillMaxHeight(), icon = Extras.kindOf(t0), bg = TileToday, mutedColor = Color(0xFFFFE6DA), foot = firstKwh)
                    Tile(if (eveningSwitch) "Übermorgen" else "Morgen", t1?.let { Calc.fmt1(adjDay(it).kwh) } ?: "–", "kWh", t1?.let { (spread(t1)?.let { q -> q + "\n" } ?: "") + "Spitze " + Calc.fmt0(it.peak) + " W gegen " + it.peakHour + " Uhr" } ?: "",
                        Modifier.weight(1f).fillMaxHeight(), icon = t1?.let { Extras.kindOf(it) }, bg = TileTomorrow, mutedColor = Color(0xFFFFEBD6))
                }
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Tile("\u2211 nächste " + dayList.size.toString() + " Tage", Calc.fmt0(total), "kWh", "Ø " + Calc.fmt1(total / dayList.size) + " kWh pro Tag", Modifier.weight(1f).fillMaxHeight(), bg = Color(0xFF4A5D23), mutedColor = Color(0xFFE6EBD0), inkColor = Color.White)
                    Tile(dayList.size.toString() + "-Tage-Maximum am", Calc.weekday(best.date) + " " + Calc.dm(best.date), null, Calc.fmt1(best.kwh) + " kWh erwartet", Modifier.weight(1f).fillMaxHeight(), bg = Color(0xFFEE9F27), mutedColor = Color.Black, inkColor = Color.Black)
                }

                val nowKw = nowC?.let { forecast.hours.getOrNull(Math.floor(it).toInt() + 1)?.power?.div(1000.0)?.times(if (satIcon != null) modelFk * corr else fk) }
                val renFc = remember { mutableStateOf<List<Pair<Long, Double>>?>(null) }
                val swFc = remember { mutableStateOf<Pair<Map<Long, Double>, Map<Long, Double>>?>(null) }
                val capFc = remember { mutableStateOf<Extras.Capacity?>(null) }
                val exportFc = remember { mutableStateOf<Double?>(null) }
                val fcCtx = androidx.compose.ui.platform.LocalContext.current.applicationContext
                LaunchedEffect(Unit) { renFc.value = Extras.loadRenForecast(fcCtx); swFc.value = Extras.loadSolarWindForecast(fcCtx); capFc.value = try { Extras.loadCapacity() } catch (e: Exception) { null }; exportFc.value = try { Extras.netExportGw(Extras.loadMixSeries(0)) } catch (e: Exception) { null } }
                if (eveningSwitch && d1 != null) TomorrowCard(adjDay(d1).kwh, adjDay(d1).sunH, firstKwh = run {
                    var cum = 0.0
                    var res: String? = null
                    for (h in forecast.hours.subList(d1.start, minOf(d1.end, forecast.hours.size))) {
                        val e = h.power / 1000.0
                        if (e > 0.0 && cum + e >= 1.0) {
                            val mins = Math.round(((h.hour - 1) + (1.0 - cum) / e) * 60).toInt()
                            res = String.format(java.util.Locale.GERMANY, "%02d:%02d", mins / 60, mins % 60)
                            break
                        }
                        cum += e
                    }
                    res
                })
                else if (rest != null) TodayCard(total = d0.kwh * fk, rest = rest, diag = diagText, stationLabel = obs?.station?.let { st -> st + (obs?.km?.let { k -> ", " + Calc.fmt0(k) + " km" } ?: "") }, onStation = { stationDialog = true }, dampLabel = Calc.fmt0(plant.corrExp * 100) + " %", onDamp = { dampDialog = true }, satNote = satFactor?.let { "Korrigiert nach Satellitenmessung (Einstrahlung bisher " + Calc.fmt0(it * 100) + " % des Modells " + selName + "). Modellprognose war " + Calc.fmt1(d0.kwh * modelFk) + " kWh." } ?: obsFactor?.let { "Frühe Schätzung nach beobachteter Bewölkung (DWD" + (obs?.station?.let { st -> ", " + st } ?: "") + ": " + Calc.fmt0(obs?.pct ?: 0.0) + " %, Modell: " + Calc.fmt0(modelCloud ?: 0.0) + " %). Modellprognose war " + Calc.fmt1(d0.kwh * modelFk) + " kWh." } ?: ("Modell " + selName + ". " + (spread(d0) ?: "") + " „Bisher“ aus dem Wetter berechnet, nicht gemessen."), nowKw = nowKw, sunTotal = adjDay(d0).sunH, sunRest = nowC?.let { c -> if (d0.sunH == null) null else (Math.floor(c).toInt() + 1 until d0.end).sumOf { forecast.hours.getOrNull(it)?.sunH?.coerceAtLeast(0.0) ?: 0.0 } * (if (d0.sunH > 0.0) (adjDay(d0).sunH ?: d0.sunH) / d0.sunH else 1.0) })
                fun scaleHours(f0: Forecast): Forecast {
                    val ratio = f0.days.associate { d -> d.date to (if (d.kwh > 0.0) adjDay(d).kwh / d.kwh else 1.0) }
                    val cm = modelsMap?.get("$selModel#cloud"); val tm = modelsMap?.get("$selModel#temp"); val rm = modelsMap?.get("$selModel#rain")
                    val sn = modelsMap?.get("$selModel#snow"); val co = modelsMap?.get("$selModel#code"); val gu = modelsMap?.get("$selModel#gust"); val uvm = modelsMap?.get("$selModel#uv")
                    val hrs = f0.hours.map { h ->
                        val r = ratio[h.date] ?: 1.0
                        h.copy(
                            power = h.power * r, cloud = cm?.get(h.time) ?: h.cloud, temp = tm?.get(h.time) ?: h.temp, precip = rm?.get(h.time) ?: h.precip,
                            snowCm = sn?.get(h.time) ?: h.snowCm, code = co?.get(h.time)?.toInt() ?: h.code, gust = gu?.get(h.time) ?: h.gust, uv = uvm?.get(h.time) ?: h.uv
                        )
                    }
                    val days2 = f0.days.map { d ->
                        val dh = hrs.filter { it.date == d.date }
                        val dd = adjDay(d)
                        if (dh.isEmpty() || cm == null) dd else {
                            val day = dh.filter { it.gti > 0.0 }
                            dd.copy(
                                cloudAvg = if (day.isEmpty()) dd.cloudAvg else day.map { it.cloud }.average(),
                                tempAvg = if (tm == null) dd.tempAvg else dh.map { it.temp }.average(),
                                rainMm = if (rm == null) dd.rainMm else dh.sumOf { it.precip },
                                snowCm = if (sn == null) dd.snowCm else dh.sumOf { it.snowCm },
                                thunder = if (co == null) dd.thunder else dh.any { it.code == 95 || it.code == 96 || it.code == 99 },
                                hail = if (co == null) dd.hail else dh.any { it.code == 96 || it.code == 99 },
                                gustMax = if (gu == null) dd.gustMax else dh.maxOf { it.gust },
                                uvMax = if (uvm == null) dd.uvMax else dh.maxOf { it.uv }
                            )
                        }
                    }
                    return f0.copy(days = days2, hours = hrs)
                }
                val dayF = scaleHours(full ?: forecast)
                val hourF = if (range == -2) dayF else scaleHours(forecast)
                val hourNow = if (range == -2 && full != null) nowFull else nowC
                val nowIdx = hourNow?.let { (Math.floor(it).toInt() + 1).coerceIn(0, (hourF.hours.size - 1).coerceAtLeast(0)) }
                val hourCount = when (range) {
                    -2 -> hourF.days.getOrNull(hourF.todayIndex)?.end ?: 24
                    1 -> 24
                    7 -> forecast.hours.size
                    else -> 72
                }

                SectionCard(title = "Ertrag pro Tag (kWh)") {
                    val sd = selDay
                    Text(
                        if (sd != null && sd < dayF.days.size) dayInfo(dayF.days[sd]) else "Tippe auf einen Balken für Details.\n ",
                        fontSize = 12.5.sp, color = Muted, lineHeight = 17.sp
                    )
                    DailyChart(f = dayF, selected = sd, onSelect = { selDay = it })
                }

                run {
                    // Ist die Quelle älter als 3 Stunden, dürfen die Netzdaten nicht als "jetzt" gelten (sonst steht nachmittags "Nacht"/"jetzt Überschuss" vom Vorabend)
                    val ms0 = vm.mixSeries[0]
                    val mixStale = ms0 != null && ms0.t.isNotEmpty() && (java.time.Instant.now().epochSecond - ms0.t.last()) > 10800L
                    val plan = Extras.chargePlan(
                        forecast.days.take(5).map { dd -> val adjK = adjDay(dd).kwh; val sc = if (dd.kwh > 0.0) adjK / dd.kwh else 1.0; Extras.ChargeDay(java.time.LocalDate.parse(dd.date), adjK, forecast.hours.subList(dd.start, minOf(dd.end, forecast.hours.size)).map { hh -> hh.copy(power = hh.power * sc) }) },
                        vm.prices, renFc.value, java.time.Instant.now().epochSecond, swFc.value, capFc.value,
                        if (mixStale) null else (Extras.netExportGw(vm.mixSeries[0]) ?: exportFc.value),
                        (if (mixStale) null else vm.mixSeries[0])?.v?.get("Wind")?.let { w -> w.lastOrNull { !it.isNaN() } }?.div(1000.0),
                        (if (mixStale) null else Extras.lastNowGw(vm.mixSeries[0])), Extras.nightLoadGw(vm.mixSeries[11]),
                        if (mixStale) null else vm.mixSeries[0]?.renShare
                    )
                    if (plan != null) ChargeCard(plan, selName)
                }

                modelsMap?.let { mm ->
                    val mt0 = dayList[0]
                    val mt1 = dayList.getOrNull(1)
                    ModelCard(
                        Extras.COMPARE_MODELS.map { (id, nm) -> ModelRow(id, nm, cmp(mt0, id), cmp(mt1, id), mm["$id#sun"]?.get(mt0.date), mt1?.let { mm["$id#sun"]?.get(it.date) }) },
                        Calc.weekday(mt0.date) + " " + Calc.dm(mt0.date), mt1?.let { Calc.weekday(it.date) + " " + Calc.dm(it.date) } ?: "",
                        selModel
                    ) { id -> selModel = id; ctxUi.getSharedPreferences("sp_ui", 0).edit().putString("model", id).apply() }
                }
                SectionCard(
                    title = "Leistung pro Stunde (Watt)",
                    tile3d = true, bevel = true,
                    // gleiche Farbe je Zeitraum wie bei "Bewölkung und Temperatur"
                    bg = when (range) { -2 -> Color(0xFFE0951A); 1 -> Color(0xFFD24E01); 3 -> Color(0xFF6A7F14); else -> Color(0xFF4A2C17) },
                    borderColor = Color(0xFFF08A70),
                                    mutedColor = if (range == -2) Color(0xFF4A2C0A) else WarmMuted,
                    inkColor = if (range == -2) Color(0xFF2A1B08) else Ink,
                ) {
                    RangeChips(range) { range = it; selHour = null; selWx = null }
                    val sh = selHour
                    Text(
                        if (sh != null && sh < hourF.hours.size) hourInfo(hourF, sh)
                        else if (nowIdx != null && hourF.hours.isNotEmpty()) "Jetzt · " + hourInfo(hourF, nowIdx)
                        else "\n ",
                        fontSize = 12.5.sp, color = WarmMuted, lineHeight = 17.sp
                    )
                    HourlyChart(
                        f = hourF,
                        count = hourCount,
                        nowC = hourNow,
                        selected = sh,
                        onSelect = { selHour = it },
                        ink = if (range == -2) Color(0xFF2A1B08) else Ink,
                        muted = if (range == -2) Color(0xFF4A2C0A) else WarmMuted,
                        grid = if (range == -2) Color(0x33000000) else Color(0x33FFFFFF),
                        axis = if (range == -2) Color(0x66000000) else Color(0x66FFFFFF),
                        lineColor = Color.Black,
                        shade = range == 1,
                        face = when (range) { -2 -> Color(0xFFE0951A); 1 -> Color(0xFFD24E01); 3 -> Color(0xFF6A7F14); else -> Color(0xFF4A2C17) },
                        sunOf = { dt ->
                            Calc.sunTimes(plant.lat, plant.lon, forecast?.timezone ?: "Europe/Berlin", java.time.LocalDate.parse(dt))?.let { (a, b) ->
                                (a.substring(0, 2).toInt() + a.substring(3, 5).toInt() / 60f) to (b.substring(0, 2).toInt() + b.substring(3, 5).toInt() / 60f)
                            }
                        }
                    )
                    Text("Tippe oder wische ins Diagramm für Details.", fontSize = 11.5.sp, color = if (range == -2) Color(0xFF4A2C0A) else WarmMuted)
                }

                val pf = dayF
                val shown = (0 until pf.days.size).toList()
                if (shown.isNotEmpty()) {
                    val maxP = pf.hours.maxOfOrNull { it.power } ?: 0.0
                    val (stepW, topW) = Calc.niceScale(maxP, doubleArrayOf(100.0, 200.0, 250.0, 500.0, 1000.0, 2000.0, 2500.0, 5000.0, 10000.0), 3)
                    val temps = shown.flatMap { k -> pf.hours.subList(pf.days[k].start, minOf(pf.days[k].end, pf.hours.size)).map { it.temp } }
                    val tMin = Math.floor(temps.minOrNull() ?: 0.0)
                    val tMax = Math.ceil(temps.maxOrNull() ?: 10.0)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("Tage im Überblick", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = Gold, modifier = Modifier.weight(1f))
                        if (shown.size > 1) Text("← wischen →", fontSize = 12.sp, color = Muted)
                    }
                    DayPager(shown.size, pf.todayIndex.coerceIn(0, shown.size - 1)) { i ->
                        // Kachelfarben wie in E-Rechnung: vergangene Tage dunkelgrün, heute rot, danach Amber, Gold, Ocker, Oliv, Grün, Braun im Wechsel
                        val upcoming = listOf(Color(0xFFE17601), Color(0xFFE5A92B), Color(0xFFD88120), Color(0xFF7A8F1E), Color(0xFF2F7A5A), Color(0xFF9A6A44))
                        val col = when {
                            i < pf.todayIndex -> Color(0xFF2E6B52)
                            i == pf.todayIndex -> Color(0xFFC23A1E)
                            else -> upcoming[(i - pf.todayIndex - 1) % upcoming.size]
                        }
                        DayCard(pf, i, topW, stepW, tMin, tMax, col)
                    }
                }

                val ys = sel.mapNotNull { p -> vm.years[p.id]?.let { p to it } }
                if (ys.isNotEmpty()) {
                    val kwpSum = ys.sumOf { it.first.kwp }
                    val weighted = (0 until 12).map { m -> ys.sumOf { it.second.perKwp[m] * it.first.kwp } / kwpSum }
                    val ytds = ys.map { vm.ytd[it.first.id] }
                    val marks = if (ytds.all { it != null }) (0 until 12).map { m -> ys.indices.sumOf { k -> ytds[k]!!.perKwp[m] * ys[k].first.kwp } } else null
                    YearCard(kwpSum, YearData(weighted, ys.first().second.label), marks)
                }

                vm.mixSeries[0]?.let { GridNowCard(it) }
                MixCard(vm.mixRange, vm.mixSeries[vm.mixRange], vm.mixRange in vm.mixFailed, vm.gas, vm.deWind?.let { Extras.windTrendDe(it, System.currentTimeMillis() / 1000) }) { vm.selectMix(it) }
                LaunchedEffect(Unit) { vm.ensureMix(11) }
                NetzLastCard(vm.mixSeries[11], vm.mixSeries[0], 11 in vm.mixFailed) { vm.retryMix(11) }
                SectionCard(
                    title = "Bewölkung und Temperatur",
                    tile3d = true,
                    // Je Zeitraum eine eigene, aufeinander abgestimmte Kachelfarbe (rot, orange, oliv, grün)
                    bg = when (range) { -2 -> Color(0xFFE0951A); 1 -> Color(0xFFD24E01); 3 -> Color(0xFF6A7F14); else -> Color(0xFF4A2C17) },
                    borderColor = Color(0xFFFFB27A),
                                    mutedColor = if (range == -2) Color(0xFF4A2C0A) else WarmMuted,
                    inkColor = if (range == -2) Color(0xFF2A1B08) else Ink,
                ) {
                    RangeChips(range) { range = it; selHour = null; selWx = null }
                    val sw = selWx
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text("━ Temperatur (°C, links)", fontSize = 11.5.sp, color = if (range == 1 || range == -2) Color.Black else TempColor)
                        Text("▇ Bewölkung (%, rechts)", fontSize = 11.5.sp, color = CloudColorLight)
                    }
                    Text(
                        if (sw != null && sw < hourF.hours.size) wxInfo(hourF, sw)
                        else if (nowIdx != null && hourF.hours.isNotEmpty()) "Jetzt · " + wxInfo(hourF, nowIdx)
                        else "\n ",
                        fontSize = 12.5.sp, color = WarmMuted, lineHeight = 17.sp
                    )
                    WeatherChart(
                        f = hourF,
                        count = hourCount,
                        nowC = hourNow,
                        selected = sw,
                        onSelect = { selWx = it },
                        ink = Ink,
                        muted = WarmMuted,
                        grid = Color(0x33FFFFFF),
                        axis = Color(0x66FFFFFF),
                        tempColor = if (range == 1 || range == -2) Color.Black else TempColor,
                        cloudColor = CloudColorLight
                    )
                    Text("Tippe oder wische ins Diagramm für Details.", fontSize = 11.5.sp, color = WarmMuted)
                }

                vm.selected?.let { sp -> ProfileCard(vm.profile[sp.id], vm.profileFailed, sp.lat, sp.lon, (full?.hours ?: emptyList()).associate { it.time.substring(0, 13) to it.temp }, (full?.hours ?: emptyList()).filter { it.wind >= 0.0 }.associate { it.time.substring(0, 13) to it.wind }) }

                SectionCard(title = "Tabelle", tile3d = true, bg = Color(0xFFB4601A), borderColor = Color(0xFFE8A060), mutedColor = WarmMuted) {
                    val maxKwh = dayF.days.maxOfOrNull { it.kwh }?.coerceAtLeast(0.1) ?: 1.0
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0x33000000)).padding(horizontal = 8.dp, vertical = 5.dp)
                    ) {
                        listOf("Tag" to 1.2f, "Ertrag" to 1.15f, "Spitze" to 0.95f, "Wolken" to 0.8f, "Sonne" to 0.75f).forEach { (t, w) ->
                            Text(t, fontSize = 11.sp, color = GoldLight, fontWeight = FontWeight.Bold, modifier = Modifier.weight(w))
                        }
                    }
                    dayF.days.forEachIndexed { k, d ->
                        val today = k == dayF.todayIndex
                        val ink = if (today) Color(0xFF2B1600) else Ink
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (today) Brush.verticalGradient(listOf(Color(0xFFFFE08A), Color(0xFFE5A92B)))
                                    else Brush.verticalGradient(listOf(Color(if (k % 2 == 0) 0x1AFFFFFF else 0x0DFFFFFF), Color(if (k % 2 == 0) 0x1AFFFFFF else 0x0DFFFFFF)))
                                )
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text((k - dayF.todayIndex).let { rel -> if (rel == 0) "Heute" else if (rel == -2 || rel == -1 || rel == 1) Calc.dm(d.date) else Calc.weekday(d.date) + " " + Calc.dm(d.date) }, fontSize = 13.sp, color = ink, fontWeight = if (today) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1.2f))
                            Column(Modifier.weight(1.15f).padding(end = 8.dp)) {
                                Text(Calc.fmt1(d.kwh) + " kWh", fontSize = 13.sp, color = ink, fontWeight = FontWeight.SemiBold)
                                Box(Modifier.fillMaxWidth().padding(top = 2.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33000000))) {
                                    Box(Modifier.fillMaxWidth(fraction = (d.kwh / maxKwh).toFloat().coerceIn(0.03f, 1f)).fillMaxHeight().background(if (today) Color(0xFFC23A1E) else GoldSoft))
                                }
                            }
                            Text(Calc.fmt1(d.peak / 1000.0) + " kW", fontSize = 13.sp, color = ink, modifier = Modifier.weight(0.95f))
                            Text(d.cloudAvg?.let { Calc.fmt0(it) + " %" } ?: "–", fontSize = 13.sp, color = ink, modifier = Modifier.weight(0.8f))
                            Text(d.sunH?.let { Calc.fmt1(it) + " h" } ?: "–", fontSize = 13.sp, color = ink, modifier = Modifier.weight(0.75f))
                        }
                    }
                }

                vm.prices?.let { pr -> if (pr.isNotEmpty()) PriceCard(pr, nowSec) }
            }

            DonateCard()

            var srcOpen by remember { mutableStateOf(false) }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { srcOpen = !srcOpen }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Quellen", fontSize = 12.sp, color = Muted, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(if (srcOpen) "Zuklappen ▴" else "Aufklappen ▾", fontSize = 12.sp, color = Gold, fontWeight = FontWeight.SemiBold)
                }
                androidx.compose.animation.AnimatedVisibility(visible = srcOpen) {
                  Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                listOf(
                    "Wetter, Wolken" to "Open-Meteo.com (CC BY 4.0)",
                    "Jahreswerte" to "PVGIS, Europäische Kommission (JRC)",
                    "Strommix, Last, Börsenpreise" to "Energy-Charts, Fraunhofer ISE (CC BY 4.0)",
                    "Ersatz bei Störungen" to "ENTSO-E Transparency Platform, aWATTar",
                    "Import/Export" to "ENTSO-E",
                    "Börsenpreis-Aufschläge" to "BDEW-Strompreisanalyse",
                    "Gasspeicher" to "GIE AGSI+",
                    "Akkuspeicher" to "Energy-Charts (Marktstammdatenregister)",
                    "Pumpspeicher" to "Bundesnetzagentur (SMARD)",
                    "Solar-Eigenverbrauch (Schätzung)" to "Fraunhofer ISE"
                ).forEach { (k, v) ->
                    Text(
                        androidx.compose.ui.text.buildAnnotatedString {
                            pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold))
                            append(k + ": ")
                            pop()
                            append(v)
                        },
                        fontSize = 11.5.sp, color = Muted, lineHeight = 15.sp
                    )
                }
                  }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    "Eine Idee von autoknigge.de",
                    fontSize = 12.sp, color = Muted, textDecoration = TextDecoration.Underline,
                    modifier = Modifier.clickable { uri.openUri(HOME_URL) }.padding(vertical = 6.dp)
                )
                Text(
                    "Datenschutz",
                    fontSize = 12.sp, color = Muted, textDecoration = TextDecoration.Underline,
                    modifier = Modifier.clickable { uri.openUri(PRIVACY_URL) }.padding(vertical = 6.dp)
                )
                Text(
                    "Impressum",
                    fontSize = 12.sp, color = Muted, textDecoration = TextDecoration.Underline,
                    modifier = Modifier.clickable { uri.openUri(IMPRINT_URL) }.padding(vertical = 6.dp)
                )
            }
        }
    }
}

/** Tageskacheln zum seitlichen Wischen, rastet auf der jeweiligen Kachel ein. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun DayPager(count: Int, start: Int, item: @Composable (Int) -> Unit) {
    val st = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = start)
    LazyRow(
        state = st,
        flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(st),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(count) { i ->
            Box(Modifier.fillParentMaxWidth(0.97f)) { item(i) }
        }
    }
}

@Composable
private fun PlantChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        border = androidx.compose.foundation.BorderStroke(1.5.dp, Gold),
        colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
            selectedContainerColor = TileToday,
            selectedLabelColor = Color.White
        )
    )
}

@Composable
private fun GroupDialog(vm: MainViewModel, onDismiss: () -> Unit) {
    var ids by remember { mutableStateOf(vm.selectedIds.toSet()) }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Gesamtleistung") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (vm.groups.isNotEmpty()) {
                    Text("Gespeicherte Gruppen", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    vm.groups.forEach { g ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                g.name + " (" + g.ids.size + " Anlagen)", fontSize = 14.sp,
                                modifier = Modifier.weight(1f).clickable { ids = g.ids.toSet(); name = g.name }.padding(vertical = 8.dp)
                            )
                            IconButton(onClick = { vm.deleteGroup(g.id) }) { Icon(Icons.Filled.Close, contentDescription = "Gruppe löschen") }
                        }
                    }
                    Text("Tippen lädt die Gruppe zum Ändern.", fontSize = 12.sp)
                }
                Text("Welche Anlagen sollen zusammengezählt werden?", fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                vm.plants.forEach { p ->
                    Row(
                        Modifier.fillMaxWidth().clickable { ids = if (p.id in ids) ids - p.id else ids + p.id },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        androidx.compose.material3.Checkbox(checked = p.id in ids, onCheckedChange = { ids = if (it) ids + p.id else ids - p.id })
                        Text(p.name + " · " + Calc.fmt1(p.kwp) + " kWp", fontSize = 14.sp)
                    }
                }
                TextButton(onClick = { ids = vm.plants.map { it.id }.toSet() }) { Text("Alle wählen") }
                androidx.compose.material3.OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("Als Gruppe speichern (Name, optional)") }, modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(enabled = ids.isNotEmpty(), onClick = {
                val list = vm.plants.map { it.id }.filter { it in ids }
                if (name.isNotBlank() && list.size >= 2) vm.saveGroup(name, list)
                vm.setSelection(list)
                onDismiss()
            }) { Text("Anzeigen") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

// ---------- Anlage anlegen und bearbeiten ----------

@Composable
fun PlantEditScreen(vm: MainViewModel, plantId: String?, canCancel: Boolean, onDone: () -> Unit, onDeleted: () -> Unit) {
    val existing = remember(plantId) { vm.plants.firstOrNull { it.id == plantId } }
    var name by remember { mutableStateOf(existing?.name ?: if (vm.plants.isEmpty()) "Meine Anlage" else "Anlage " + (vm.plants.size + 1)) }
    var place by remember { mutableStateOf(existing?.place ?: "") }
    var lat by remember { mutableStateOf(existing?.lat) }
    var lon by remember { mutableStateOf(existing?.lon) }
    var kwp by remember { mutableStateOf(existing?.kwp?.let { Calc.fmt1(it) } ?: "4,0") }
    var tilt by remember { mutableFloatStateOf((existing?.tilt ?: 35).toFloat()) }
    var az by remember { mutableFloatStateOf((existing?.az ?: 0).toFloat()) }
    var eff by remember { mutableStateOf((existing?.eff ?: 80).toString()) }
    var limit by remember { mutableStateOf(existing?.limitW?.takeIf { it > 0 }?.toString() ?: "") }
    var shades by remember { mutableStateOf(existing?.shades ?: emptyList()) }
    var shadeEdit by remember { mutableStateOf<Pair<Int, Shade>?>(null) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<GeoPlace>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchMsg by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var coords by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current

    fun applyLoc(l: android.location.Location) {
        lat = Math.round(l.latitude * 100000) / 100000.0
        lon = Math.round(l.longitude * 100000) / 100000.0
        place = "Mein Standort"
        results = emptyList(); searchMsg = null
    }

    fun useLocation() {
        try {
            val lm = ctx.getSystemService(android.content.Context.LOCATION_SERVICE) as android.location.LocationManager
            val provs = lm.getProviders(true)
            var best: android.location.Location? = null
            for (p in provs) {
                val l = try { lm.getLastKnownLocation(p) } catch (e: SecurityException) { null }
                if (l != null && (best == null || l.accuracy < best.accuracy)) best = l
            }
            if (best != null) applyLoc(best)
            else if (android.os.Build.VERSION.SDK_INT >= 30 && provs.isNotEmpty()) {
                searchMsg = "Standort wird ermittelt …"
                lm.getCurrentLocation(provs.first(), null, ctx.mainExecutor) { l ->
                    if (l != null) applyLoc(l) else searchMsg = "Standort konnte nicht ermittelt werden. Ist die Ortung am Handy eingeschaltet?"
                }
            } else searchMsg = "Standort konnte nicht ermittelt werden. Ist die Ortung am Handy eingeschaltet?"
        } catch (e: Exception) {
            searchMsg = "Standort konnte nicht ermittelt werden."
        }
    }
    val locLauncher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) useLocation() else searchMsg = "Ohne Standortfreigabe geht es über die Suche oder die Koordinaten."
    }

    fun doSearch() {
        val q = query.trim()
        if (q.isEmpty()) return
        scope.launch {
            searching = true
            searchMsg = null
            try {
                results = vm.search(q)
                if (results.isEmpty()) searchMsg = "Kein Treffer. Versuche es mit einem anderen Ortsnamen."
            } catch (e: Exception) {
                searchMsg = "Die Ortssuche ist gerade nicht erreichbar."
            } finally {
                searching = false
            }
        }
    }

    val kwpVal = kwp.replace(',', '.').toDoubleOrNull()
    val valid = lat != null && lon != null && kwpVal != null && kwpVal > 0.0
    val welcome = existing == null && vm.plants.isEmpty()
    shadeEdit?.let { (idx, sh) ->
        ShadeDialog(
            initial = sh,
            isNew = idx < 0,
            onSave = { n -> shades = if (idx < 0) shades + n else shades.mapIndexed { k, o -> if (k == idx) n else o }; shadeEdit = null },
            onDelete = { shades = shades.filterIndexed { k, _ -> k != idx }; shadeEdit = null },
            onDismiss = { shadeEdit = null }
        )
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (canCancel) IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück", tint = Ink) }
            Text(
                if (welcome) "Willkommen" else if (existing == null) "Neue Anlage" else "Anlage bearbeiten",
                fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink
            )
        }
        if (welcome) {
            Text(
                "Für die Prognose brauche ich den Standort deiner Anlage sowie Leistung, Neigung und Ausrichtung der Module. " +
                    "Alles bleibt auf deinem Gerät.",
                color = Muted, fontSize = 14.sp
            )
        }

        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name der Anlage") }, singleLine = true, modifier = Modifier.fillMaxWidth())

        SectionCard(title = "Standort") {
            Text(
                if (lat != null) "Gewählt: $place" else "Noch kein Ort gewählt",
                color = if (lat != null) Gold else Muted, fontSize = 14.sp
            )
            if (lat != null && lon != null) {
                Text("Breite " + String.format(Locale.US, "%.5f", lat) + "° · Länge " + String.format(Locale.US, "%.5f", lon) + "°", color = Ink, fontSize = 13.sp)
            }
            OutlinedButton(onClick = {
                val fine = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                val coarse = androidx.core.content.ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
                if (fine || coarse) useLocation() else locLauncher.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
            }, modifier = Modifier.fillMaxWidth()) { Text("📍 Standort des Handys verwenden") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query, onValueChange = { query = it }, label = { Text("Ort oder Postleitzahl suchen") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { doSearch() }),
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = { doSearch() }, enabled = !searching && query.isNotBlank()) {
                    Icon(Icons.Filled.Search, contentDescription = "Suchen")
                }
            }
            searchMsg?.let { Text(it, color = Muted, fontSize = 13.sp) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = coords, onValueChange = { coords = it }, label = { Text("Koordinaten, z. B. 53.1235, 8.8017") }, singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = {
                    val nums = Regex("-?\\d+(?:[.,]\\d+)?").findAll(coords).map { it.value.replace(',', '.').toDouble() }.toList()
                    if (nums.size >= 2 && nums[0] in -90.0..90.0 && nums[1] in -180.0..180.0) {
                        lat = nums[0]; lon = nums[1]
                        place = "Koordinaten"
                        coords = ""; searchMsg = null; results = emptyList()
                    } else searchMsg = "Koordinaten nicht erkannt. Beispiel: 53.1235, 8.8017 (Breite, Länge)."
                }, enabled = coords.isNotBlank()) { Text("OK") }
            }
            results.forEach { r ->
                Text(
                    r.label + "  (" + String.format(Locale.US, "%.2f, %.2f", r.lat, r.lon) + ")",
                    color = Ink, fontSize = 14.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Panel2)
                        .clickable {
                            place = r.name + (if (r.post.isNotBlank()) " (" + r.post + ")" else "")
                            lat = r.lat
                            lon = r.lon
                            results = emptyList()
                            query = ""
                        }
                        .padding(12.dp)
                )
            }
        }

        SectionCard(title = "Module") {
            OutlinedTextField(
                value = kwp, onValueChange = { kwp = it }, label = { Text("Modulleistung (kWp)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
            Text("Neigung: " + tilt.roundToInt() + "°", color = Ink, fontSize = 14.sp)
            Slider(value = tilt, onValueChange = { tilt = it }, valueRange = 0f..90f, steps = 89)
            Text("Ausrichtung: " + Calc.azName(az.roundToInt()) + " (" + az.roundToInt() + "°)", color = Ink, fontSize = 14.sp)
            Slider(value = az, onValueChange = { az = it }, valueRange = -180f..180f, steps = 71)
            Text("0° = Süd, −90° = Ost, 90° = West", color = Muted, fontSize = 12.sp)
        }

        SectionCard(title = "Verluste und Grenzen") {
            OutlinedTextField(
                value = eff, onValueChange = { eff = it.filter { c -> c.isDigit() }.take(3) }, label = { Text("Systemwirkungsgrad (%), üblich 75–90") }, singleLine = true,
                supportingText = { Text("Wechselrichter, Kabel, Verschmutzung. Üblich sind 80 bis 90.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = limit, onValueChange = { limit = it.filter { c -> c.isDigit() }.take(6) }, label = { Text("PV-Eingang max. (W), optional") }, singleLine = true,
                supportingText = { Text("Kappt die Prognose bei der Eingangsgrenze von Wechselrichter oder Laderegler. Leer = keine Grenze.") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
        }

        SectionCard(title = "Verschattung (Zeitfenster)") {
            Text(
                "Für Zeiten, in denen Baum, Haus oder Schornstein die Module beschatten: Die Prognose wird in dem Zeitfenster um den eingestellten Prozentsatz gemindert, an den gewählten Wochentagen.",
                color = Muted, fontSize = 12.5.sp
            )
            shades.forEachIndexed { i, sh ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Panel2).clickable { shadeEdit = i to sh }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(shadeText(sh), color = Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text("ändern", color = Gold, fontSize = 13.sp)
                }
            }
            TextButton(onClick = { shadeEdit = -1 to Shade(Shade.ALL_DAYS, 8 * 60, 10 * 60, 20) }) { Text("+ Zeitfenster hinzufügen") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = valid,
                onClick = {
                    val la = lat
                    val lo = lon
                    val kw = kwpVal
                    if (la != null && lo != null && kw != null) {
                        vm.savePlant(
                            Plant(
                                id = existing?.id ?: UUID.randomUUID().toString(),
                                name = name.trim().ifBlank { "Meine Anlage" },
                                place = place,
                                lat = la,
                                lon = lo,
                                kwp = kw,
                                tilt = tilt.roundToInt(),
                                az = az.roundToInt(),
                                eff = (eff.toIntOrNull() ?: 80).coerceIn(40, 100),
                                limitW = limit.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                                shades = shades,
                                obsStation = existing?.obsStation ?: ""
                            )
                        )
                        onDone()
                    }
                }
            ) { Text("Speichern") }
            if (canCancel) TextButton(onClick = onDone) { Text("Abbrechen") }
        }
        if (!valid) Text("Wähle einen Ort und gib eine Modulleistung größer 0 ein.", color = Muted, fontSize = 12.sp)

        if (existing != null) {
            if (!confirmDelete) {
                TextButton(onClick = { confirmDelete = true }) { Text("Anlage löschen", color = MaterialTheme.colorScheme.error) }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Wirklich löschen?", color = Ink, fontSize = 14.sp)
                    TextButton(onClick = {
                        vm.deletePlant(existing.id)
                        onDeleted()
                    }) { Text("Ja, löschen", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { confirmDelete = false }) { Text("Nein") }
                }
            }
        }
    }
}

private val DAY_NAMES = arrayOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

private fun minText(m: Int): String = if (m >= 1440) "24:00" else String.format(Locale.US, "%02d:%02d", m / 60, m % 60)

private fun daysText(mask: Int): String = when (mask) {
    Shade.ALL_DAYS -> "Täglich"
    31 -> "Mo–Fr"
    96 -> "Sa–So"
    else -> DAY_NAMES.filterIndexed { i, _ -> (mask shr i) and 1 == 1 }.joinToString(", ")
}

private fun shadeText(s: Shade): String = daysText(s.days) + " " + minText(s.startMin) + "–" + minText(s.endMin) + " Uhr · −" + s.pct + " %"

@Composable
private fun ShadeDialog(initial: Shade, isNew: Boolean, onSave: (Shade) -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    var days by remember { mutableStateOf(initial.days) }
    var start by remember { mutableFloatStateOf((initial.startMin / 15).toFloat()) }
    var end by remember { mutableFloatStateOf((initial.endMin / 15).toFloat()) }
    var pct by remember { mutableFloatStateOf(initial.pct.toFloat()) }
    val s = start.roundToInt() * 15
    val e = end.roundToInt() * 15
    val ok = days != 0 && e > s
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "Neues Zeitfenster" else "Zeitfenster ändern") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Wochentage", fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    DAY_NAMES.forEachIndexed { i, n ->
                        FilterChip(
                            selected = (days shr i) and 1 == 1,
                            onClick = { days = days xor (1 shl i) },
                            label = { Text(n, fontSize = 11.sp, maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Row {
                    TextButton(onClick = { days = Shade.ALL_DAYS }) { Text("Täglich", fontSize = 12.sp) }
                    TextButton(onClick = { days = 31 }) { Text("Mo–Fr", fontSize = 12.sp) }
                    TextButton(onClick = { days = 96 }) { Text("Sa–So", fontSize = 12.sp) }
                }
                Text("Von " + minText(s) + " Uhr", fontSize = 14.sp)
                Slider(value = start, onValueChange = { start = it }, valueRange = 0f..95f, steps = 94)
                Text("Bis " + minText(e) + " Uhr", fontSize = 14.sp)
                Slider(value = end, onValueChange = { end = it }, valueRange = 1f..96f, steps = 94)
                Text("Minderung: " + pct.roundToInt() + " %", fontSize = 14.sp)
                Slider(value = pct, onValueChange = { pct = it }, valueRange = 5f..100f, steps = 18)
                if (e <= s) Text("Das Ende muss nach dem Anfang liegen.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                if (!isNew) TextButton(onClick = onDelete) { Text("Zeitfenster löschen", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onSave(Shade(days, s, e, pct.roundToInt())) }) { Text("Übernehmen") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } }
    )
}

// ---------- Einstellungen ----------

@Composable
fun SettingsScreen(vm: MainViewModel, activity: ComponentActivity, onBack: () -> Unit) {
    val uri = LocalUriHandler.current
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.setNotify(true)
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Zurück", tint = Ink) }
            Text("Einstellungen", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        }

        SectionCard(title = "Tägliche Nachricht") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Tagesprognose als Benachrichtigung", color = Ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Switch(
                    checked = vm.notifyOn,
                    onCheckedChange = { on ->
                        val needsPermission = on && Build.VERSION.SDK_INT >= 33 &&
                            androidx.core.content.ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        if (needsPermission) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else vm.setNotify(on)
                    }
                )
            }
            if (vm.notifyOn) {
                Text("Uhrzeit (ungefähr)", color = Muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(6, 7, 8, 9).forEach { h ->
                        FilterChip(selected = vm.notifyHour == h, onClick = { vm.changeNotifyHour(h) }, label = { Text("$h Uhr") })
                    }
                }
            }
        }

        SectionCard(title = "Widget") {
            Text(
                "Halte auf dem Startbildschirm eine freie Stelle gedrückt, wähle Widgets und dann Solarprognose. " +
                    "Das Widget zeigt die gerade gewählte Anlage.",
                color = Muted, fontSize = 13.sp
            )
        }

        SectionCard(title = "Datenschutz und Impressum") {
            TextButton(onClick = { uri.openUri(PRIVACY_URL) }) { Text("Datenschutzerklärung öffnen") }
            TextButton(onClick = { uri.openUri(IMPRINT_URL) }) { Text("Impressum öffnen") }
        }

        SectionCard(title = "Info") {
            Text("Version " + BuildConfig.VERSION_NAME, color = Ink, fontSize = 14.sp)
            Text(
                "Wetter- und Strahlungsdaten: Open-Meteo.com, Lizenz CC BY 4.0. " +
                    "Jahreswerte: PVGIS, Europäische Kommission (JRC). " +
                    "Börsenpreise: Energy-Charts, Fraunhofer ISE, Lizenz CC BY 4.0. " +
                    "Die Prognose ist eine Modellrechnung und kein Messwert.",
                color = Muted, fontSize = 13.sp
            )
            TextButton(onClick = { uri.openUri("https://open-meteo.com/") }) { Text("open-meteo.com") }
            Text(
                "Eine Idee von autoknigge.de",
                color = Gold, fontSize = 14.sp, textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable { uri.openUri(HOME_URL) }.padding(vertical = 4.dp)
            )
        }
    }
}
