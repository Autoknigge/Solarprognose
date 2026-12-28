package de.autoknigge.solarprognose

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** Börsenpreis einer Stunde in ct/kWh netto. [start] ist der Stundenanfang in Sekunden seit 1970. */
data class PriceHour(val start: Long, val ct: Double)

/** Durchschnittliche Aufschläge auf den Börsenpreis (ct/kWh netto) und Mehrwertsteuer in Prozent, vom Server. */
data class Surcharge(
    val year: Int, val netCt: Double, val vat: Double, val source: String,
    val netz: Double = 0.0, val konz: Double = 0.0, val umlagen: Double = 0.0, val steuer: Double = 0.0
)

/** Monatswerte je kWp und Beschriftung der Datenbasis. */
data class YearData(val perKwp: List<Double>, val label: String)

/** Dieses Jahr bisher je Monat (kWh je kWp), aus dem Wetter berechnet. */
data class YtdData(val perKwp: List<Double>)

/** Strommix-Zeitreihe: [t] Sekunden, [v] je Gruppe MW (Gruppen plus "Import" und "Export"). */
class MixSeries(
    val t: LongArray, val v: Map<String, DoubleArray>, val hasTrade: Boolean,
    /** Anteil von Solar und von allen Erneuerbaren am aktuellen Strombedarf (%), mit Zeitpunkt in Sekunden. */
    val solarShare: Double? = null, val renShare: Double? = null, val shareT: Long = 0L,
    /** Ab diesem Index sind die Werte vorläufig (Solar/Wind aus Prognose, Rest fortgeschrieben); -1 = alles gemessen. */
    val estFrom: Int = -1,
    /** Quelle von Import/Export: "physikalisch" (cbpf), "Handel" (cbet, Rückfall) oder "" (nur Gesamtzeile aus public_power). */
    val tradeSrc: String = "",
    /** Anteil von Windstrom am aktuellen Strombedarf (%). */
    val windShare: Double? = null,
    // eigener Stand je Anteil, falls Solar oder Wind später gemeldet wird
    val solarT: Long = shareT, val windT: Long = shareT
)

enum class WeatherKind { Sun, SunCloud, Cloud, Rain, Snow, Hail, Thunder, Storm }

/**
 * Zugaben zur Prognose:
 * - Jahreswerte je Monat aus PVGIS (Europäische Kommission, JRC), Langzeitmittel
 * - Börsenstrompreise (Day-Ahead) aus Energy-Charts (Fraunhofer ISE)
 * - Wettersymbol für einen Tag
 */
object Extras {
    private const val PVGIS = "https://re.jrc.ec.europa.eu/api/v5_3/PVcalc"
    private const val YEAR_TTL_MS = 30L * 24 * 3600 * 1000
    private const val PRICE_TTL_MS = 20L * 60 * 1000
    private val berlin: ZoneId = ZoneId.of("Europe/Berlin")

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("extras", Context.MODE_PRIVATE)

    private fun yearSig(p: Plant) = "${p.lat},${p.lon},${p.tilt},${p.az},${p.eff},${p.kwp},${p.limitW},${p.shades}"

    /** Wh je kWp und Stunde, gleiches Modell wie die Prognose: Verschattung, Temperatur, Wirkungsgrad, Wechselrichter-Grenze. */
    private fun whPerKwp(p: Plant, g: Double, t: Double, date: String, hour: Int): Double {
        val gs = g * Calc.shadeFactor(p.shades, date, hour)
        var w = gs * (1.0 - 0.004 * (t + gs * 0.031 - 25.0)) * (p.eff / 100.0)
        if (p.limitW > 0 && p.kwp > 0.0) w = minOf(w, p.limitW / p.kwp)
        return maxOf(0.0, w)
    }

    // ---------- Wettersymbol ----------

    /** Tagessymbol. Reihenfolge: Hagel, Gewitter, Sturm (Böen ab 75 km/h), Schnee, Regen, sonst nach Bewölkung. */
    fun kindOf(d: Day): WeatherKind {
        val c = d.cloudAvg ?: 100.0
        return when {
            d.hail -> WeatherKind.Hail
            d.thunder -> WeatherKind.Thunder
            d.gustMax >= 75.0 -> WeatherKind.Storm
            d.snowCm >= 0.3 -> WeatherKind.Snow
            d.rainMm >= 1.0 -> WeatherKind.Rain
            c < 25.0 -> WeatherKind.Sun
            c < 60.0 -> WeatherKind.SunCloud
            else -> WeatherKind.Cloud
        }
    }

    fun kindOfHour(h: Hour): WeatherKind = when {
        h.code in 96..99 -> WeatherKind.Hail
        h.code in 95..99 -> WeatherKind.Thunder
        h.gust >= 75.0 -> WeatherKind.Storm
        h.code in 71..77 || h.code in 85..86 || h.snowCm >= 0.3 -> WeatherKind.Snow
        h.code in 51..67 || h.code in 80..82 || h.precip >= 0.3 -> WeatherKind.Rain
        h.cloud < 25.0 -> WeatherKind.Sun
        h.cloud < 60.0 -> WeatherKind.SunCloud
        else -> WeatherKind.Cloud
    }

    /** Ein Prognosetag für die Ladeempfehlung: Datum, PV-Ertrag in kWh, stündliche Werte. */
    class ChargeDay(val date: LocalDate, val kwh: Double, val hours: List<Hour>)

    /**
     * Empfehlung zum E-Auto-Laden für die Zeit von jetzt bis zu drei Tage voraus: (Zeitraum, Einheit, Begründung).
     * 1. Erster Tag, an dem die eigene Anlage mindestens 3 Stunden am Stück über 3 kW und dabei insgesamt mindestens 12 kWh liefert: dieser Zeitraum.
     * 2. Sonst der Zeitraum mit dem größten Anteil an Wind- und Solarstrom im Netz (Anteilsprognose, intern gestützt durch Börsenpreise,
     *    die nie angezeigt werden). Samstag und Sonntag werden bevorzugt, weil die Industrie dann viel weniger Strom braucht.
     * 3. Gibt es nirgends ein ordentliches Angebot (Dunkelflaute): Hinweis, nur so viel wie nötig zu laden.
     */
    /** Ergebnis: Wallbox mit eigener Anlage (Zeit, Begründung), Netzstrom (Zeit, Begründung) und ggf. Hinweis bei Dunkelflaute. */
    class ChargePlan(val solar: Pair<String, String>?, val grid: Pair<String, String>?, val tip: String?, val gridGood: Boolean = false, val night: Boolean = false, val freeDay: String = "Wochenende", val evening: Boolean = false, val alt: Pair<String, String>? = null, val ren: Double? = null, val altRen: Double? = null, val windGw: Double? = null)

    /** Bundesweite gesetzliche Feiertage (Neujahr, Karfreitag, Ostermontag, 1. Mai, Himmelfahrt, Pfingstmontag, 3. Oktober, 25./26. Dezember). */
    fun isHoliday(d: LocalDate): Boolean {
        val y = d.year
        val a = y % 19; val b = y / 100; val c = y % 100
        val dd = b / 4; val e = b % 4; val f = (b + 8) / 25; val g = (b - f + 1) / 3
        val h = (19 * a + b - dd - g + 15) % 30
        val i = c / 4; val k = c % 4; val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val easter = LocalDate.of(y, (h + l - 7 * m + 114) / 31, (h + l - 7 * m + 114) % 31 + 1)
        if (d == easter.minusDays(2) || d == easter.plusDays(1) || d == easter.plusDays(39) || d == easter.plusDays(50)) return true
        return (d.monthValue == 1 && d.dayOfMonth == 1) || (d.monthValue == 5 && d.dayOfMonth == 1) || (d.monthValue == 10 && d.dayOfMonth == 3) ||
            (d.monthValue == 12 && (d.dayOfMonth == 25 || d.dayOfMonth == 26))
    }

    fun chargePlan(days: List<ChargeDay>, prices: List<PriceHour>?, ren: List<Pair<Long, Double>>?, nowSec: Long, sw: Pair<Map<Long, Double>, Map<Long, Double>>? = null, cap: Capacity? = null, exportGw: Double? = null, windNowGw: Double? = null, lastNowGw: Double? = null, nightLastGw: Double? = null, renNowPct: Double? = null): ChargePlan? {
        // Hauptempfehlung: bestes Fenster der nächsten 24 Stunden. Nebenempfehlung: nur bei echtem Überangebot (viel Wind oder Sonne) bis 72 Stunden voraus.
        val r0 = chargePlanCore(days, prices, ren, nowSec, sw, 24, cap, windNowGw) ?: return null
        val far = chargePlanCore(days, prices, ren, nowSec, sw, 72, cap, windNowGw)
        val altGrid = far?.takeIf { it.gridGood && it.grid != null && it.grid.first != r0.grid?.first && (r0.ren == null || it.ren == null || it.ren >= r0.ren + 10.0) }?.grid
        // Vor 13 Uhr stehen die Preise für morgen noch nicht fest: dann gilt immer die Nacht (ab 23 Uhr ist die Netzlast am geringsten)
        val z = java.time.Instant.ofEpochSecond(nowSec).atZone(berlin)
        // Starker Stromüberschuss jetzt: Deutschland exportiert mindestens 5 GW (netto). Dann gilt "jetzt", egal ob Tag oder Nacht
        // "Stromüberschuss" nur, wenn er wirklich aus Ökostrom kommt: Exportiert Deutschland bei laufenden Gas-/Kohlekraftwerken, ist das Marktexport und kein Überangebot
        if (exportGw != null && exportGw >= 5.0 && renNowPct != null && renNowPct >= 50.0) {
            // Abend/Nacht senkt die Last zusätzlich: Industrie und Haushalte fahren herunter
            val nachtZusatz = if (z.hour in 19..23) " und die hereinbrechende Nacht senkt die Last zusätzlich" else if (z.hour < 6) " und die nächtliche Last ist gering" else ""
            val endTxt = r0.grid?.first?.takeIf { r0.gridGood && it.startsWith("jetzt") && it.contains("–") }?.substringAfterLast("–")?.take(2)
            val kopf = if (exportGw >= 10.0) "Starker Stromüberschuss" else "Stromüberschuss"
            // Wind zählt, wenn er mindestens die halbe Netzlast deckt (ohne bekannte Last: ab 20 GW)
            val windAnteil = if (windNowGw != null && lastNowGw != null && lastNowGw > 1.0) windNowGw / lastNowGw else null
            val windStark = windNowGw != null && (if (windAnteil != null) windAnteil >= 0.5 else windNowGw >= 20.0)
            val nowGrid = (if (endTxt != null) "jetzt bis $endTxt Uhr" else "jetzt") to (
                if (windStark) kopf + " durch Wind: Er liefert aktuell ca. " + Calc.fmt0(windNowGw!!) + " GW" + (windAnteil?.let { " (" + Calc.fmt0(it * 100) + " % der Netzlast)" } ?: "") + ", Deutschland exportiert ca. " + Calc.fmt0(exportGw) + " GW Strom" + nachtZusatz + ", das Netz wird durch deinen Ladevorgang entlastet"
                else kopf + ": Deutschland exportiert aktuell ca. " + Calc.fmt0(exportGw) + " GW Strom" + nachtZusatz + ", das Netz wird durch deinen Ladevorgang entlastet"
                )
            return ChargePlan(r0.solar, nowGrid, null, true, false, r0.freeDay, false, r0.grid?.takeIf { r0.gridGood && !it.first.startsWith("jetzt") }, null, r0.ren, if (windStark) windNowGw else null)
        }
        if (z.hour >= 13) {
            // Es gibt immer eine Empfehlung: fehlt jede Prognose (oder gibt es kein brauchbares Fenster), gilt die Nacht mit der geringsten Last
            val g = r0.grid ?: ((if (z.hour >= 23) "jetzt–06 Uhr" else "heute 23–06 Uhr") to "Keine brauchbare Prognose zu Wind und Sonne: nachts ist die Netzlast am geringsten, lade nur so viel wie nötig")
            return ChargePlan(r0.solar, g, r0.tip, r0.gridGood, r0.night || r0.grid == null, r0.freeDay, r0.evening, altGrid, null, far?.ren)
        }
        // Nachtfenster: Wind laut Prognose im Mittel (nach Mitternacht läuft das Fenster schon)
        val nightStart = if (z.hour < 6) z.truncatedTo(java.time.temporal.ChronoUnit.HOURS) else z.toLocalDate().atTime(23, 0).atZone(berlin)
        val nightHours = (0 until 7).map { nightStart.plusHours(it.toLong()) }.filter { it.hour >= 23 || it.hour < 6 }
        val windNight = sw?.second?.let { m -> nightHours.mapNotNull { m[it.toEpochSecond()] }.takeIf { it.size >= 3 }?.average()?.div(1000.0) }
        val nachtAnteil = if (windNight != null && nightLastGw != null && nightLastGw > 1.0) windNight / nightLastGw else null
        val windNachts = windNight != null && (if (nachtAnteil != null) nachtAnteil >= 0.5 else windNight >= 20.0)
        val fenster = if (z.hour < 6) "jetzt–06 Uhr" else "heute 23–06 Uhr"
        val text = if (windNachts) "Ab 23 Uhr ist die Netzlast am geringsten und der Wind liefert laut Prognose im Mittel " + Calc.fmt0(windNight!!) + " GW" + (nachtAnteil?.let { " (" + Calc.fmt0(it * 100) + " % der typischen Nachtlast)" } ?: "") + ", das Netz wird durch deinen Ladevorgang entlastet"
            else "Ab 23 Uhr ist die Netzlast am geringsten, das Netz wird durch deinen Ladevorgang kaum belastet"
        return ChargePlan(r0.solar, fenster to text, r0.tip, false, true, r0.freeDay, false, altGrid, null, far?.ren, if (windNachts) windNight else null)
    }

