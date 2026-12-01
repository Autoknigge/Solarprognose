package de.autoknigge.solarprognose

import org.json.JSONArray
import org.json.JSONObject

/**
 * Verschattungs-Zeitfenster: an den Wochentagen in [days] (Bit 0 = Montag bis Bit 6 = Sonntag) wird die Einstrahlung
 * zwischen [startMin] und [endMin] (Minuten seit 0 Uhr) um [pct] Prozent gemindert.
 */
data class Shade(val days: Int, val startMin: Int, val endMin: Int, val pct: Int) {
    fun toJson(): JSONObject = JSONObject().put("days", days).put("start", startMin).put("end", endMin).put("pct", pct)

    companion object {
        const val ALL_DAYS = 127
        fun fromJson(o: JSONObject) = Shade(
            o.optInt("days", ALL_DAYS).and(ALL_DAYS),
            o.getInt("start").coerceIn(0, 1439),
            o.getInt("end").coerceIn(1, 1440),
            o.getInt("pct").coerceIn(0, 100)
        )
    }
}

/** Eine PV-Anlage (Dachfläche) mit Standort und Anlagendaten. */
data class Plant(
    val id: String,
    val name: String,
    val place: String,
    val lat: Double,
    val lon: Double,
    val kwp: Double,
    val tilt: Int,
    val az: Int,
    val eff: Int,
    val limitW: Int,
    val shades: List<Shade> = emptyList(),
    /** DWD-Station für die beobachtete Bewölkung (Bright-Sky-Stations-ID); leer = automatisch die nächste mit Bewölkungsdaten. */
    val obsStation: String = "",
    /** Stärke der Bewölkungskorrektur als Exponent (0 = keine Korrektur, 1 = voll); Dämpfung = 1 - Exponent. Standard: 0 = Dämpfung 100 %, das gewählte Wettermodell gilt 1:1. */
    val corrExp: Double = 0.0
) {
    /** Alles, was die Einstrahlungsdaten beim Anbieter beeinflusst. */
    val geoSig: String get() = "$lat,$lon,$tilt,$az"

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("place", place)
        .put("lat", lat)
        .put("lon", lon)
        .put("kwp", kwp)
        .put("tilt", tilt)
        .put("az", az)
        .put("eff", eff)
        .put("limitW", limitW)
        .put("shades", JSONArray().also { a -> shades.forEach { a.put(it.toJson()) } })
        .put("obsStation", obsStation)
        .put("corrExp", corrExp)

    companion object {
        fun fromJson(o: JSONObject) = Plant(
            id = o.getString("id"),
            name = o.getString("name"),
            place = o.optString("place", ""),
            lat = o.getDouble("lat"),
            lon = o.getDouble("lon"),
            kwp = o.getDouble("kwp"),
            tilt = o.getInt("tilt"),
            az = o.getInt("az"),
            eff = o.optInt("eff", 80),
            limitW = o.optInt("limitW", 0),
            shades = o.optJSONArray("shades")?.let { a ->
                (0 until a.length()).mapNotNull { i -> try { Shade.fromJson(a.getJSONObject(i)) } catch (e: Exception) { null } }
            } ?: emptyList(),
            obsStation = o.optString("obsStation", ""),
            corrExp = o.optDouble("corrExp", 0.0).coerceIn(0.0, 1.0)
        )
    }
}

/** Rohdaten vom Wetterdienst, stündlich. Zeiten sind lokale Ortszeit ohne Offset. */
data class Raw(
    val timezone: String,
    val time: List<String>,
    val gti: List<Double>,
    val temp: List<Double>,
    val cloud: List<Double>,
    val precip: List<Double> = emptyList(),
    val snow: List<Double> = emptyList(),
    val code: List<Double> = emptyList(),
    val gust: List<Double> = emptyList(),
    val uv: List<Double> = emptyList(),
    val sunSec: List<Double> = emptyList(),
    val wind: List<Double> = emptyList(),
    val windDir: List<Double> = emptyList()
)

/** Eine Stunde. Der Wert gilt für die Stunde, die zur angegebenen Uhrzeit endet. */
data class Hour(
    val time: String,
    val date: String,
    val hour: Int,
    val gti: Double,
    val temp: Double,
    val cloud: Double,
    val power: Double,
    val precip: Double = 0.0,
    val snowCm: Double = 0.0,
    val code: Int = 0,
    val gust: Double = 0.0,
    val uv: Double = 0.0,
    val sunH: Double = 0.0,
    val wind: Double = -1.0,
    val windDir: Double = 0.0
)

data class Day(
    val date: String,
    val start: Int,
    val end: Int,
    val kwh: Double,
    val peak: Double,
    val peakHour: Int,
    val cloudAvg: Double?,
    val tempAvg: Double,
    val rainMm: Double = 0.0,
    val snowCm: Double = 0.0,
    val thunder: Boolean = false,
    val hail: Boolean = false,
    val gustMax: Double = 0.0,
    val sunH: Double? = null,
    val uvMax: Double = 0.0
)

/** [todayIndex]: Position von heute in [days]. Ohne Rückblick ist das 0, mit 2 Tagen Rückblick 2. */
data class Forecast(val timezone: String, val hours: List<Hour>, val days: List<Day>, val todayIndex: Int = 0)

/** Kurzfassung für Widget und Benachrichtigung. */
data class Summary(
    val name: String,
    val todayKwh: Double,
    val tomorrowKwh: Double?,
    val peakToday: Double,
    val ts: Long
) {
    fun toJson(): String = JSONObject()
        .put("name", name)
        .put("today", todayKwh)
        .put("tomorrow", tomorrowKwh ?: JSONObject.NULL)
        .put("peak", peakToday)
        .put("ts", ts)
        .toString()

    companion object {
        fun fromJson(s: String): Summary? = try {
            val o = JSONObject(s)
            Summary(
                o.getString("name"),
                o.getDouble("today"),
                if (o.isNull("tomorrow")) null else o.getDouble("tomorrow"),
                o.getDouble("peak"),
                o.getLong("ts")
            )
        } catch (e: Exception) {
            null
        }
    }
}

data class GeoPlace(
    val name: String,
    val admin1: String,
    val admin2: String,
    val country: String,
    val lat: Double,
    val lon: Double,
    val post: String = ""
) {
    val label: String
        get() = (if (post.isNotBlank()) "$post " else "") + listOf(name, admin2, admin1, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
}

/** Wolkenprofil: Bewölkung je Druckfläche und Stunde, dazu Höhe der Druckflächen, Regen und die drei Wolkenstockwerke. */
class ProfileData(
    val timezone: String,
    val time: List<String>,
    val levels: List<Int>,
    val cc: List<DoubleArray>,
    val gh: List<DoubleArray>,
    val low: DoubleArray,
    val mid: DoubleArray,
    val high: DoubleArray,
    val rain: DoubleArray
) {
    val hasLevels: Boolean get() = cc.any { r -> r.any { !it.isNaN() } } && gh.any { r -> r.any { !it.isNaN() } }
}

/** Benannte Auswahl mehrerer Anlagen für die Gesamtansicht. */
data class PlantGroup(val id: String, val name: String, val ids: List<String>)
