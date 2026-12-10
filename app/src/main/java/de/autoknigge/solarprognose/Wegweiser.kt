package de.autoknigge.solarprognose

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate

/** Zählwerte und Mittelwert des Preisindex für eine Stunde: Stufen 0 entlastet, 1 normal, 2 angespannt. */
class WgHour(val p: DoubleArray, val n: Int, val idx: Double) {
    val level: Int get() = if (p[1] >= p[0] && p[1] >= p[2]) 1 else if (p[2] > p[0]) 2 else 0
    /** 0 = völlig unsicher, 1 = eindeutig */
    val certainty: Double get() = if (n == 0) 0.0 else ((p.max() - 1.0 / 3.0) / (2.0 / 3.0)).coerceIn(0.0, 1.0)
}

class WgDay(val date: LocalDate, val type: Int, val usedType: Int, val hours: List<WgHour>, val samples: Int) {
    val few: Boolean get() = samples < 4
}

class WgData(val cells: String, val lo: Double, val hi: Double, val m: Double, val recent: Map<LocalDate, IntArray>, val parts: Int = 1, val total: Int = 1)

/**
 * Netz-Wegweiser: Statistik aus dem Worker (Tagestyp × Kalenderwoche × Stunde) und der Kalender für Tagestypen.
 * Der Tagestyp rechnet nach dem echten Kalender: ein 11.12. ist je nach Jahr ein anderer Wochentag, verglichen werden gleichartige Tage.
 */
object Wegweiser {
    private val NB = intArrayOf(53, 53, 53, 53, 53, 1, 1, 1)
    private val OFF = IntArray(8)
    private const val CELL = 5
    private const val MIN_SAMPLES = 4

    init {
        var t = 0
        for (i in 0 until 8) { OFF[i] = t; t += NB[i] * 24 }
    }

    // ---------- Kalender ----------

    private val holCache = HashMap<Int, Set<LocalDate>>()

    private fun easter(y: Int): LocalDate {
        val a = y % 19; val b = y / 100; val c = y % 100; val d = b / 4; val e = b % 4
        val f = (b + 8) / 25; val g = (b - f + 1) / 3; val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4; val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val mo = (h + l - 7 * m + 114) / 31
        val da = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(y, mo, da)
    }

    /** Gesetzliche Feiertage in Niedersachsen. */
    private fun holidays(y: Int): Set<LocalDate> = synchronized(holCache) {
        holCache.getOrPut(y) {
            val e = easter(y)
            setOf(
                LocalDate.of(y, 1, 1), LocalDate.of(y, 5, 1), LocalDate.of(y, 10, 3), LocalDate.of(y, 10, 31),
                LocalDate.of(y, 12, 25), LocalDate.of(y, 12, 26),
                e.minusDays(2), e.plusDays(1), e.plusDays(39), e.plusDays(50)
            )
        }
    }

    fun isHoliday(d: LocalDate): Boolean = holidays(d.year).contains(d)

    /** 0 Mo, 1 Di–Do, 2 Fr, 3 Sa, 4 So, 5 Feiertag, 6 Brückentag, 7 Heiligabend/Silvester. */
    fun dayType(d: LocalDate): Int {
        if (d.monthValue == 12 && (d.dayOfMonth == 24 || d.dayOfMonth == 31)) return 7
        if (isHoliday(d)) return 5
        val wd = d.dayOfWeek
        if ((wd == DayOfWeek.FRIDAY && isHoliday(d.minusDays(1))) || (wd == DayOfWeek.MONDAY && isHoliday(d.plusDays(1)))) return 6
        return when (wd) {
            DayOfWeek.MONDAY -> 0
            DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY -> 1
            DayOfWeek.FRIDAY -> 2
            DayOfWeek.SATURDAY -> 3
            else -> 4
        }
    }

    private val WOCHENTAG = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")

    fun typeName(d: LocalDate): String = when (dayType(d)) {
        5 -> "Feiertag"
        6 -> "Brückentag"
        7 -> if (d.dayOfMonth == 24) "Heiligabend" else "Silvester"
        else -> WOCHENTAG[d.dayOfWeek.value - 1]
    }

    /** Welche Vergleichstage dahinterstehen, in Worten. */
    fun basis(day: WgDay): String {
        val d = day.date
        val seas = if (day.usedType < 5) "rund um den ${d.dayOfMonth}.${d.monthValue}. (±3 Wochen)" else "aller Jahreszeiten"
        val what = when (day.usedType) {
            0 -> "Montage"
            1 -> "Dienstage bis Donnerstage"
            2 -> "Freitage"
            3 -> "Samstage"
            4 -> "Sonntage"
            5 -> "Feiertage"
            6 -> "Brückentage"
            else -> "Heiligabend und Silvester"
        }
        return if (day.usedType != day.type) "Zu wenige Vergleichstage, ersatzweise das Muster der $what"
        else "Vergleich: $what $seas, letzte 2,5 Jahre" + if (day.few) " · wenige Vergleichstage" else ""
    }

    // ---------- Statistik ----------

    private fun b36(s: String, i: Int, len: Int): Int = s.substring(i, i + len).toInt(36)