    private fun chargePlanCore(days: List<ChargeDay>, prices: List<PriceHour>?, ren: List<Pair<Long, Double>>?, nowSec: Long, sw: Pair<Map<Long, Double>, Map<Long, Double>>? = null, horizonH: Int = 72, cap: Capacity? = null, windNow: Double? = null): ChargePlan? {
        fun fmt(a: Int, b: Int) = String.format(java.util.Locale.GERMANY, "%02d–%02d", a, b)
        val today = java.time.Instant.ofEpochSecond(nowSec).atZone(berlin).toLocalDate()
        val nowHour = java.time.Instant.ofEpochSecond(nowSec).atZone(berlin).hour
        val horizonEnd = nowSec + horizonH * 3600L
        val solarEnd = nowSec + 72 * 3600L
        fun label(d: LocalDate): String = when (java.time.temporal.ChronoUnit.DAYS.between(today, d)) {
            0L -> "heute"; 1L -> "morgen"; 2L -> "übermorgen"
            else -> listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")[d.dayOfWeek.value - 1]
        }
        fun isWeekend(d: LocalDate) = d.dayOfWeek.value >= 6 || isHoliday(d)
        fun freeWord(d: LocalDate) = if (d.dayOfWeek.value >= 6) "Wochenende" else "Feiertag"
        // Für heute je nach Abstand des Beginns: jetzt / gleich / nachher / in Kürze, sonst Tag
        fun startLabel(d: LocalDate, startEpoch: Long): String {
            // Nach Mitternacht (vor 6 Uhr) gehört die Stunde zur kommenden Nacht: "heute Nacht", nicht "morgen"
            if (d == today.plusDays(1) && nowHour >= 6 && java.time.Instant.ofEpochSecond(startEpoch).atZone(berlin).hour < 6) return "heute Nacht"
            if (d != today) return label(d)
            val dh = (startEpoch - nowSec) / 3600.0
            return when { dh <= 0.0 -> "jetzt"; dh <= 2.0 -> "gleich"; dh <= 4.0 -> "nachher"; dh <= 7.0 -> "in Kürze"; else -> "heute" }
        }
        fun epochAt(d: LocalDate, hour: Int): Long = d.atStartOfDay(berlin).plusHours(hour.toLong()).toEpochSecond()

        // Zeitangabe für den Hinweistext passend zum Fensterbeginn: "heute Abend und in der Nacht", "heute Nacht", "morgen Abend und in der Nacht", "am Montag" ...
        fun whenWord(startEpoch: Long, nightWin: Boolean): String {
            val z = java.time.Instant.ofEpochSecond(startEpoch).atZone(berlin)
            val d = z.toLocalDate()
            val diff = java.time.temporal.ChronoUnit.DAYS.between(today, d)
            val wd = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")[d.dayOfWeek.value - 1]
            if (z.hour < 6) return if (diff == 0L || (diff == 1L && nowHour >= 6)) "heute Nacht" else "in der Nacht zu $wd"
            val day = when (diff) { 0L -> "heute"; 1L -> "morgen"; 2L -> "übermorgen"; else -> "am $wd" }
            return if (z.hour >= 18 || nightWin) "$day Abend und in der Nacht" else day
        }

        // 1) eigene Anlage
        var solarRes: Pair<String, String>? = null
        for (d in days.filter { !it.date.isBefore(today) && epochAt(it.date, 0) < solarEnd }.sortedBy { it.date }) {
            if (d.hours.isEmpty()) continue
            // Längste zusammenhängende Phase mit mindestens 3 kW (Power in W): sie muss mindestens 3 Stunden dauern, sonst lohnt das Laden kaum
            var a = -1; var b = -1; var run0 = -1
            for (k in 0..d.hours.size) {
                val ok = k < d.hours.size && d.hours[k].power >= 3000.0 && (run0 < 0 || d.hours[k].hour == d.hours[k - 1].hour + 1)
                if (ok) { if (run0 < 0) run0 = k }
                else {
                    if (run0 >= 0 && k - run0 >= 3 && (a < 0 || k - run0 > b - a + 1)) { a = run0; b = k - 1 }
                    run0 = if (k < d.hours.size && d.hours[k].power >= 3000.0) k else -1
                }
            }
            if (a < 0) continue
            // Menge in der Phase (kWh): unter 12 kWh bringt das Laden kaum etwas (nach rund 20 % Ladeverlust unter 10 kWh im Akku)
            val phaseKwh = (a..b).sumOf { d.hours[it].power } / 1000.0
            if (phaseKwh < 12.0) continue
            val h0 = d.hours[a].hour - 1
            val h1 = d.hours[b].hour
            if (epochAt(d.date, h1) <= nowSec) continue
            val from = if (d.date == today) maxOf(h0, nowHour) else h0
            val avgKw = (a..b).map { d.hours[it].power }.average() / 1000.0
            solarRes = (startLabel(d.date, if (d.date == today && h0 <= nowHour) nowSec else epochAt(d.date, from)) + " " + fmt(from, h1) + " Uhr") to ((if (phaseKwh >= 25.0) "Gute Ausbeute: " else "Überschussladen möglich: ") + "Deine Anlage liefert " + label(d.date) + " in diesem Zeitraum ca. " + Calc.fmt0(phaseKwh) + " kWh (im Mittel ca. " + Calc.fmt1(avgKw) + " kW pro Stunde).")
            break
        }

        // 2) Angebot im Netz: Anteil von Wind und Sonne (Wind allein kann schon ein großes Überangebot erzeugen)
        val renMap = HashMap<Long, Double>()
        ren?.forEach { renMap[it.first] = it.second }
        // Wind am Standort je Stunde (km/h, 100 m) aus der Prognose der Anlage
        val localWind = HashMap<Long, Double>()
        for (dd in days) for (h in dd.hours) if (h.wind >= 0.0) localWind[epochAt(dd.date, h.hour - 1)] = h.wind
        // Sonne am Standort je Stunde (W, Anlage): zeigt, ob im Fenster überhaupt Tageslicht ist
        val localSun = HashMap<Long, Double>()
        // Nur Stunden mit nennenswertem Ertrag zählen: mindestens 30 % der stärksten Stunde des Tages (Restlicht am späten Nachmittag zählt nicht)
        for (dd in days) { val mx = dd.hours.maxOfOrNull { it.power } ?: 0.0; for (h in dd.hours) if (mx > 0.0 && h.power >= 0.3 * mx) localSun[epochAt(dd.date, h.hour - 1)] = h.power }
        val priceMap = HashMap<Long, Double>()
        prices?.forEach { priceMap[it.start / 3600L * 3600L] = it.ct }
        val hrs = (renMap.keys + priceMap.keys).filter { it + 3600 > nowSec && it < horizonEnd }.sorted()
        // Preise liegen nur bis morgen vor (Börse legt sie gegen 13 Uhr fest): Mittel und Spanne dieser Stunden als Maßstab, ein deutlicher Einbruch deutet auf Überangebot
        val pKnown = hrs.mapNotNull { priceMap[it] }
        val pMean = if (pKnown.size >= 12) pKnown.average() else null
        val pRange = if (pKnown.size >= 12) (pKnown.max() - pKnown.min()) else 0.0
        var bestBlockPrice: Double? = null
        var best: String? = null
        var bestRen: Double? = null
        var bestSrc = "Wind- und Solarstrom"
        var bestNight = false
        var bestEve = false
        var bestStart: Long? = null
        var bestSwGw: Double? = null
        var bestNurWind = false
        if (hrs.size >= 6) {
            fun contiguous(i: Int) = hrs[i + 1] - hrs[i] == 3600L
            val useRen = hrs.count { renMap.containsKey(it) } >= hrs.size * 0.6
            // Fehlt die Anteilsprognose, aber die Wind-/Sonnenprognose liegt vor: danach auswählen (viel Leistung = gut)
            fun swAt(h: Long): Double? = if (sw == null) null else ((sw.first[h] ?: 0.0) + (sw.second[h] ?: 0.0)).takeIf { sw.first.containsKey(h) || sw.second.containsKey(h) }
            val swMax = hrs.mapNotNull { swAt(it) }.maxOrNull() ?: 0.0
            val useSw = !useRen && swMax > 0.0 && hrs.count { swAt(it) != null } >= hrs.size * 0.6
            fun value(i: Int): Double? {
                val p = priceMap[hrs[i]]
                val bonus = if (p != null && pMean != null && pRange > 0.0) 40.0 * (pMean - p) / pRange else 0.0
                return if (useRen) renMap[hrs[i]]?.plus(bonus) else if (useSw) swAt(hrs[i])?.let { it / swMax * 100.0 + bonus } else p?.let { -it }
            }
            fun dayOf(i: Int) = java.time.Instant.ofEpochSecond(hrs[i]).atZone(berlin).toLocalDate()
            val n = 4
            var bi = -1; var bs = -Double.MAX_VALUE
            for (i in 0..hrs.size - n) {
                var ok = true
                for (k in 0 until n - 1) if (!contiguous(i + k)) ok = false
                if (!ok) continue
                val vs = (0 until n).map { value(i + it) }
                if (vs.any { it == null }) continue
                var v = vs.sumOf { it!! } / n
                if (isWeekend(dayOf(i))) v += if (useRen) 8.0 else 1.5   // Wochenende bevorzugen
                if (v > bs) { bs = v; bi = i }
            }
            if (bi >= 0) {
                val pAll = hrs.mapNotNull { priceMap[it] }
                val pMin = pAll.minOrNull(); val pMax = pAll.maxOrNull()
                val rMax = hrs.mapNotNull { renMap[it] }.maxOrNull()
                fun good(i: Int): Boolean {
                    val r = renMap[hrs[i]]; val p = priceMap[hrs[i]]
                    val byRen = r != null && rMax != null && r >= 0.9 * rMax
                    val byPrice = p != null && pMin != null && pMax != null && p <= pMin + 0.25 * (pMax - pMin)
                    // Ist der Anteil für die Stunde bekannt, entscheidet nur er: ein niedriger Preis allein darf das Fenster nicht verlängern
                    return if (r != null && rMax != null) byRen else byPrice
                }
                var lo = bi; var hi = bi + n - 1
                while (lo > 0 && contiguous(lo - 1) && good(lo - 1) && hi - lo + 1 < 9) lo--
                while (hi < hrs.size - 1 && contiguous(hi) && good(hi + 1) && hi - lo + 1 < 9) hi++
                val z0 = java.time.Instant.ofEpochSecond(hrs[lo]).atZone(berlin)
                val h1 = (java.time.Instant.ofEpochSecond(hrs[hi]).atZone(berlin).hour + 1) % 24
                val win = startLabel(z0.toLocalDate(), hrs[lo]) + " " + fmt(z0.hour, h1)
                val blockRen = (0 until n).mapNotNull { renMap[hrs[bi + it]] }.let { if (it.isEmpty()) null else it.average() }
                val blockPrice = (0 until n).mapNotNull { priceMap[hrs[bi + it]] }.let { if (it.isEmpty()) null else it.average() }
                val wk = isWeekend(z0.toLocalDate())
                val fw = freeWord(z0.toLocalDate())
                val evening = (lo..hi).count { val hh = java.time.Instant.ofEpochSecond(hrs[it]).atZone(berlin).hour; hh in 17..19 } >= 2
                // Preiseinbruch zählt nur dann als Überangebot, wenn Wind und Sonne es bestätigen: in einer Dunkelflaute fällt der Preis nachts durch sinkende Last, nicht durch Überangebot
                val dip = blockPrice != null && pMean != null && blockRen != null && blockRen >= 55.0 && (pMean - blockPrice) >= 0.2 * Math.abs(pMean) && (pMean - blockPrice) >= 1.0
                val surplus = (blockRen != null && blockRen >= 60.0) || (blockPrice != null && blockPrice < 10.0) || dip
                val superSurplus = (blockRen != null && blockRen >= 80.0) || (blockRen == null && blockPrice != null && blockPrice <= 0.5)
                val windOnly = (lo..hi).count { val hh = java.time.Instant.ofEpochSecond(hrs[it]).atZone(berlin).hour; hh >= 19 || hh < 7 } >= (hi - lo + 1) * 0.7
                val night = (lo..hi).count { val hh = java.time.Instant.ofEpochSecond(hrs[it]).atZone(berlin).hour; hh >= 23 || hh < 6 } == (hi - lo + 1)
                // Quelle nach Leistung im Fenster: Anteil Solar an Solar + Wind (Prognose); ohne Prognose nach Uhrzeit
                val solSum = if (sw == null) 0.0 else (lo..hi).sumOf { sw.first[hrs[it]] ?: 0.0 }
                val wndSum = if (sw == null) 0.0 else (lo..hi).sumOf { sw.second[hrs[it]] ?: 0.0 }
                val srcRaw = if (sw != null && solSum + wndSum > 0.0) {
                    val sf = solSum / (solSum + wndSum)
                    if (sf < 0.15) "Windstrom" else if (sf > 0.85) "Solarstrom" else "Wind- und Solarstrom"
                } else if (windOnly) "Windstrom" else "Wind- und Solarstrom"
                // Solarstrom nur nennen, wenn im Fenster mindestens 3 Stunden Tageslicht sind (Anlage vor Ort liefert), sonst ist es im Winter am späten Nachmittag kein Thema
                val sunHours = (lo..hi).count { (localSun[hrs[it]] ?: 0.0) > 0.0 }
                val src = if (srcRaw == "Wind- und Solarstrom" && sunHours < 3) "Windstrom" else srcRaw
                // Auslastung der Windräder (% der Nennleistung, Deutschland) nennen, wenn Wind im Spiel ist; ohne Angabe ersatzweise Bft
                val windInfo = run {
                    if (!src.contains("Wind")) return@run ""
                    val parts = ArrayList<String>()
                    val cw = cap?.windGw
                    if (windNow != null && cw != null && cw > 0.0 && hrs[lo] - nowSec < 3 * 3600) {
                        // Fenster beginnt jetzt: gemessene Windleistung statt einer (womöglich veralteten) Prognose
                        parts.add(Calc.fmt0(Math.min(100.0, windNow / cw * 100.0)) + " % der Nennleistung")
                    } else if (sw != null && cw != null && cw > 0.0) {
                        val ws = (lo..hi).mapNotNull { sw.second[hrs[it]] }
                        if (ws.isNotEmpty()) parts.add(Calc.fmt0(Math.min(100.0, ws.average() / (cw * 1000.0) * 100.0)) + " % der Nennleistung")
                    }
                    if (parts.isEmpty()) {
                        // ohne Leistungsangaben ersatzweise die Windstärke am Standort
                        val bfts = (lo..hi).mapNotNull { localWind[hrs[it]]?.let { w -> bft(w) } }
                        if (bfts.isNotEmpty()) {
                            val a = bfts.min(); val b = bfts.max()
                            parts.add("ca. " + (if (a == b) "$a" else "$a–$b") + " Bft")
                        }
                    }
                    parts.joinToString(", ")
                }
                val midday = src == "Solarstrom" && (lo..hi).count { val hh = java.time.Instant.ofEpochSecond(hrs[it]).atZone(berlin).hour; hh in 10..16 } >= (hi - lo + 1) * 0.7
                val srcFull = (if (midday) "Solarstrom zur Mittagsspitze" else src) + (if (windInfo.isNotEmpty()) " ($windInfo)" else "")
                if (surplus && !(blockRen != null && blockRen >= 60.0)) {
                    // Nur der Börsenpreis ist niedrig, Wind und Sonne bestätigen es nicht: neutral formulieren, kein "Überangebot" behaupten
                    val why = if (wk) "Günstiger Börsenpreis und $fw (Industrie braucht weniger Strom), geringe Netzauslastung" else "Günstiger Börsenpreis, geringe Netzauslastung"
                    return ChargePlan(solarRes, (win + " Uhr") to why, null, false, night, fw, evening)
                }
                if (surplus) {
                    // Nur bei echtem Überangebot: das Netz wird durch das Laden entlastet
                    val pct = blockRen?.let { " (ca. " + Calc.fmt0(it) + " %)" } ?: ""
                    val grid = if (superSurplus) "Starkes Überangebot an Ökostrom$pct, vor allem $srcFull" else "Hoher Ökostrom-Anteil$pct, vor allem $srcFull"
                    val why = if (wk && night) "$grid in der ${if (fw == "Feiertag") "Feiertagsnacht" else "Wochenendnacht"} (Industrie steht, geringe Last), das Netz wird durch deinen Ladevorgang stark entlastet"
                        else if (wk) "$grid und $fw (Industrie braucht weniger Strom), das Netz wird durch deinen Ladevorgang stark entlastet"
                        else if (night && superSurplus) "$grid bei geringer nächtlicher Last, das Netz wird durch deinen Ladevorgang entlastet"
                        else if (night) "$grid bei geringer nächtlicher Last, das Netz wird durch deinen Ladevorgang kaum belastet"
                        else if (superSurplus) "$grid, das Netz wird durch deinen Ladevorgang entlastet"
                        else "$grid, das Netz wird durch deinen Ladevorgang nicht belastet"
                    return ChargePlan(solarRes, (win + " Uhr") to why, null, true, night, fw, evening, null, blockRen)
                }
                if (wk) {
                    val wkTip = if (blockRen != null && blockRen < 25.0) "Wegen der Dunkelflaute (wenig Wind und Sonne) ist Strom zurzeit knapp, du kannst aber den geringeren Strombedarf " + whenWord(hrs[lo], night) + " nutzen: nur so viel laden wie nötig" else null
                    return ChargePlan(solarRes, (win + " Uhr") to (if (night) (if (fw == "Feiertag") "Feiertagsnacht" else "Wochenendnacht") + ": Industrie steht, geringe Last, das Netz wird dabei kaum belastet" else "$fw: Industrie braucht weniger Strom, das Netz wird dabei nur moderat belastet"), wkTip, false, night, fw, evening)
                }
                bestRen = blockRen
                bestBlockPrice = blockPrice
                bestSrc = srcFull
                bestNight = night
                bestEve = evening
                bestStart = hrs[lo]
                bestSwGw = (lo..hi).mapNotNull { swAt(hrs[it]) }.let { if (it.isEmpty()) null else it.average() / 1000.0 }
                // Nachts (Sonnenuntergang bis -aufgang) kein Solarertrag, oder Sonne unter 5 % der Leistung: dann nur "Wind" nennen
                val kaumSonne = sw != null && (lo..hi).sumOf { sw.second[hrs[it]] ?: 0.0 } < 0.05 * (lo..hi).sumOf { (sw.first[hrs[it]] ?: 0.0) + (sw.second[hrs[it]] ?: 0.0) }
                bestNurWind = kaumSonne || (lo..hi).none { i ->
                    val z = java.time.ZoneId.of("Europe/Berlin")
                    val t = java.time.Instant.ofEpochSecond(hrs[i]).atZone(z)
                    Calc.sunTimes(51.0, 10.0, "Europe/Berlin", t.toLocalDate())?.let { (up, down) ->
                        fun m(x: String) = x.substringBefore(':').toInt() * 60 + x.substringAfter(':').toInt()
                        val von = t.hour * 60; val bis = von + 60
                        bis > m(up) && von < m(down)
                    } ?: true
                }
                best = win
            }
        }
        // 3) kein ordentliches Angebot (Dunkelflaute)
        val tip = "In den nächsten Tagen wenig Wind und Sonne (Dunkelflaute, Vorhersage): nur so viel laden wie nötig, in Kürze dann voll laden"
        // Auch ohne Überangebot gibt es eine Empfehlung: das beste Fenster der nächsten Tage, damit der Nutzer planen kann
        // Fehlt die Anteilsprognose (Abruf gescheitert), darf nichts über Wind und Sonne behauptet werden: kein "Dunkelflaute"
        val unknown = bestRen == null
        // "wenig": bestes Fenster der nächsten Tage unter 40 % Erneuerbare an der Last; "Dunkelflaute": selbst das beste Fenster unter 25 %
        // (Wind und Solar unter etwa 15 % der Erzeugung, dazu Biomasse und Wasserkraft). Preise zählen hier bewusst nicht: auch in der Dunkelflaute fallen sie nachts durch sinkende Last.
        val low = bestRen != null && bestRen < 40.0
        val dark = bestRen != null && bestRen < 25.0
        // Kein echtes Überangebot und das beste Fenster liegt mehr als 12 Stunden entfernt: dem Nutzer ist nicht zuzumuten, einen Tag zu warten.
        // Dann gilt die kommende Nacht (ab 23 Uhr geringste Netzlast, Industrie steht).
        val bs0 = bestStart
        if (!unknown && best != null && bs0 != null && bs0 - nowSec > 12 * 3600L && !bestNight) {
            val nightWin = if (nowHour >= 23 || nowHour < 6) "jetzt bis 06 Uhr" else "heute 23–06 Uhr"
            // Nacht ohne Industrie: Beginn Freitag, Samstag oder Sonntag um 23 Uhr (drei Nächte pro Woche), ebenso Feiertag und der Abend davor
            val nd = if (nowHour < 6) today.minusDays(1) else today
            val freeNight = nd.dayOfWeek.value >= 5 || isHoliday(nd) || isHoliday(nd.plusDays(1))
            val fwT = if (nd.dayOfWeek.value >= 5) "Wochenende" else "Feiertag"
            val why = if (freeNight) (if (fwT == "Feiertag") "Feiertagsnacht" else "Wochenendnacht") + ": Industrie steht, geringe Last, das Netz wird dabei kaum belastet"
                else if (low) "Wenig Wind und Sonne, aber geringe nächtliche Last (Industrie steht): das Netz wird durch deinen Ladevorgang etwas stärker belastet"
                else "Mäßiger Ökostrom-Anteil, vor allem " + bestSrc + ", aber geringe nächtliche Last (Industrie steht): das Netz wird dabei nur überschaubar belastet"
            return ChargePlan(solarRes, nightWin to why, if (dark) tip else null, false, true, fwT, false)
        }
        return ChargePlan(solarRes, best?.let { (it + " Uhr") to (if (unknown) (if (bestNight) (bestSwGw?.let { "Geringe nächtliche Last, " + (if (bestNurWind) "der Wind liefert" else "Wind und Sonne liefern") + " laut Prognose im Mittel " + Calc.fmt1(it) + " GW: das Netz wird durch deinen Ladevorgang kaum belastet" } ?: "Geringe nächtliche Last: das Netz wird durch deinen Ladevorgang kaum belastet") else (bestSwGw?.let { "Zeitraum mit geringer Netzbelastung nach Marktlage, " + (if (bestNurWind) "der Wind liefert" else "Wind und Sonne liefern") + " laut Prognose im Mittel " + Calc.fmt1(it) + " GW" } ?: "Zeitraum mit geringer Netzbelastung nach Marktlage")) else if (low) (if (bestNight) "Wenig Wind und Sonne, aber geringe nächtliche Last: das Netz wird durch deinen Ladevorgang etwas stärker belastet" else "Wenig Wind und Sonne: das Netz wird durch deinen Ladevorgang stärker belastet") else (if (bestNight) "Mäßiger Ökostrom-Anteil, vor allem " + bestSrc + ", aber geringe nächtliche Last: das Netz wird dabei nur überschaubar belastet" else "Mäßiger Ökostrom-Anteil, vor allem " + bestSrc + ": das Netz wird dabei überschaubar belastet")) }, if (dark) tip else null, false, bestNight && best != null, "Wochenende", bestEve)
    }

    /** Netto-Export Deutschlands (GW) aus den letzten Punkten der Strommix-Reihe (Mittel der letzten 4 gültigen Werte); null ohne Handelsdaten. */
    /** Aktuelle Netzlast in GW (letzter gültiger Wert der Last-Reihe). */
    fun lastNowGw(s: MixSeries?): Double? = s?.v?.get("Last")?.lastOrNull { !it.isNaN() && it > 1000.0 }?.div(1000.0)

    /** Typische Nachtlast (23 bis 6 Uhr) der letzten Tage der Wochenreihe in GW. */
    fun nightLoadGw(s: MixSeries?): Double? {
        val l = s?.v?.get("Last") ?: return null
        val vals = s.t.indices.filter { i ->
            val h = java.time.Instant.ofEpochSecond(s.t[i]).atZone(berlin).hour
            (h >= 23 || h < 6) && !l[i].isNaN() && l[i] > 1000.0
        }.map { l[it] }
        return if (vals.size < 6) null else vals.average() / 1000.0
    }

    fun netExportGw(s: MixSeries?): Double? {
        if (s == null || !s.hasTrade || s.t.isEmpty() || System.currentTimeMillis() / 1000 - s.t.last() > 12 * 3600L) return null
        val im = s.v["Import"] ?: return null; val ex = s.v["Export"] ?: return null
        val vals = ArrayList<Double>()
        var i = minOf(im.size, ex.size) - 1
        while (i >= 0 && vals.size < 4) { if (!im[i].isNaN() && !ex[i].isNaN()) vals.add(ex[i] - im[i]); i-- }
        return if (vals.isEmpty()) null else vals.average() / 1000.0
    }

    /** Windstärke nach Beaufort aus km/h. */
    fun bft(kmh: Double): Int = when {
        kmh < 1.0 -> 0; kmh < 6.0 -> 1; kmh < 12.0 -> 2; kmh < 20.0 -> 3; kmh < 29.0 -> 4; kmh < 39.0 -> 5
        kmh < 50.0 -> 6; kmh < 62.0 -> 7; kmh < 75.0 -> 8; kmh < 89.0 -> 9; kmh < 103.0 -> 10; kmh < 118.0 -> 11; else -> 12
    }

    /** Windtendenz -2..2 (stark fallend bis stark steigend): Bft jetzt gegen Mittel der Stunden +5 bis +7, nur der Bereich 2 bis 7 Bft zählt (Anlagen laufen ab 2-3 an, ab ca. 7 auf Volllast). */
    fun windTrend(hours: List<Hour>, idx: Int): Int? {
        val cur = hours.getOrNull(idx)?.wind?.takeIf { it >= 0.0 } ?: return null
        val fut = (idx + 5..idx + 7).mapNotNull { hours.getOrNull(it)?.wind?.takeIf { w -> w >= 0.0 }?.let { w -> bft(w).toDouble() } }
        if (fut.isEmpty()) return null
        fun eff(b: Double) = b.coerceIn(2.0, 7.0)
        val d = eff(fut.average()) - eff(bft(cur).toDouble())
        return when { d >= 1.5 -> 2; d >= 0.5 -> 1; d <= -1.5 -> -2; d <= -0.5 -> -1; else -> 0 }
    }

    /** Stützpunkte für den deutschlandweiten Mittelwind (Lage, Gewicht ≈ Anteil an der installierten Windleistung, Onshore nach Bundesländern, dazu Nord- und Ostsee). */
    val DE_WIND_NAMES = listOf("NDS", "Schlesw.-H.", "Brandenburg", "Sachsen-Anh.", "NRW", "Meckl.-Vorp.", "Rheinl.-Pf./Hessen", "Bay./BaWü", "Nordsee (Offshore)", "Ostsee (Offshore)")
    private val DE_WIND = listOf(
        Triple(52.8, 9.0, 0.20), Triple(54.2, 9.4, 0.11), Triple(52.5, 13.3, 0.11), Triple(51.9, 11.8, 0.10),
        Triple(51.6, 7.8, 0.11), Triple(53.7, 12.3, 0.06), Triple(50.2, 8.0, 0.09), Triple(48.9, 10.8, 0.06),
        Triple(54.2, 6.5, 0.12), Triple(54.8, 13.0, 0.04)
    )

    /** Erklärtext zum Windtendenz-Pfeil mit den Gewichten der Stützpunkte. */
    fun windTrendExplain(): String =
        "Tendenzpfeil: Windstärke in 100 m Höhe, gewichtet & gemittelt.\nNur der effiziente Bereich 2 bis 7 Bft zählt. ↑ mind. 1,5 Bft mehr, ↗ 0,5 bis 1,5, → kaum Änderung.\nGewichtung nach grobem Anteil an der installierten Windleistung: " +
            DE_WIND_NAMES.indices.joinToString(", ") { DE_WIND_NAMES[it] + " " + Math.round(DE_WIND[it].third * 100) + " %" } +
            "."

    /** Gewichteter Mittelwind in 100 m (km/h) über typische Windkraft-Standorte Deutschlands, stündlich: Unix-Sekunde -> km/h. */
    suspend fun loadDeWind(): Map<Long, Double>? = withContext(Dispatchers.IO) {
        try {
            val url = "https://api.open-meteo.com/v1/forecast?latitude=" + DE_WIND.joinToString(",") { it.first.toString() } +
                "&longitude=" + DE_WIND.joinToString(",") { it.second.toString() } + "&hourly=wind_speed_100m&timeformat=unixtime&forecast_days=3"
            val arr = org.json.JSONArray(Api.get(url, false))
            val sum = HashMap<Long, Double>(); val wsum = HashMap<Long, Double>()
            for (k in 0 until minOf(arr.length(), DE_WIND.size)) {
                val h = arr.getJSONObject(k).getJSONObject("hourly")
                val t = h.getJSONArray("time"); val w = h.getJSONArray("wind_speed_100m")
                for (i in 0 until minOf(t.length(), w.length())) if (!w.isNull(i)) {
                    val key = t.getLong(i)
                    sum[key] = (sum[key] ?: 0.0) + w.getDouble(i) * DE_WIND[k].third
                    wsum[key] = (wsum[key] ?: 0.0) + DE_WIND[k].third
                }
            }
            sum.mapValues { it.value / wsum[it.key]!! }.takeIf { it.isNotEmpty() }
        } catch (e: Exception) { null }
    }

    /** Windtendenz aus dem Deutschland-Mittelwind (gleiche Regel wie windTrend). */
    fun windTrendDe(w: Map<Long, Double>, nowSec: Long): Int? {
        val base = nowSec / 3600 * 3600
        val cur = w[base] ?: return null
        val fut = (5..7).mapNotNull { w[base + it * 3600L]?.let { v -> bft(v).toDouble() } }
        if (fut.isEmpty()) return null
        fun eff(b: Double) = b.coerceIn(2.0, 7.0)
        val d = eff(fut.average()) - eff(bft(cur).toDouble())
        return when { d >= 1.5 -> 2; d >= 0.5 -> 1; d <= -1.5 -> -2; d <= -0.5 -> -1; else -> 0 }
    }