    private fun collect(data: WgData, t: Int, d: LocalDate, h: Int): WgHour {
        val bin = if (t < 5) minOf(52, (d.dayOfYear - 1) / 7) else 0
        val cnt = DoubleArray(3)
        var idxSum = 0.0
        var n = 0.0
        val range = if (t < 5) (-3..3) else (0..0)
        for (k in range) {
            val b = if (t < 5) ((bin + k) % 53 + 53) % 53 else 0
            val pos = (OFF[t] + b * 24 + h) * CELL
            if (pos + CELL > data.cells.length) continue
            val c0 = b36(data.cells, pos, 1); val c1 = b36(data.cells, pos + 1, 1); val c2 = b36(data.cells, pos + 2, 1)
            val cn = c0 + c1 + c2
            if (cn == 0) continue
            cnt[0] += c0.toDouble(); cnt[1] += c1.toDouble(); cnt[2] += c2.toDouble()
            idxSum += b36(data.cells, pos + 3, 2) / 100.0 * cn
            n += cn
        }
        if (n == 0.0) return WgHour(doubleArrayOf(0.0, 0.0, 0.0), 0, 1.0)
        return WgHour(doubleArrayOf(cnt[0] / n, cnt[1] / n, cnt[2] / n), n.toInt(), idxSum / n)
    }

    /** Statistik eines Tages mit Rückfall: zu wenige Vergleichstage beim Feiertagstyp nehmen das Sonntagsmuster. */
    fun day(data: WgData, d: LocalDate): WgDay {
        val t = dayType(d)
        var used = t
        var hours = List(24) { collect(data, used, d, it) }
        var samples = collect(data, used, d, 12).n
        val fallback = when (t) {
            7 -> 5
            5 -> 4
            6 -> if (d.dayOfWeek == DayOfWeek.FRIDAY) 2 else 0
            else -> -1
        }
        var guard = 0
        while (samples < MIN_SAMPLES && guard < 3) {
            val next = if (used == 7) 5 else if (used == 5) 4 else if (used == 6) fallback else -1
            if (next < 0) break
            used = next
            hours = List(24) { collect(data, used, d, it) }
            samples = collect(data, used, d, 12).n
            guard++
        }
        return WgDay(d, t, used, hours, samples)
    }

    fun levelName(l: Int): String = when (l) { 0 -> "entlastet"; 2 -> "angespannt"; else -> "normal" }

    /** Zusammenhängende Zeiten mit gleicher Stufe (mindestens 2 Stunden), als Text wie "6–9 Uhr, 17–21 Uhr". */
    fun windows(day: WgDay, level: Int): String {
        val lv = IntArray(24) { if (day.hours[it].n == 0) -1 else day.hours[it].level }
        val runs = ArrayList<IntArray>() // [start, endExklusiv]
        var i = 0
        while (i < 24) {
            if (lv[i] == level) {
                var j = i
                while (j + 1 < 24 && lv[j + 1] == level) j++
                runs.add(intArrayOf(i, j + 1))
                i = j + 1
            } else i++
        }
        if (runs.size >= 2 && runs.first()[0] == 0 && runs.last()[1] == 24) {
            val a = runs.removeAt(runs.size - 1)
            val b = runs.removeAt(0)
            runs.add(intArrayOf(a[0], b[1] + 24))
        }
        val parts = runs.filter { it[1] - it[0] >= 2 }.map { "${it[0]}–${it[1] % 24}" }
        return if (parts.isEmpty()) "" else parts.joinToString(", ") + " Uhr"
    }

    // ---------- Laden ----------

    fun parse(json: String): WgData {
        val o = JSONObject(json)
        val r = o.getJSONArray("r")
        val rec = HashMap<LocalDate, IntArray>()
        for (i in 0 until r.length()) {
            val e = r.getJSONObject(i)
            val v = e.getString("v")
            rec[LocalDate.parse(e.getString("d"))] = IntArray(24) { h ->
                val s = v.substring(h * 2, h * 2 + 2)
                if (s == "--") -1 else s.toInt(36)
            }
        }
        return WgData(o.getString("d"), o.optDouble("lo", 0.75), o.optDouble("hi", 1.25), o.optDouble("m", 80.0), rec, o.optInt("c", 1), o.optInt("n", 1))
    }

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences("wegweiser", Context.MODE_PRIVATE)

    fun cached(ctx: Context): WgData? {
        val j = sp(ctx).getString("json", null) ?: return null
        return try { parse(j) } catch (e: Exception) { null }
    }

    /** Lädt die Statistik vom Server (nur mit Worker). Zwischengespeichert für 6 Stunden. */
    suspend fun load(ctx: Context, force: Boolean): WgData? = withContext(Dispatchers.IO) {
        val p = sp(ctx)
        val age = System.currentTimeMillis() - p.getLong("ts", 0L)
        if (!force && age < 6L * 3600 * 1000) cached(ctx)?.let { return@withContext it }
        if (!Api.hasProxy) return@withContext cached(ctx)
        try {
            val j = Api.get("${Api.proxy}/wegweiser", true)
            val d = parse(j)
            p.edit().putString("json", j).putLong("ts", System.currentTimeMillis()).apply()
            d
        } catch (e: Exception) {
            cached(ctx)
        }
    }
}