    /** Himmelsrichtung, aus der der Wind weht. */
    fun windDirText(deg: Double): String = listOf("N", "NO", "O", "SO", "S", "SW", "W", "NW")[(((deg % 360.0 + 360.0) % 360.0 + 22.5) / 45.0).toInt() % 8]

    fun codeText(h: Hour): String = when (h.code) {
        0 -> "klar"
        1 -> "überwiegend klar"
        2 -> "teils bewölkt"
        3 -> "bedeckt"
        45, 48 -> "Nebel"
        in 51..57 -> "Niesel"
        in 61..65 -> "Regen"
        66, 67 -> "gefrierender Regen"
        in 71..77 -> "Schnee"
        in 80..82 -> "Regenschauer"
        85, 86 -> "Schneeschauer"
        95 -> "Gewitter"
        96, 99 -> "Gewitter mit Hagel"
        else -> if (h.cloud < 25.0) "klar" else if (h.cloud < 60.0) "teils bewölkt" else "bewölkt"
    }

    // ---------- Jahreswerte ----------

    private const val SERIES = "https://re.jrc.ec.europa.eu/api/v5_3/seriescalc"
    private const val LABEL3 = "Mittel der fünf Jahre 2019 bis 2023 (PVGIS)"
    private const val LABEL_LT = "Langzeitmittel aus vielen Jahren (PVGIS)"

    private fun lossOf(p: Plant) = (100 - p.eff).coerceIn(0, 60)

    /** Letzte fünf volle Jahre aus dem Open-Meteo-Archiv, mit dem gleichen Leistungsmodell wie die Prognose. */
    private fun fetchFiveYears(p: Plant): Pair<List<Double>, String> {
        val end = LocalDate.now().year - 1
        val start = end - 4
        val json = Api.get(
            "https://archive-api.open-meteo.com/v1/archive?latitude=${p.lat}&longitude=${p.lon}&tilt=${p.tilt}&azimuth=${p.az}" +
                "&start_date=$start-01-01&end_date=$end-12-31&hourly=global_tilted_irradiance,temperature_2m&timezone=auto", false
        )
        val h = JSONObject(json).getJSONObject("hourly")
        val time = h.getJSONArray("time")
        val gti = h.getJSONArray("global_tilted_irradiance")
        val tmp = h.getJSONArray("temperature_2m")
        val sums = HashMap<Int, DoubleArray>()
        for (i in 0 until time.length()) {
            if (gti.isNull(i)) continue
            val g = gti.getDouble(i).coerceAtLeast(0.0)
            val t = if (tmp.isNull(i)) 10.0 else tmp.getDouble(i)
            val ts = time.getString(i) // 2024-05-17T13:00
            val w = whPerKwp(p, g, t, ts.substring(0, 10), ts.substring(11, 13).toInt())
            sums.getOrPut(ts.substring(0, 4).toInt()) { DoubleArray(12) }[ts.substring(5, 7).toInt() - 1] += w
        }
        val full = sums.filterValues { it.sum() > 0.0 }
        if (full.size < 3) throw IllegalStateException("zu wenig Jahre")
        val out = DoubleArray(12)
        for (a in full.values) for (m in 0 until 12) out[m] += a[m] / 1000.0 / full.size
        return out.toList() to "Mittel der ${full.size} Jahre ${full.keys.min()} bis ${full.keys.max()} (Open-Meteo)"
    }

    /** Stundenreihe 2019 bis 2023 (neuere Jahre hat PVGIS nicht), daraus Monatssummen und deren Mittel. */
    private fun fetchThreeYears(p: Plant): List<Double> {
        val json = Api.get(
            "$SERIES?lat=${p.lat}&lon=${p.lon}&peakpower=1&loss=${lossOf(p)}&angle=${p.tilt}&aspect=${p.az}" +
                "&pvcalculation=1&startyear=2019&endyear=2023&outputformat=json", false
        )
        val arr = JSONObject(json).getJSONObject("outputs").getJSONArray("hourly")
        val sums = HashMap<Int, DoubleArray>() // Jahr -> 12 Monatssummen in Wh
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val t = o.getString("time")
            val y = t.substring(0, 4).toInt()
            val m = t.substring(4, 6).toInt()
            if (m !in 1..12) continue
            sums.getOrPut(y) { DoubleArray(12) }[m - 1] += o.optDouble("P", 0.0)
        }
        if (sums.size < 2) throw IllegalStateException("zu wenig Jahre")
        val out = DoubleArray(12)
        for (a in sums.values) for (m in 0 until 12) out[m] += a[m] / 1000.0 / sums.size
        if (out.sum() <= 0.0) throw IllegalStateException("leer")
        return out.toList()
    }

    private fun fetchLongTerm(p: Plant): List<Double> {
        val json = if (Api.hasProxy) {
            Api.get("${Api.proxy}/yearly?latitude=${p.lat}&longitude=${p.lon}&tilt=${p.tilt}&azimuth=${p.az}&loss=${lossOf(p)}", true)
        } else {
            Api.get("$PVGIS?lat=${p.lat}&lon=${p.lon}&peakpower=1&loss=${lossOf(p)}&angle=${p.tilt}&aspect=${p.az}&outputformat=json", false)
        }
        return parseYear(json)
    }

    /** kWh je kWp und Monat, 12 Werte (Januar bis Dezember), aus der PVcalc-Antwort. */
    fun parseYear(json: String): List<Double> {
        val arr = JSONObject(json).getJSONObject("outputs").getJSONObject("monthly").getJSONArray("fixed")
        val out = DoubleArray(12)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val m = o.getInt("month")
            if (m in 1..12) out[m - 1] = o.getDouble("E_m")
        }
        if (out.sum() <= 0.0) throw IllegalStateException("leer")
        return out.toList()
    }

    fun cachedYear(ctx: Context, p: Plant): YearData? {
        val sp = prefs(ctx)
        if (sp.getString("ysig5_${p.id}", null) != yearSig(p)) return null
        return try {
            val v = (sp.getString("ycsv5_${p.id}", null) ?: return null).split(",").map { it.toDouble() }
            if (v.size != 12) null else YearData(v, sp.getString("ylab5_${p.id}", LABEL_LT) ?: LABEL_LT)
        } catch (e: Exception) {
            null
        }
    }

    suspend fun loadYear(ctx: Context, p: Plant): YearData = withContext(Dispatchers.IO) {
        val sp = prefs(ctx)
        val fresh = System.currentTimeMillis() - sp.getLong("yts5_${p.id}", 0L) < YEAR_TTL_MS
        val hit = if (fresh) cachedYear(ctx, p) else null
        if (hit != null) return@withContext hit
        val data = try {
            fetchFiveYears(p).let { YearData(it.first, it.second) }
        } catch (e: Exception) {
            try {
                YearData(fetchThreeYears(p), LABEL3)
            } catch (e2: Exception) {
                YearData(fetchLongTerm(p), LABEL_LT)
            }
        }
        sp.edit()
            .putString("ycsv5_${p.id}", data.perKwp.joinToString(","))
            .putString("ylab5_${p.id}", data.label)
            .putString("ysig5_${p.id}", yearSig(p))
            .putLong("yts5_${p.id}", System.currentTimeMillis())
            .apply()
        data
    }

    // ---------- Börsenpreise ----------

    private fun pricesJson(): String {
        if (Api.hasProxy) return Api.get("${Api.proxy}/prices?bzn=DE-LU", true)
        val today = LocalDate.now(berlin)
        return ecGet("https://api.energy-charts.info/price?bzn=DE-LU&start=${today.minusDays(2)}&end=${today.plusDays(2)}")
    }

    /** Fasst Viertelstundenwerte zu Stundenmittel zusammen. EUR/MWh geteilt durch 10 ergibt ct/kWh. Ab vorgestern 0 Uhr. */
    @Volatile var surcharge: Surcharge? = null
    @Volatile var priceDiag: String = ""

    fun parsePrices(json: String): List<PriceHour> {
        val o = JSONObject(json)
        priceDiag = o.optString("diag", "")
        o.optJSONObject("surcharge")?.let { sc ->
            surcharge = Surcharge(
                sc.optInt("year"),
                sc.optDouble("netzentgelt") + sc.optDouble("konzession") + sc.optDouble("umlagen") + sc.optDouble("stromsteuer"),
                sc.optDouble("vat", 19.0), sc.optString("source"),
                sc.optDouble("netzentgelt"), sc.optDouble("konzession"), sc.optDouble("umlagen"), sc.optDouble("stromsteuer")
            )
        }
        val t = o.getJSONArray("unix_seconds")
        val pr = o.getJSONArray("price")
        val dayStart = LocalDate.now(berlin).minusDays(2).atStartOfDay(berlin).toEpochSecond()
        val sums = LinkedHashMap<Long, DoubleArray>()
        for (i in 0 until minOf(t.length(), pr.length())) {
            if (pr.isNull(i)) continue
            val h = t.getLong(i) / 3600 * 3600
            if (h < dayStart) continue
            val a = sums.getOrPut(h) { DoubleArray(2) }
            a[0] += pr.getDouble(i)
            a[1] += 1.0
        }
        val out = sums.entries.map { PriceHour(it.key, it.value[0] / it.value[1] / 10.0) }.sortedBy { it.start }
        if (out.isEmpty()) throw IllegalStateException("leer")
        return out
    }

    fun cachedPrices(ctx: Context): List<PriceHour>? {
        val json = prefs(ctx).getString("prices2_json", null) ?: return null
        return try {
            parsePrices(json)
        } catch (e: Exception) {
            null
        }
    }

    suspend fun loadPrices(ctx: Context): List<PriceHour> = withContext(Dispatchers.IO) {
        val sp = prefs(ctx)
        if (System.currentTimeMillis() - sp.getLong("prices2_ts", 0L) < PRICE_TTL_MS) {
            cachedPrices(ctx)?.let { return@withContext it }
        }
        val json = pricesJson()
        val v = parsePrices(json)
        sp.edit().putString("prices2_json", json).putLong("prices2_ts", System.currentTimeMillis()).apply()
        v
    }

    // ---------- Strommix (Energy-Charts, Fraunhofer ISE) ----------

    val MIX_GROUPS = listOf("Kohle", "Erdgas", "Wind", "Solar", "Biomasse", "Wasserkraft", "Pumpspeicher", "Batterie", "Sonstige")
    private val mixCache = HashMap<Int, Pair<Long, MixSeries>>()

    private fun mixGroup(name: String): String? {
        val n = name.lowercase()
        return when {
            n.contains("load") || n.contains("share") || n.contains("consumption") -> null
            n.contains("coal") && !n.contains("gas") -> "Kohle"
            n.contains("lignite") -> "Kohle"
            n == "fossil gas" -> "Erdgas"
            n.contains("biomass") -> "Biomasse"
            n.contains("wind") -> "Wind"
            n.contains("pumped") -> "Pumpspeicher"
            n.contains("battery") -> "Batterie"
            n.contains("hydro") -> "Wasserkraft"
            n == "solar" -> "Solar"
            else -> "Sonstige"
        }
    }

    /**
     * Nettostromerzeugung je Gruppe (MW) plus Import/Export (MW, beides positiv). Auf höchstens [maxPoints] Zeitpunkte
     * gemittelt. Schneidet hinten alles ab, wofür noch keine Erzeugungswerte vorliegen.
     */
    fun parseMixSeries(json: String, maxPoints: Int, cbet: java.util.TreeMap<Long, DoubleArray>? = null, tradeSrc: String = ""): MixSeries? {
        val o = JSONObject(json)
        val t = o.getJSONArray("unix_seconds")
        val types = o.getJSONArray("production_types")
        val n = t.length()
        if (n == 0) return null
        val keys = MIX_GROUPS + listOf("Import", "Export", "Braunkohle", "Steinkohle", "PumpLaden", "BattLaden", "Last", "ImportBilanz", "ExportBilanz")
        val raw = keys.associateWith { DoubleArray(n) }
        var last = -1
        var haveTrade = false
        var carried = false
        var loadArr: org.json.JSONArray? = null
        var rslArr: org.json.JSONArray? = null
        val reported = IntArray(n)
        for (k in 0 until types.length()) {
            val ty = types.getJSONObject(k)
            val name = ty.optString("name")
            val d = ty.optJSONArray("data") ?: continue
            for (i in 0 until minOf(n, d.length())) if (!d.isNull(i)) reported[i]++
            val lower = name.lowercase()
            if (lower == "load") loadArr = d
            if (lower == "renewable share of load") rslArr = d
            if (lower.contains("cross") && lower.contains("border")) {
                haveTrade = true
                for (i in 0 until minOf(n, d.length())) {
                    if (d.isNull(i)) continue
                    val v = d.getDouble(i)
                    if (v > 0) raw["Import"]!![i] = v else raw["Export"]!![i] = -v
                }
                continue
            }
            // Speicher: Laden (negative Werte oder Verbrauchsreihe) getrennt erfassen, Abgabe läuft als eigene Gruppe
            val stor = if (lower.contains("pumped")) "Pump" else if (lower.contains("battery")) "Batt" else null
            val isCharge = lower.contains("consum") || (lower.contains("charge") && !lower.contains("discharge"))
            if (stor != null) {
                for (i in 0 until minOf(n, d.length())) {
                    if (d.isNull(i)) continue
                    val v = d.getDouble(i)
                    if (isCharge) raw[stor + "Laden"]!![i] += Math.abs(v)
                    else if (v < 0) raw[stor + "Laden"]!![i] += -v
                }
                if (isCharge) continue
            }
            val g = mixGroup(name) ?: continue
            val a = raw[g]!!
            // Kohle zusätzlich getrennt (Braun-/Steinkohle) für die CO2-Schätzung
            val sub = if (g == "Kohle") raw[if (lower.contains("brown") || lower.contains("lignite")) "Braunkohle" else "Steinkohle"] else null
            for (i in 0 until minOf(n, d.length())) {
                if (d.isNull(i)) continue
                val v = d.getDouble(i)
                if (v > 0) {
                    a[i] += v
                    if (sub != null) sub[i] += v
                    if (i > last) last = i
                }
            }
        }
        // Kurz nach Mitternacht unvollständig gemeldete Punkte (Wind oder Last fehlt) nicht als Messwert nehmen
        run {
            val thr = Math.ceil((reported.maxOrNull() ?: 0) * 0.8).toInt()
            // nur in der ersten Stunde nach Mitternacht (Berlin), sonst unverändert
            fun early(i: Int) = Instant.ofEpochSecond(t.getLong(i)).atZone(berlin).hour == 0
            while (last >= 0 && reported[last] < thr && early(last)) last--
        }
        // Unvollständige Endwerte nicht zeichnen: Wind (Land und See) und Last müssen gemeldet sein
        run {
            val pflicht = ArrayList<org.json.JSONArray>()
            for (k in 0 until types.length()) {
                val ty = types.getJSONObject(k)
                if (ty.optString("name").lowercase().contains("wind")) ty.optJSONArray("data")?.let { pflicht.add(it) }
            }
            loadArr?.let { pflicht.add(it) }
            // Solar ebenfalls Pflicht, aber nur tagsüber (9 bis 16 Uhr), damit fehlende Nachtwerte nichts abschneiden
            var solar: org.json.JSONArray? = null
            for (k in 0 until types.length()) {
                val ty = types.getJSONObject(k)
                if (ty.optString("name").lowercase() == "solar") solar = ty.optJSONArray("data")
            }
            fun fehlt(a: org.json.JSONArray, i: Int) = i >= a.length() || a.isNull(i)
            fun tag(i: Int) = Instant.ofEpochSecond(t.getLong(i)).atZone(berlin).hour in 9..15
            while (last >= 0 && (pflicht.any { fehlt(it, last) } || (tag(last) && solar?.let { fehlt(it, last) } == true))) last--
        }
        if (last < 0) return null
        loadArr?.let { la0 -> for (i in 0 until minOf(n, la0.length())) if (!la0.isNull(i)) raw["Last"]!![i] = la0.getDouble(i) }
        // Handel über alle Grenzen einzeln (brutto): Import = Summe aller Einfuhren, Export = Summe aller Ausfuhren.
        // Die Gesamtzeile aus public_power ist nur der Saldo und würde Import und Export gegeneinander aufrechnen.
        if (cbet != null && cbet.isNotEmpty()) {
            // Vorzeichen prüfen: Der Saldo der Einzelgrenzen muss zur Gesamtzeile aus public_power passen. Sonst sind Import und Export vertauscht.
            var dot = 0.0
            if (haveTrade) for (i in 0..last) {
                val en = cbet.floorEntry(t.getLong(i)) ?: continue
                if (t.getLong(i) - en.key > 3600L) continue
                dot += (raw["Import"]!![i] - raw["Export"]!![i]) * (en.value[0] - en.value[1])
            }
            val swap = dot < 0.0
            // Die Flussdaten kommen später als die Erzeugung: für die jüngsten Punkte ohne Flusswert den letzten bekannten (bis 4 h) fortschreiben,
            // statt die Gesamtzeile aus public_power (dort oft 0) zu nehmen
            var lastImp = 0.0
            var lastExp = 0.0
            var lastTs = -1L
            for (i in 0..last) {
                val ts = t.getLong(i)
                val en = cbet.floorEntry(ts)
                if (en != null && ts - en.key <= 8 * 3600L) {
                    lastImp = if (swap) en.value[1] else en.value[0]
                    lastExp = if (swap) en.value[0] else en.value[1]
                    lastTs = ts
                    raw["Import"]!![i] = lastImp
                    raw["Export"]!![i] = lastExp
                } else if (lastTs >= 0 && ts - lastTs <= 8 * 3600L) {
                    raw["Import"]!![i] = lastImp
                    raw["Export"]!![i] = lastExp
                    carried = true
                }
            }
            haveTrade = true
        }
        // Import und Export bleiben so, wie sie gemeldet werden: keine rechnerische Auffüllung aus der Bilanz
        val len = last + 1
        val step = Math.ceil(len / maxPoints.toDouble()).toInt().coerceAtLeast(1)
        val cnt = (len + step - 1) / step
        val times = LongArray(cnt) { t.getLong(it * step) }
        val out = keys.associateWith { key ->
            val src = raw[key]!!
            DoubleArray(cnt) { b ->
                val from = b * step
                val to = minOf(len, from + step)
                var s = 0.0
                for (i in from until to) s += src[i]
                s / (to - from)
            }
        }
        // Anteil am aktuellen Strombedarf: letzter Zeitpunkt mit Lastwert
        var solarShare: Double? = null
        var renShare: Double? = null
        var windShare: Double? = null
        var shareT = 0L
        val la = loadArr
        var solarT = 0L
        var windT = 0L
        var solarEinzeln: Double? = null
        var windEinzeln: Double? = null
        if (la != null) {
            // Solar und Wind unabhängig voneinander: jeweils der letzte Zeitpunkt, an dem diese Quelle und die Last gemeldet sind
            fun einzeln(art: String): Pair<Double, Long>? {
                val reihen = (0 until types.length()).map { types.getJSONObject(it) }
                    .filter { val name = it.optString("name").lowercase(); if (art == "solar") name == "solar" else name.contains("wind") }
                    .mapNotNull { it.optJSONArray("data") }
                if (reihen.isEmpty()) return null
                for (i in minOf(n, la.length()) - 1 downTo 0) {
                    if (la.isNull(i) || la.getDouble(i) <= 1000.0) continue
                    if (reihen.any { i >= it.length() || it.isNull(i) }) continue
                    return reihen.sumOf { maxOf(0.0, it.getDouble(i)) } / la.getDouble(i) * 100.0 to t.getLong(i)
                }
                return null
            }
            einzeln("solar")?.let { solarEinzeln = it.first; solarT = it.second }
            einzeln("wind")?.let { windEinzeln = it.first; windT = it.second }
            var li = -1
            for (i in minOf(last + 1, la.length()) - 1 downTo 0) {
                if (!la.isNull(i) && la.getDouble(i) > 1000.0) { li = i; break }
            }
            if (li >= 0) {
                val load = la.getDouble(li)
                solarShare = raw["Solar"]!![li] / load * 100.0
                windShare = raw["Wind"]!![li] / load * 100.0
                val rsl = rslArr
                renShare = if (rsl != null && li < rsl.length() && !rsl.isNull(li)) rsl.getDouble(li)
                else (raw["Solar"]!![li] + raw["Wind"]!![li] + raw["Biomasse"]!![li] + raw["Wasserkraft"]!![li]) / load * 100.0
                shareT = t.getLong(li)
            }
        }
        return MixSeries(times, out, haveTrade || cbet != null, solarEinzeln ?: solarShare, renShare, shareT, -1,
            if (carried && tradeSrc.isNotEmpty()) "$tradeSrc, jüngste Werte fortgeschrieben" else tradeSrc, windEinzeln ?: windShare,
            if (solarEinzeln != null) solarT else shareT, if (windEinzeln != null) windT else shareT)
    }

    /** Grenzüberschreitender Handel je Land (GW), als MW: je Zeitpunkt [Summe der Einfuhren, Summe der Ausfuhren]. */
    private fun cbetMap(json: String): java.util.TreeMap<Long, DoubleArray> {
        val o = JSONObject(json)
        val t = o.getJSONArray("unix_seconds")
        val cs = o.optJSONArray("countries") ?: return java.util.TreeMap()
        val m = java.util.TreeMap<Long, DoubleArray>()
        for (k in 0 until cs.length()) {
            val co = cs.getJSONObject(k)
            // Die Zeile "sum" ist schon der Gesamtsaldo aller Länder und darf nicht noch einmal mitgezählt werden (sonst doppelter Export)
            if (co.optString("name").trim().equals("sum", ignoreCase = true)) continue
            val d = co.optJSONArray("data") ?: continue
            for (i in 0 until minOf(t.length(), d.length())) {
                if (d.isNull(i)) continue
                val v = d.getDouble(i) * 1000.0
                val a = m.getOrPut(t.getLong(i)) { DoubleArray(3) }
                if (v > 0) a[0] += v else a[1] += -v
                a[2] += 1.0
            }
        }
        // Die jüngsten Zeitpunkte sind oft unvollständig (erst einzelne Länder haben gemeldet, Summe viel zu klein): solche Punkte verwerfen,
        // die Reihe fällt dann auf den letzten vollständigen Wert zurück
        val maxCnt = m.values.maxOfOrNull { it[2] } ?: 0.0
        m.values.removeAll { it[2] < maxCnt * 0.75 }
        return m
    }

    // Energy-Charts erlaubt nur ca. 2 Anfragen pro Minute (Burst 4): einfacher Token-Bucket, damit keine Antworten mit HTTP 429 verloren gehen
    private val ecLock = Any()
    private var ecTokens = 2.0
    private var ecLast = System.currentTimeMillis()

    /** Wird gesetzt, wenn der Zwischenspeicher des Workers veraltete Daten geliefert hat: dann direkt bei Energy-Charts abrufen. */
    @Volatile private var ecForceDirect = false
    @Volatile private var lastDirectTry = 0L
    /** Letzter Fehler beim Laden von Strommix/Netzlast (für die Anzeige, wenn nichts kommt). */
    @Volatile var mixErr = ""
    @Volatile private var proxyErr = ""

    private fun ecGet(url: String): String {
        // Mit eigenem Worker: gemeinsamer Zwischenspeicher, kein Anfragelimit auf dem Handy. Fehlt die Route oder schlägt es fehl, direkt abrufen.
        val ecBase = "https://api.energy-charts.info/"
        if (Api.hasProxy && !ecForceDirect && url.startsWith(ecBase)) {
            try {
                return Api.get(Api.proxy + "/ec/" + url.removePrefix(ecBase), true)
            } catch (e: Exception) {
                proxyErr = (e.message ?: e.javaClass.simpleName).take(70)
            }
        }
        return try { ecGetDirect(url) } catch (e: Exception) {
            throw java.io.IOException((if (proxyErr.isNotEmpty()) "Worker: $proxyErr; direkt: " else "") + (e.message ?: e.javaClass.simpleName), e)
        }
    }

    private fun ecGetDirect(url: String): String {
        var wait = 0L
        synchronized(ecLock) {
            val now = System.currentTimeMillis()
            ecTokens = minOf(2.0, ecTokens + (now - ecLast) / 30000.0)
            ecLast = now
            if (ecTokens < 1.0) wait = ((1.0 - ecTokens) * 30000.0).toLong()
            ecTokens -= 1.0
        }
        if (wait > 0) Thread.sleep(wait)
        return try {
            Api.get(url, false)
        } catch (e: java.io.IOException) {
            if (e.message?.contains("429") == true) {
                Thread.sleep(30000)
                Api.get(url, false)
            } else throw e
        }
    }

    private val fcCache = HashMap<String, Pair<Long, java.util.TreeMap<Long, Double>>>()

    /** Prognosereihe (MW) je Zeitstempel aus public_power_forecast; leer bei Fehlern. */
    private fun forecastMap(type: String, day: LocalDate, to: LocalDate = day, tries: Int = 3): java.util.TreeMap<Long, Double> {
        val ck = "$type|$day|$to"
        synchronized(fcCache) { fcCache[ck] }?.let { if (System.currentTimeMillis() - it.first < 25L * 60 * 1000) return it.second }
        val m = java.util.TreeMap<Long, Double>()
        // bis zu drei Versuche mit Pause: ein Fehlschlag (z. B. Anfragelimit) darf nicht still eine halbe Reihe ergeben
        for (attempt in 0 until tries) {
            if (attempt > 0) Thread.sleep(20000)
            try {
                val o = JSONObject(ecGet("https://api.energy-charts.info/public_power_forecast?country=de&production_type=$type&forecast_type=current&start=$day&end=$to"))
                val t = o.getJSONArray("unix_seconds")
                val d = o.optJSONArray("forecast_values") ?: o.optJSONArray("data") ?: break
                for (i in 0 until minOf(t.length(), d.length())) if (!d.isNull(i)) m[t.getLong(i)] = d.getDouble(i)
                if (m.isNotEmpty()) {
                    synchronized(fcCache) { fcCache[ck] = System.currentTimeMillis() to m }
                    break
                }
            } catch (e: Exception) {
            }
        }
        return m
    }

    /** Anteil Erneuerbarer/Solar an der Last laut Energy-Charts-Prognose (ren_share_forecast) zum Zeitpunkt ts: Paar (ren %, solar %) oder null. */
    private fun renShareAt(ts: Long): Pair<Double, Double?>? {
        try {
            val o = JSONObject(ecGet("https://api.energy-charts.info/ren_share_forecast?country=de"))
            val t = o.getJSONArray("unix_seconds")
            val r = o.optJSONArray("ren_share") ?: return null
            val so = o.optJSONArray("solar_share")
            var best = -1
            for (i in 0 until minOf(t.length(), r.length())) if (t.getLong(i) <= ts && !r.isNull(i)) best = i
            if (best < 0 || ts - t.getLong(best) > 3600L) return null
            val sol = if (so != null && best < so.length() && !so.isNull(best)) so.getDouble(best) else null
            return r.getDouble(best) to sol
        } catch (e: Exception) {
            return null
        }
    }

    private var swCache: Pair<Long, Pair<Map<Long, Double>, Map<Long, Double>>>? = null

    /** Prognose Solar und Wind (Land + See) in Deutschland für heute bis übermorgen: Stundenbeginn in Sekunden -> mittlere Leistung (Solar, Wind). */
    suspend fun loadSolarWindForecast(ctx: Context? = null): Pair<Map<Long, Double>, Map<Long, Double>>? = withContext(Dispatchers.IO) {
        swCache?.let { if (System.currentTimeMillis() - it.first < 30L * 60 * 1000) return@withContext it.second }
        var out = fetchSolarWind()
        if (out == null) { Thread.sleep(2500); out = fetchSolarWind() }
        if (out != null) {
            swCache = System.currentTimeMillis() to out
            ctx?.let { c ->
                fun enc(m: Map<Long, Double>) = m.entries.joinToString(",") { "${it.key}:${it.value}" }
                prefs(c).edit().putString("sw_fc_sol", enc(out.first)).putString("sw_fc_wnd", enc(out.second)).putLong("sw_fc_ts", System.currentTimeMillis()).apply()
            }
            return@withContext out
        }
        ctx?.let { c ->
            val sp = prefs(c)
            if (System.currentTimeMillis() - sp.getLong("sw_fc_ts", 0L) < 12L * 3600 * 1000) {
                fun dec(t: String?): Map<Long, Double>? = try { t?.split(",")?.associate { e -> val kv = e.split(":"); kv[0].toLong() to kv[1].toDouble() } } catch (e: Exception) { null }
                val so = dec(sp.getString("sw_fc_sol", null)); val wi = dec(sp.getString("sw_fc_wnd", null))
                if (so != null && wi != null && so.isNotEmpty() && wi.isNotEmpty()) return@withContext so to wi
            }
        }
        null
    }

    private fun fetchSolarWind(): Pair<Map<Long, Double>, Map<Long, Double>>? {
        return try {
            val d0 = java.time.LocalDate.now(berlin)
            val pkg = forecastPackage(listOf(d0, d0)) ?: run { swErr = "Abruf fehlgeschlagen (Worker: " + pkgErr + ")"; return null }
            fun hourly(vararg keys: String): Map<Long, Double> {
                val sum = HashMap<Long, DoubleArray>()
                for (k in keys) pkg[k]?.forEach { (t, v) -> val a = sum.getOrPut(t / 3600L * 3600L) { DoubleArray(2) }; a[0] += v; a[1] += 1.0 }
                // Land und See werden je Viertelstunde addiert: Mittel über die Punkte beider Teile ergibt die Summe der Mittel
                return sum.mapValues { it.value[0] / (it.value[1] / keys.size).coerceAtLeast(1.0) }
            }
            val sol = hourly("solar"); val wnd = hourly("wind_onshore", "wind_offshore")
            if (sol.isEmpty() || wnd.isEmpty()) { swErr = "Solar ${sol.size} / Wind ${wnd.size} Stunden"; null } else { swErr = ""; sol to wnd }
        } catch (e: Exception) { swErr = (e.message ?: e.javaClass.simpleName).take(60); null }
    }

    private var renFcCache: Pair<Long, List<Pair<Long, Double>>>? = null

    /** Prognose des Anteils erneuerbarer Energien an der Last (Wind, Sonne u. a.), je Stunde gemittelt: (Stundenbeginn in Sekunden, Prozent). */
    suspend fun loadRenForecast(ctx: Context? = null): List<Pair<Long, Double>>? = withContext(Dispatchers.IO) {
        renFcCache?.let { if (System.currentTimeMillis() - it.first < 30L * 60 * 1000) return@withContext it.second }
        var out: List<Pair<Long, Double>>? = fetchRenForecast()
        if (out == null) { Thread.sleep(2500); out = fetchRenForecast() }
        if (out != null) {
            renFcCache = System.currentTimeMillis() to out
            ctx?.let { c -> prefs(c).edit().putString("ren_fc", out.joinToString(",") { "${it.first}:${it.second}" }).putLong("ren_fc_ts", System.currentTimeMillis()).apply() }
            return@withContext out
        }
        // Abruf gescheitert: zuletzt gespeicherte Prognose bis 12 Stunden alt weiterverwenden
        ctx?.let { c ->
            val sp = prefs(c)
            if (System.currentTimeMillis() - sp.getLong("ren_fc_ts", 0L) < 12L * 3600 * 1000) {
                val txt = sp.getString("ren_fc", null) ?: return@let
                return@withContext try { txt.split(",").map { e -> val kv = e.split(":"); kv[0].toLong() to kv[1].toDouble() } } catch (e: Exception) { null }
            }
        }
        null
    }

    private fun fetchRenForecast(): List<Pair<Long, Double>>? {
        return try {
            val o = JSONObject(ecGet("https://api.energy-charts.info/ren_share_forecast?country=de"))
            val t = o.getJSONArray("unix_seconds")
            val r = o.optJSONArray("ren_share") ?: return null
            val sum = java.util.TreeMap<Long, DoubleArray>()
            for (i in 0 until minOf(t.length(), r.length())) {
                if (r.isNull(i)) continue
                val hs = t.getLong(i) / 3600L * 3600L
                val a = sum.getOrPut(hs) { DoubleArray(2) }
                a[0] += r.getDouble(i); a[1] += 1.0
            }
            val out = sum.entries.map { it.key to it.value[0] / it.value[1] }
            if (out.size < 6) { renErr = "nur ${out.size} Stunden"; null } else { renErr = ""; out }
        } catch (e: Exception) {
            renErr = (e.message ?: e.javaClass.simpleName).take(60)
            null
        }
    }

    @Volatile var renErr: String = ""
    @Volatile var swErr: String = ""

    /** Hängt hinter den letzten Messwert bis jetzt vorläufige Punkte an: Solar und Wind aus der Prognose, alles andere fortgeschrieben. */
    private fun forecastMapDays(type: String, days: List<LocalDate>): java.util.TreeMap<Long, Double> {
        // Ein Aufruf über beide Tage (Energy-Charts begrenzt die Anfragen pro Minute)
        // Last-Prognose ist optional (ein Versuch): ohne sie wird die letzte Last fortgeschrieben und die Lücke steht im Import
        return forecastMap(type, days.first(), days.last(), if (type == "load") 2 else 3)
    }

    /** Prognosepaket (Solar, Wind Land/See, Last) in einem Abruf über den Worker, auf gemeinsamem Zeitraster; null ohne Worker oder bei Fehler. */
    private fun forecastPackage(days: List<LocalDate>): Map<String, java.util.TreeMap<Long, Double>>? {
        if (!Api.hasProxy) { pkgErr = "kein Worker"; return null }
        return try {
            val o = JSONObject(Api.get(Api.proxy + "/fcnow?start=" + days.first() + "&end=" + days.last(), true))
            val t = o.getJSONArray("t")
            val out = HashMap<String, java.util.TreeMap<Long, Double>>()
            pkgMissing = o.optJSONArray("missing")?.let { a -> (0 until a.length()).joinToString(", ") { a.getString(it) } } ?: ""
            for (key in listOf("solar", "wind_onshore", "wind_offshore", "load")) {
                val a = o.optJSONArray(key) ?: continue
                val m = java.util.TreeMap<Long, Double>()
                for (i in 0 until minOf(t.length(), a.length())) if (!a.isNull(i)) m[t.getLong(i)] = a.getDouble(i)
                if (m.isNotEmpty()) out[key] = m
            }
            out
        } catch (ex: Exception) {
            pkgErr = (ex.message ?: ex.javaClass.simpleName).take(70)
            null
        }
    }
    @Volatile private var pkgErr = ""

    /** ENTSO-E über den Worker (ein Abruf, vorab gesammelt): Stunde (Sekunden) -> [Import, Export] in MW, als (Fahrplan, gemessen); null ohne Worker/Token. */
    private fun xbData(): Pair<java.util.TreeMap<Long, DoubleArray>?, java.util.TreeMap<Long, DoubleArray>?>? {
        if (!Api.hasProxy) return null
        return try {
            val o = JSONObject(Api.get(Api.proxy + "/xb", true))
            fun rd(k: String): java.util.TreeMap<Long, DoubleArray>? {
                val x = o.optJSONObject(k) ?: return null
                val t = x.getJSONArray("t"); val im = x.getJSONArray("imp"); val ex = x.getJSONArray("exp")
                val m = java.util.TreeMap<Long, DoubleArray>()
                for (i in 0 until minOf(t.length(), im.length(), ex.length())) m[t.getLong(i)] = doubleArrayOf(im.getDouble(i), ex.getDouble(i))
                return m.takeIf { it.isNotEmpty() }
            }
            xbStat = o.optJSONObject("stat")?.let { "Fahrplan wich zuletzt im Schnitt um " + Calc.fmt1(it.getDouble("mae") / 1000.0) + " GW von den Messwerten ab" } ?: ""
            Pair(rd("plan"), rd("phys"))
        } catch (e: Exception) { null }
    }

    /** Kurzdiagnose zur Fortschreibung (wird unter dem Strommix angezeigt, solange Fehler auftreten). */
    @Volatile var mixDiag: String = ""
    @Volatile var pkgMissing: String = ""
    @Volatile var xbStat: String = ""

    private fun extendToNow(s: MixSeries, days: List<LocalDate>): MixSeries {
        val n = s.t.size
        if (n < 2) { mixDiag = "zu wenige Messpunkte"; return s }
        val stepS = s.t[n - 1] - s.t[n - 2]
        if (stepS != 900L) { mixDiag = "Messraster ist nicht 15 Minuten (" + stepS + " s)"; return s }
        val now = System.currentTimeMillis() / 1000
        val lastT = s.t[n - 1]
        val add = ((now - lastT) / 900).toInt().coerceAtMost(24)
        if (add < 1) { mixDiag = "Messwert ist aktuell, nichts aufzufüllen"; return s }
        val hourNow = java.time.ZonedDateTime.now(berlin).hour
        val solarNow = s.v["Solar"]?.get(n - 1) ?: 0.0
        val pkg = forecastPackage(days)
        fun fc(type: String) = pkg?.get(type) ?: forecastMapDays(type, days)
        val solar = if (solarNow < 50.0 && (hourNow >= 17 || hourNow < 7)) java.util.TreeMap<Long, Double>() else fc("solar")
        val loadFc = fc("load")
        run {
            fun last(m: java.util.TreeMap<Long, Double>?): String = if (m == null || m.isEmpty()) "–" else java.time.Instant.ofEpochSecond(m.lastKey()).atZone(berlin).toLocalTime().toString().take(5)
            mixDiag = (if (pkgMissing.isNotEmpty()) "Worker meldet fehlend: $pkgMissing · " else "") + "Prognose " + (if (pkg == null) "Einzelabruf" else "Paket") + ": Land bis " + last(pkg?.get("wind_onshore")) + ", See bis " + last(pkg?.get("wind_offshore")) + ", Last bis " + last(loadFc)
        }
        // Wind nur, wenn beide Teile (Land und See) vorliegen; sonst fehlt ein großer Teil und die Reihe wäre falsch
        val wind = java.util.TreeMap<Long, Double>()
        val windParts = listOf("wind_onshore", "wind_offshore").map { fc(it) }
        // Ohne Windprognose keine vorläufigen Punkte: sonst bliebe der letzte Wind-Messwert stehen und die Bilanz kippt in einen riesigen Import
        fun at(m: java.util.TreeMap<Long, Double>, ts: Long): Double? {
            val e = m.floorEntry(ts) ?: return null
            return if (ts - e.key <= 3600L) e.value else null
        }
        // Fehlt nur Land ODER See, wird dieser Teil vom letzten Messwert fortgeschrieben (Gesamtwind minus Prognose des anderen Teils zum letzten Messzeitpunkt)
        val fehlend = windParts.count { it.isEmpty() }
        val lastWind = s.v["Wind"]?.get(n - 1)
        if (fehlend == 2 || (fehlend == 1 && lastWind == null)) { mixDiag += " · Windprognose fehlt, keine Fortschreibung"; return s }
        val windRest: Double? = if (fehlend == 1) {
            val vorhanden = if (windParts[0].isEmpty()) windParts[1] else windParts[0]
            val e = vorhanden.floorEntry(lastT)
            if (e == null || lastT - e.key > 3600L) { mixDiag += " · Windprognose fehlt, keine Fortschreibung"; return s }
            mixDiag += " · " + (if (windParts[0].isEmpty()) "Wind Land" else "Wind See") + " aus dem letzten Messwert und der Änderung des anderen Teils hochgerechnet"
            (lastWind!! - e.value).coerceAtLeast(0.0)
        } else null
        // Änderung des vorhandenen Teils gegenüber dem letzten Messzeitpunkt (Faktor, begrenzt auf 0,5 bis 2), auf den fehlenden Teil übertragen
        val gegenstueck = if (fehlend == 1) (if (windParts[0].isEmpty()) windParts[1] else windParts[0]) else null
        val basisGegen = gegenstueck?.floorEntry(lastT)?.value
        fun restBei(ts: Long): Double? {
            if (windRest == null) return null
            val g = gegenstueck?.let { at(it, ts) }
            val faktor = if (g != null && basisGegen != null && basisGegen > 300.0) (g / basisGegen).coerceIn(0.5, 2.0) else 1.0
            return windRest * faktor
        }
        // Wind (beide Teile) ist Pflicht; die Last-Prognose ist optional, sonst bleibt die letzte Last und die Bilanz-Lücke geht in den Import
        val t2 = LongArray(n + add) { if (it < n) s.t[it] else lastT + 900L * (it - n + 1) }
        val v2 = HashMap<String, DoubleArray>()
        for ((k, arr) in s.v) {
            val na = DoubleArray(n + add) { if (it < n) arr[it] else arr[n - 1] }
            if (k == "Wind") {
                // Land und See je Zeitpunkt getrennt nachschlagen und addieren (verschiedene Zeitraster dürfen sich nicht überdecken)
                for (i in n until n + add) {
                    val a1 = if (windRest != null && windParts[0].isEmpty()) restBei(t2[i]) else at(windParts[0], t2[i])
                    val a2 = if (windRest != null && windParts[1].isEmpty()) restBei(t2[i]) else at(windParts[1], t2[i])
                    if (a1 != null && a2 != null) na[i] = (a1 + a2).coerceAtLeast(0.0) else { mixDiag += " · Wind-Lücke bei " + java.time.Instant.ofEpochSecond(t2[i]).atZone(berlin).toLocalTime().toString().take(5); return s }
                }
                v2[k] = na
                continue
            }
            val fc = when (k) { "Solar" -> solar; "Last" -> loadFc; else -> null }
            if (fc != null && fc.isNotEmpty()) for (i in n until n + add) at(fc, t2[i])?.let { na[i] = it.coerceAtLeast(0.0) }
            v2[k] = na
        }
        // Import/Export der vorläufigen Punkte: die Flussmeldungen sind stets Stunden alt, deshalb Saldo aus der Bilanz (Last - Erzeugung + Speicher laden)
        var usedPlan = false
        var usedPhys = false
        run {
            val lastA = v2["Last"]
            val imp = v2["Import"]; val exp = v2["Export"]
            val xbd = xbData()
            val plan = xbd?.first
            val phys = xbd?.second
            if (lastA != null && imp != null && exp != null) {
                val impB = v2["ImportBilanz"]
                val expB = v2["ExportBilanz"]
                for (i in n until n + add) {
                    // Bilanzdifferenz (Last + Speicher laden - Erzeugung - Netto-Import): getrennt ausgewiesen, Import/Export bleiben die gemeldeten Werte
                    fun withGap() {
                        val l0 = at(loadFc, t2[i])?.takeIf { it > 1000.0 } ?: return
                        var gen0 = 0.0
                        for (g in MIX_GROUPS) gen0 += v2[g]?.get(i) ?: 0.0
                        val gap = l0 - gen0 + (v2["PumpLaden"]?.get(i) ?: 0.0) + (v2["BattLaden"]?.get(i) ?: 0.0) - (imp[i] - exp[i])
                        if (gap >= 0) { impB?.set(i, gap); expB?.set(i, 0.0) } else { expB?.set(i, -gap); impB?.set(i, 0.0) }
                    }
                    val ph = phys?.floorEntry(t2[i])?.takeIf { t2[i] - it.key <= 3600L }
                    if (ph != null) { imp[i] = ph.value[0]; exp[i] = ph.value[1]; impB?.set(i, 0.0); expB?.set(i, 0.0); withGap(); usedPhys = true; continue }
                    val pe = plan?.floorEntry(t2[i])?.takeIf { t2[i] - it.key <= 3600L }
                    if (pe != null) { imp[i] = pe.value[0]; exp[i] = pe.value[1]; impB?.set(i, 0.0); expB?.set(i, 0.0); withGap(); usedPlan = true; continue }
                    val ld = at(loadFc, t2[i]) ?: continue
                    if (ld < 1000.0) continue
                    var gen = 0.0
                    for (g in MIX_GROUPS) gen += v2[g]?.get(i) ?: 0.0
                    val net = ld - gen + (v2["PumpLaden"]?.get(i) ?: 0.0) + (v2["BattLaden"]?.get(i) ?: 0.0)
                    if (net >= 0) { imp[i] = net; exp[i] = 0.0; impB?.set(i, 0.0) } else { imp[i] = 0.0; exp[i] = -net; impB?.set(i, 0.0) }
                }
            }
        }
        // Import und Export der vorläufigen Punkte siehe oben
        // Anteile am Verbrauch auf den vorläufigen Zeitpunkt umrechnen: Last aus Prognose, sonst vom letzten Messwert abgeleitet
        var sShare = s.solarShare
        var rShare = s.renShare
        var wShare = s.windShare
        var sT = s.shareT
        var soT = s.solarT
        var wiT = s.windT
        val mi = s.t.indexOf(s.shareT)
        val lastI = n + add - 1
        var load: Double? = at(loadFc, t2[lastI])?.takeIf { it > 1000.0 }
        if (load == null) load = v2["Last"]?.get(lastI)?.takeIf { it > 1000.0 }
        if (load == null && mi >= 0 && s.solarShare != null && s.solarShare > 0.5) load = (s.v["Solar"]?.get(mi) ?: 0.0) / s.solarShare * 100.0
        if (load != null && load > 1000.0) {
            fun g(k: String) = v2[k]?.get(lastI) ?: 0.0
            sShare = g("Solar") / load * 100.0
            wShare = g("Wind") / load * 100.0
            rShare = (g("Solar") + g("Wind") + g("Biomasse") + g("Wasserkraft")) / load * 100.0
            sT = t2[lastI]
            soT = t2[lastI]
            wiT = t2[lastI]
        }
        // Direkt aus der Energy-Charts-Prognose (Anteil an der prognostizierten Last), wenn verfügbar
        renShareAt(t2[lastI])?.let { (rs, ss) ->
            rShare = rs
            if (ss != null) { sShare = ss; soT = t2[lastI] }
            sT = t2[lastI]
        }
        return MixSeries(t2, v2, s.hasTrade, sShare, rShare, sT, n, if (usedPlan) "Fahrplan" else if (usedPhys) "ENTSO-E" else s.tradeSrc, wShare, soT, wiT)
    }

    /** Ergänzt die Tagesreihe um vorläufige Punkte bis jetzt (Prognosen); dauert länger und kommt deshalb nach der Grundansicht. */
    suspend fun extendMixNow(s: MixSeries): MixSeries = withContext(Dispatchers.IO) {
        val today = LocalDate.now(berlin)
        if (s.estFrom in 0 until s.t.size) return@withContext s
        // Letzter Messwert von heute, oder (kurz nach Mitternacht, wenn die Daten hinterherhinken) von gestern: dann beide Tage der Prognose nutzen
        val lastDay = Instant.ofEpochSecond(s.t.last()).atZone(berlin).toLocalDate()
        if (lastDay != today && lastDay != today.minusDays(1)) { mixDiag = "Messreihe weder von heute noch von gestern"; return@withContext s }
        if (lastDay != today && java.time.ZonedDateTime.now(berlin).hour >= 3) { mixDiag = "Keine heutigen Messwerte"; return@withContext s }
        val days = if (lastDay == today) listOf(today) else listOf(today.minusDays(1), today)
        mixDiag = "Fortschreibung läuft …"
        val e = try { extendToNow(s, days) } catch (ex: Exception) { mixDiag = "Fehler: " + ex.javaClass.simpleName + " " + (ex.message ?: ""); s }
        if (e !== s) synchronized(mixCache) { mixCache[0] = System.currentTimeMillis() to e }
        e
    }

    /** range: 0 = Tag (heute, sonst gestern), 1 = Woche (7 Tage), 2 = Jahr (365 Tage). */
    suspend fun loadMixSeries(range: Int): MixSeries? = withContext(Dispatchers.IO) {
        val ttl = when (range) { 0, 11 -> 10L * 60 * 1000; 1 -> 60L * 60 * 1000; else -> 6L * 3600 * 1000 }
        synchronized(mixCache) { mixCache[range] }?.let { if (System.currentTimeMillis() - it.first < ttl) return@withContext it.second }
        val today = LocalDate.now(berlin)
        fun fetch(from: LocalDate, to: LocalDate, max: Int, withTrade: Boolean = true): MixSeries? {
            val base = "https://api.energy-charts.info"
            val pj = ecGet("$base/public_power?country=de&start=$from&end=$to")
            if (!withTrade) return parseMixSeries(pj, max, null, "")
            // Physikalische Flüsse (cbpf) entsprechen der Bilanz; der Handelssaldo (cbet) weicht je Grenze deutlich ab und dient nur als Rückfall
            var src = "physikalisch"
            // Die Flussdaten kommen deutlich später als die Erzeugung (kurz nach Mitternacht fehlt für heute noch alles): Vortag mit abfragen
            val tFrom = if (from == to) from.minusDays(1) else from
            val trade = try {
                cbetMap(ecGet("$base/cbpf?country=de&start=$tFrom&end=$to")).takeIf { it.isNotEmpty() }
            } catch (e: Exception) {
                null
            } ?: try {
                src = "Handel (Rückfall)"
                cbetMap(ecGet("$base/cbet?country=de&start=$tFrom&end=$to"))
            } catch (e: Exception) {
                src = ""
                null
            }
            return parseMixSeries(pj, max, trade, if (trade != null && trade.isNotEmpty()) src else "")
        }
        // Ist der jüngste Punkt älter als 6 Stunden (und es ist nach 3 Uhr), hat der Zwischenspeicher des Workers veraltete Daten geliefert
        // (z. B. Stand kurz nach Mitternacht): dann einmal direkt bei Energy-Charts abrufen, statt mit alten Werten oder dem Vortag zu arbeiten.
        fun isStale(x: MixSeries?): Boolean {
            if (x == null) return true
            val hourNow = java.time.ZonedDateTime.now(berlin).hour
            return hourNow >= 3 && (System.currentTimeMillis() / 1000 - x.t.last()) > 6 * 3600L
        }
        fun fresh(from: LocalDate, to: LocalDate, max: Int, withTrade: Boolean = true): MixSeries? {
            var x = try { fetch(from, to, max, withTrade) } catch (e: Exception) { mixErr = (e.message ?: e.javaClass.simpleName).take(90); null }
            // Direkter Zweitabruf höchstens alle 15 Minuten (Energy-Charts begrenzt die Anfragen, sonst wartet die Anzeige lange auf "Lade Daten ...")
            if (isStale(x) && Api.hasProxy && to == today && System.currentTimeMillis() - lastDirectTry > 15 * 60 * 1000L) {
                lastDirectTry = System.currentTimeMillis()
                ecForceDirect = true
                try { fetch(from, to, max, withTrade)?.let { x = it } } catch (e: Exception) { } finally { ecForceDirect = false }
            }
            return x
        }
        var s = when (range) {
            // Ohne vollständige Daten für heute den letzten vollständigen Tag zeigen; die Karte nennt dann Datum und Stand, nie "aktuell".
            0 -> fresh(today, today, 96)
                ?: (1L..2L).firstNotNullOfOrNull { d -> try { fetch(today.minusDays(d), today.minusDays(d), 96) } catch (e: Exception) { mixErr = (e.message ?: e.javaClass.simpleName).take(90); null } }
            1 -> fresh(today.minusDays(6), today, 168)
            // Nur für die Netzlast-Karte: ohne Handelsdaten, eine einzige Abfrage
            11 -> fresh(today.minusDays(6), today, 168, withTrade = false)
            else -> fetch(today.minusDays(364), today, 183)
        }
        if (s != null) synchronized(mixCache) { mixCache[range] = System.currentTimeMillis() to s }
        s
    }

    private val profileCache = HashMap<String, Pair<Long, ProfileData>>()

    fun parseProfile(json: String): ProfileData {
        val o = JSONObject(json)
        val h = o.getJSONObject("hourly")
        val t = h.getJSONArray("time")
        val n = t.length()
        fun arr(name: String): DoubleArray {
            val a = h.optJSONArray(name) ?: return DoubleArray(n) { Double.NaN }
            return DoubleArray(n) { i -> if (a.isNull(i)) Double.NaN else a.getDouble(i) }
        }
        val levels = listOf(1000, 975, 950, 925, 900, 850, 800, 700, 600, 500, 400, 300, 250, 200, 150)
        val ccs = levels.map { arr("cloud_cover_" + it + "hPa") }
        val ghs = levels.map { arr("geopotential_height_" + it + "hPa") }
        return ProfileData(
            timezone = o.optString("timezone", "Europe/Berlin"),
            time = List(n) { t.getString(it) },
            levels = levels,
            cc = List(n) { i -> DoubleArray(levels.size) { k -> ccs[k][i] } },
            gh = List(n) { i -> DoubleArray(levels.size) { k -> ghs[k][i] } },
            low = arr("cloud_cover_low"), mid = arr("cloud_cover_mid"), high = arr("cloud_cover_high"),
            rain = arr("precipitation")
        )
    }

    suspend fun loadProfile(p: Plant): ProfileData = withContext(Dispatchers.IO) {
        val key = p.lat.toString() + "/" + p.lon
        synchronized(profileCache) { profileCache[key] }?.let { if (System.currentTimeMillis() - it.first < 30L * 60 * 1000) return@withContext it.second }
        val d = parseProfile(Api.profileJson(p))
        synchronized(profileCache) { profileCache[key] = System.currentTimeMillis() to d }
        d
    }

    /** Tagessummen der Einstrahlung (Wh/m²) je Datum: Referenzlauf und Ensemble-Mitglieder desselben Modells. */
    class EnsRaw(val det: Map<String, Double>, val members: List<Map<String, Double>>)

    suspend fun loadEns(p: Plant): EnsRaw = withContext(Dispatchers.IO) {
        fun sums(t: org.json.JSONArray, a: org.json.JSONArray): Map<String, Double> {
            val m = HashMap<String, Double>()
            for (i in 0 until minOf(t.length(), a.length())) if (!a.isNull(i)) {
                val d = t.getString(i).substring(0, 10)
                m[d] = (m[d] ?: 0.0) + a.getDouble(i)
            }
            return m
        }
        val base = "latitude=${p.lat}&longitude=${p.lon}&hourly=shortwave_radiation&models=icon_seamless&forecast_days=7&timezone=auto"
        val dh = JSONObject(Api.get("https://api.open-meteo.com/v1/forecast?$base", false)).getJSONObject("hourly")
        val det = sums(dh.getJSONArray("time"), dh.getJSONArray("shortwave_radiation"))
        val eh = JSONObject(Api.get("https://ensemble-api.open-meteo.com/v1/ensemble?$base", false)).getJSONObject("hourly")
        val et = eh.getJSONArray("time")
        val members = ArrayList<Map<String, Double>>()
        val it = eh.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k.startsWith("shortwave_radiation")) members.add(sums(et, eh.getJSONArray(k)))
        }
        EnsRaw(det, members)
    }

    val COMPARE_MODELS = listOf("icon_seamless" to "ICON", "ecmwf_ifs025" to "ECMWF", "gfs_seamless" to "GFS", "meteofrance_seamless" to "Arpège")

    /** Tagessummen der Einstrahlung je Modell: Modell-Id -> Datum -> Wh/m². */
    suspend fun loadModels(p: Plant): Map<String, Map<String, Double>> = withContext(Dispatchers.IO) {
        val ids = COMPARE_MODELS.joinToString(",") { it.first }
        val h = JSONObject(
            Api.get("https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}&hourly=shortwave_radiation,sunshine_duration,cloud_cover,temperature_2m,precipitation,snowfall,weather_code,wind_gusts_10m,uv_index&models=$ids&forecast_days=7&timezone=auto", false)
        ).getJSONObject("hourly")
        val t = h.getJSONArray("time")
        val out = HashMap<String, Map<String, Double>>()
        for ((id, _) in COMPARE_MODELS) {
            val a = h.optJSONArray("shortwave_radiation_$id") ?: continue
            val m = HashMap<String, Double>()
            for (i in 0 until minOf(t.length(), a.length())) if (!a.isNull(i)) {
                val d = t.getString(i).substring(0, 10)
                m[d] = (m[d] ?: 0.0) + a.getDouble(i)
            }
            out[id] = m
            for ((suffix, key) in listOf("cloud" to "cloud_cover", "temp" to "temperature_2m", "rain" to "precipitation", "snow" to "snowfall", "code" to "weather_code", "gust" to "wind_gusts_10m", "uv" to "uv_index")) {
                val ha = h.optJSONArray(key + "_" + id) ?: continue
                val hm = HashMap<String, Double>()
                for (i in 0 until minOf(t.length(), ha.length())) if (!ha.isNull(i)) hm[t.getString(i)] = ha.getDouble(i)
                out["$id#$suffix"] = hm
            }
            val sa = h.optJSONArray("sunshine_duration_$id")
            if (sa != null) {
                val sm = HashMap<String, Double>()
                for (i in 0 until minOf(t.length(), sa.length())) if (!sa.isNull(i)) {
                    val d = t.getString(i).substring(0, 10)
                    sm[d] = (sm[d] ?: 0.0) + sa.getDouble(i) / 3600.0
                }
                out["$id#sun"] = sm
            }
        }
        out
    }


    /** Installierte Leistung in GW (Energy-Charts, monatlich). Bei Fehler grobe Richtwerte, damit die Auslastung trotzdem erscheint. */
    class Capacity(val windGw: Double, val solarGw: Double, val estimated: Boolean, val solarBy: Map<Int, Double> = emptyMap(), val battGw: Double? = null, val battGwh: Double? = null)

    private var capCache: Pair<Long, Capacity>? = null

    suspend fun loadCapacity(): Capacity = withContext(Dispatchers.IO) {
        capCache?.let { if (System.currentTimeMillis() - it.first < 12L * 3600 * 1000) return@withContext it.second }
        val fallback = Capacity(84.0, 134.0, true)
        try {
            val txt = ecGet("https://api.energy-charts.info/installed_power?country=de&time_step=monthly&installation_decommission=false")
            val arr = JSONObject(txt).getJSONArray("production_types")
            var wind = 0.0
            var solar = 0.0
            var solarNet = 0.0
            var solarData: org.json.JSONArray? = null
            var battGw: Double? = null
            var battGwh: Double? = null
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val nm = o.optString("name").lowercase()
                val d = o.optJSONArray("data") ?: continue
                var last: Double? = null
                for (k in d.length() - 1 downTo 0) { if (!d.isNull(k)) { last = d.getDouble(k); break } }
                val v = last ?: continue
                when {
                    nm.contains("battery") && nm.contains("power") -> battGw = v
                    nm.contains("battery") && nm.contains("capacity") -> battGwh = v
                    nm.contains("wind") && (nm.contains("onshore") || nm.contains("offshore")) -> wind += v
                    nm.contains("solar") && (nm.contains("gross") || nm.contains("brutto")) -> { solar = v; solarData = d }
                    nm.contains("solar") && solarNet == 0.0 -> { solarNet = v; if (solarData == null) solarData = d }
                }
            }
            if (solar <= 0.0) solar = solarNet
            if (wind < 20.0 || solar < 20.0) return@withContext fallback
            // Verlauf der installierten Solarleistung je Monat (für den Vergleich mit früheren Jahren)
            val by = HashMap<Int, Double>()
            try {
                val times = JSONObject(txt).optJSONArray("time")
                val sd = solarData
                if (times != null && sd != null) for (k in 0 until minOf(times.length(), sd.length())) {
                    if (sd.isNull(k)) continue
                    val ts = times.optString(k)
                    val m = Regex("(\\d{1,2})\\.(\\d{4})").find(ts)
                    val key = if (m != null) m.groupValues[2].toInt() * 100 + m.groupValues[1].toInt() else ts.toLongOrNull()?.let {
                        val z = java.time.Instant.ofEpochSecond(it).atZone(berlin); z.year * 100 + z.monthValue
                    }
                    if (key != null) by[key] = sd.getDouble(k)
                }
            } catch (e: Exception) {
            }
            val c = Capacity(wind, solar, false, by, battGw, battGwh)
            capCache = System.currentTimeMillis() to c
            c
        } catch (e: Exception) {
            fallback
        }
    }


    /** Bester Solarwert je Uhrzeit (UTC, 15-Minuten-Raster) um dieses Datum in den letzten drei Jahren, auf die heutige installierte Leistung hochgerechnet (GW). */
    class SolarOpt(val gw: DoubleArray)

    private var optCache: Pair<LocalDate, SolarOpt>? = null

    suspend fun loadSolarOptimum(): SolarOpt? = withContext(Dispatchers.IO) {
        val today = LocalDate.now(berlin)
        optCache?.let { if (it.first == today) return@withContext it.second }
        val cap = loadCapacity()
        val best = DoubleArray(96)
        var got = 0
        for (yb in 1..3) {
            try {
                val center = today.minusYears(yb.toLong())
                val txt = ecGet("https://api.energy-charts.info/public_power?country=de&start=" + center.minusDays(10) + "&end=" + center.plusDays(10))
                val o = JSONObject(txt)
                val ts = o.getJSONArray("unix_seconds")
                val types = o.getJSONArray("production_types")
                var sol: org.json.JSONArray? = null
                for (i in 0 until types.length()) {
                    val p = types.getJSONObject(i)
                    if (p.optString("name").equals("Solar", ignoreCase = true)) { sol = p.optJSONArray("data"); break }
                }
                if (sol == null) continue
                val then = cap.solarBy[center.year * 100 + center.monthValue]
                // Ohne echten Wert der installierten Leistung für diesen Monat wird das Jahr nicht verwendet (keine Schätzung)
                if (then == null || then <= 5.0 || cap.estimated) continue
                val scale = cap.solarGw / then
                var cnt = 0
                for (i in 0 until minOf(ts.length(), sol.length())) {
                    if (sol.isNull(i)) continue
                    val v = sol.getDouble(i) / 1000.0 * scale
                    val slot = ((ts.getLong(i) % 86400L) / 900L).toInt().coerceIn(0, 95)
                    if (v > best[slot]) best[slot] = v
                    cnt++
                }
                if (cnt > 100) got++
            } catch (e: Exception) {
            }
        }
        if (got == 0) return@withContext null
        val sm = DoubleArray(96) { i -> (best[(i + 95) % 96] + best[i] * 2.0 + best[(i + 1) % 96]) / 4.0 }
        val r = SolarOpt(sm)
        optCache = today to r
        r
    }

    class GasStorage(val full: Double, val avg: Double?, val date: String, val delta: Double? = null)

    private var gasCache: Pair<Long, GasStorage>? = null
    private var gasAvgKeep: Double? = null

    /** Füllstand der deutschen Gasspeicher (AGSI+/GIE) und Durchschnitt derselben Tage der letzten 5 Jahre. Ohne Schlüssel null. */
    suspend fun loadGas(): GasStorage? = withContext(Dispatchers.IO) {
        val key = BuildConfig.AGSI_KEY.trim()
        if (key.isBlank()) return@withContext null
        // Ohne Vergleichswert (5-Jahres-Mittel) nur kurz merken, damit der nächste Aufruf es erneut versucht
        gasCache?.let { if (System.currentTimeMillis() - it.first < (if (it.second.avg != null) 6L * 3600 * 1000 else 5L * 60 * 1000)) return@withContext it.second }
        fun fetch(from: LocalDate, to: LocalDate): org.json.JSONArray? {
            val c = java.net.URL("https://agsi.gie.eu/api?country=de&from=$from&to=$to&size=20").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.setRequestProperty("x-key", key)
            c.setRequestProperty("User-Agent", "Solarprognose-Android/" + BuildConfig.VERSION_NAME)
            try {
                if (c.responseCode !in 200..299) return null
                return JSONObject(c.inputStream.bufferedReader().use { it.readText() }).optJSONArray("data")
            } finally {
                c.disconnect()
            }
        }
        val today = LocalDate.now(berlin)
        val cur = fetch(today.minusDays(5), today) ?: return@withContext null
        var best: LocalDate? = null
        var full = 0.0
        for (i in 0 until cur.length()) {
            val o = cur.getJSONObject(i)
            val dt = LocalDate.parse(o.getString("gasDayStart"))
            val f = o.optString("full").toDoubleOrNull() ?: continue
            if (best == null || dt.isAfter(best)) { best = dt; full = f }
        }
        val bd = best ?: return@withContext null
        // Veränderung zum Vortag in Prozentpunkten: Wert des Vortags aus denselben Daten, sonst das Trend-Feld von AGSI+
        var delta: Double? = null
        for (i in 0 until cur.length()) {
            val o = cur.getJSONObject(i)
            if (LocalDate.parse(o.getString("gasDayStart")) == bd.minusDays(1)) delta = o.optString("full").toDoubleOrNull()?.let { full - it }
        }
        if (delta == null) for (i in 0 until cur.length()) {
            val o = cur.getJSONObject(i)
            if (LocalDate.parse(o.getString("gasDayStart")) == bd) delta = o.optString("trend").toDoubleOrNull()
        }
        val past = ArrayList<Double>()
        for (n in 1..5) {
            try {
                val dd = bd.minusYears(n.toLong())
                // AGSI+ begrenzt die Abfragen: bei Fehlschlag kurz warten und noch zweimal versuchen
                var arr: org.json.JSONArray? = null
                for (t in 0..2) {
                    arr = try { fetch(dd, dd) } catch (e: Exception) { null }
                    if (arr != null) break
                    Thread.sleep(1500L * (t + 1))
                }
                val v = arr?.optJSONObject(0)?.optString("full")?.toDoubleOrNull()
                if (v != null) past.add(v)
            } catch (e: Exception) {
            }
        }
        // Fehlte diesmal der Vergleich, den zuletzt bekannten Mittelwert weiterverwenden (er ändert sich nur langsam)
        val avg = if (past.size >= 3) past.average() else gasAvgKeep
        if (past.size >= 3) gasAvgKeep = avg
        val g = GasStorage(full, avg, bd.toString(), delta)
        gasCache = System.currentTimeMillis() to g
        g
    }

    class ObsCloud(val pct: Double, val station: String?, val km: Double? = null)

    /** Beobachtete Bewölkung (DWD über Bright Sky), auch nachts verfügbar. */
    suspend fun loadObsCloud(p: Plant): ObsCloud? = withContext(Dispatchers.IO) {
        val q = if (p.obsStation.isNotBlank()) "dwd_station_id=${p.obsStation}" else "lat=${p.lat}&lon=${p.lon}"
        val o = JSONObject(Api.get("https://api.brightsky.dev/current_weather?$q", false))
        val w = o.optJSONObject("weather") ?: return@withContext null
        if (w.isNull("cloud_cover")) return@withContext null
        // Die Station, die die Bewölkung liefert (kann eine Ersatzstation sein), samt Entfernung
        val srcs = o.optJSONArray("sources")
        val cid = w.optJSONObject("fallback_source_ids")?.optInt("cloud_cover", -1)?.takeIf { it >= 0 } ?: w.optInt("source_id", -1)
        var src: JSONObject? = null
        if (srcs != null) for (i in 0 until srcs.length()) if (srcs.optJSONObject(i)?.optInt("id", -2) == cid) src = srcs.optJSONObject(i)
        if (src == null) src = srcs?.optJSONObject(0)
        val name = src?.optString("station_name")?.takeIf { it.isNotBlank() }
        // Entfernung: von Bright Sky, sonst aus den Koordinaten der Station (bei fest gewählter Station liefert Bright Sky keine)
        val km = src?.takeIf { it.has("distance") && !it.isNull("distance") }?.optDouble("distance")?.div(1000.0)
            ?: src?.takeIf { it.has("lat") && it.has("lon") && !it.isNull("lat") && !it.isNull("lon") }?.let { distKm(p.lat, p.lon, it.getDouble("lat"), it.getDouble("lon")) }
        ObsCloud(w.getDouble("cloud_cover"), name, km)
    }

    private fun distKm(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = 6371.0
        val dLa = Math.toRadians(la2 - la1)
        val dLo = Math.toRadians(lo2 - lo1)
        val a = Math.sin(dLa / 2) * Math.sin(dLa / 2) + Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2)) * Math.sin(dLo / 2) * Math.sin(dLo / 2)
        return 2 * r * Math.asin(Math.sqrt(a))
    }

    class ObsStation(val id: String, val name: String, val km: Double)

    /** DWD-Stationen mit aktuellen Beobachtungen im Umkreis (Bright Sky), nächste zuerst. */
    suspend fun loadObsStations(p: Plant): List<ObsStation> = withContext(Dispatchers.IO) {
        val o = JSONObject(Api.get("https://api.brightsky.dev/sources?lat=${p.lat}&lon=${p.lon}&max_dist=80000", false))
        val a = o.optJSONArray("sources") ?: return@withContext emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<ObsStation>()
        for (i in 0 until a.length()) {
            val s = a.optJSONObject(i) ?: continue
            if (s.optString("observation_type") != "current") continue
            val id = s.optString("dwd_station_id").takeIf { it.isNotBlank() && it != "null" } ?: continue
            if (!seen.add(id)) continue
            val km = if (s.has("distance") && !s.isNull("distance")) s.optDouble("distance") / 1000.0
            else if (s.has("lat") && s.has("lon") && !s.isNull("lat") && !s.isNull("lon")) distKm(p.lat, p.lon, s.getDouble("lat"), s.getDouble("lon")) else continue
            out.add(ObsStation(id, s.optString("station_name", id), km))
        }
        out.sortedBy { it.km }.take(15)
    }

    /** Gemessene Einstrahlung (Satellit, auf die Modulfläche gerechnet) für heute: Zeit "yyyy-MM-ddTHH:mm" -> W/m². */
    suspend fun loadSatGti(p: Plant): Map<String, Double> = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val o = JSONObject(
            Api.get(
                "https://satellite-api.open-meteo.com/v1/archive?latitude=${p.lat}&longitude=${p.lon}&tilt=${p.tilt}&azimuth=${p.az}" +
                    "&hourly=global_tilted_irradiance&models=satellite_radiation_seamless&start_date=${today.minusDays(2)}&end_date=$today&timezone=auto", false
            )
        )
        val h = o.getJSONObject("hourly")
        val t = h.getJSONArray("time")
        val g = h.getJSONArray("global_tilted_irradiance")
        val m = HashMap<String, Double>()
        for (i in 0 until minOf(t.length(), g.length())) if (!g.isNull(i)) m[t.getString(i)] = g.getDouble(i)
        m
    }

    private val ytdCache = HashMap<String, Pair<Long, YtdData>>()

    /** Dieses Jahr bisher je Monat: Archiv (bis etwa vor 5 Tagen), die letzten Tage aus der Prognose-Schnittstelle (past_days). */
    suspend fun loadYtd(p: Plant): YtdData = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val key = yearSig(p) + "/" + today
        synchronized(ytdCache) { ytdCache[key] }?.let { if (System.currentTimeMillis() - it.first < 3L * 3600 * 1000) return@withContext it.second }
        val sums = DoubleArray(12)
        var last = ""
        fun add(json: String, after: String, nowKey: String?) {
            val h = JSONObject(json).getJSONObject("hourly")
            val time = h.getJSONArray("time")
            val gti = h.getJSONArray("global_tilted_irradiance")
            val tmp = h.getJSONArray("temperature_2m")
            for (i in 0 until time.length()) {
                if (gti.isNull(i)) continue
                val ts = time.getString(i)
                val d = ts.substring(0, 10)
                if (d <= after || !d.startsWith(today.year.toString())) continue
                if (nowKey != null && ts.substring(0, 13) > nowKey) continue
                val g = gti.getDouble(i).coerceAtLeast(0.0)
                val t = if (tmp.isNull(i)) 10.0 else tmp.getDouble(i)
                val w = whPerKwp(p, g, t, d, ts.substring(11, 13).toInt())
                sums[ts.substring(5, 7).toInt() - 1] += w
                if (d > last) last = d
            }
        }
        if (today.dayOfYear > 1) {
            val json = Api.get(
                "https://archive-api.open-meteo.com/v1/archive?latitude=${p.lat}&longitude=${p.lon}&tilt=${p.tilt}&azimuth=${p.az}" +
                    "&start_date=${today.year}-01-01&end_date=${today.minusDays(1)}&hourly=global_tilted_irradiance,temperature_2m&timezone=auto", false
            )
            add(json, "", null)
        }
        if (last < today.toString()) {
            val json = Api.get(
                "https://api.open-meteo.com/v1/forecast?latitude=${p.lat}&longitude=${p.lon}&tilt=${p.tilt}&azimuth=${p.az}" +
                    "&hourly=global_tilted_irradiance,temperature_2m&past_days=10&forecast_days=1&timezone=auto", false
            )
            val z = try { java.time.ZoneId.of(JSONObject(json).optString("timezone", "Europe/Berlin")) } catch (e: Exception) { java.time.ZoneId.systemDefault() }
            add(json, last, java.time.LocalDateTime.now(z).toString().substring(0, 13))
        }
        val d = YtdData(sums.map { it / 1000.0 })
        synchronized(ytdCache) { ytdCache[key] = System.currentTimeMillis() to d }
        d
    }
}
