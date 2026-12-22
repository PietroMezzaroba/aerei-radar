package com.pietro.aereiradar

import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class Aircraft(
    val hex: String,
    val callsign: String?,
    val lat: Double?,
    val lon: Double?,
    val positionAge: Double,
    val altitudeFt: Int?,
    val speedKt: Int?,
    val track: Float?,
    val verticalRate: Int?,
    val squawk: String?,
    val onGround: Boolean,
    val category: String?,
    val seen: Double,
    val messages: Long,
    val rssi: Double,
) {
    val name get() = callsign ?: hex
    val hasPosition get() = lat != null && lon != null
    val emergency get() = when (squawk) {
        "7500" -> "DIROTTAMENTO"
        "7600" -> "RADIO IN AVARIA"
        "7700" -> "EMERGENZA"
        else -> null
    }

    fun distanceKm(me: Position?): Double? =
        if (me == null || lat == null || lon == null) null else distanceKm(me.lat, me.lon, lat, lon)
}

data class Position(val lat: Double, val lon: Double)

data class TrailPoint(val lat: Double, val lon: Double, val band: Int)

data class Snapshot(
    val state: Int,
    val messages: Long,
    val samples: Long,
    val dropped: Long,
    val gain: Double,
    val aircraft: List<Aircraft>,
)

fun parseSnapshot(json: String): Snapshot {
    val o = JSONObject(json)
    val list = o.getJSONArray("aircraft")
    return Snapshot(
        state = o.getInt("state"),
        messages = o.getLong("messages"),
        samples = o.getLong("samples"),
        dropped = o.getLong("dropped"),
        gain = o.getDouble("gain"),
        aircraft = List(list.length()) { i ->
            val a = list.getJSONObject(i)
            fun int(k: String) = if (a.has(k)) a.getInt(k) else null
            fun dbl(k: String) = if (a.has(k)) a.getDouble(k) else null
            fun str(k: String) = if (a.has(k)) a.getString(k) else null
            Aircraft(
                hex = a.getString("hex"),
                callsign = str("callsign"),
                lat = dbl("lat"),
                lon = dbl("lon"),
                positionAge = dbl("posAge") ?: 0.0,
                altitudeFt = int("alt"),
                speedKt = int("gs"),
                track = dbl("track")?.toFloat(),
                verticalRate = int("vrate"),
                squawk = str("squawk"),
                onGround = a.optBoolean("ground"),
                category = str("category"),
                seen = a.getDouble("seen"),
                messages = a.getLong("messages"),
                rssi = a.getDouble("rssi"),
            )
        },
    )
}

fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1)
    val p2 = Math.toRadians(lat2)
    val a = sin((p2 - p1) / 2).let { it * it } +
        cos(p1) * cos(p2) * sin(Math.toRadians(lon2 - lon1) / 2).let { it * it }
    return 2 * 6371.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
}

/** Colour scale for altitude: warm near the ground, cold at cruise level. The whole interface takes its colours from here. */
object AltitudeScale {
    const val STEP_FT = 2000
    const val TOP_FT = 40000
    const val BANDS = TOP_FT / STEP_FT + 1
    const val GROUND = BANDS          // on the ground
    const val UNKNOWN = BANDS + 1     // no altitude received

    /** Evenly spaced from 0 to [TOP_FT]; all light enough to carry black text. */
    val COLORS = listOf(0xFFFF703A, 0xFFFFC41C, 0xFFA8E234, 0xFF26DEB2, 0xFF54B2FF, 0xFFBE9AFF).map { it.toInt() }

    fun band(a: Aircraft): Int = when {
        a.onGround -> GROUND
        a.altitudeFt == null -> UNKNOWN
        else -> (a.altitudeFt / STEP_FT).coerceIn(0, BANDS - 1)
    }

    fun argb(band: Int): Int {
        if (band == GROUND) return 0xFFC79A72.toInt()
        if (band >= UNKNOWN) return 0xFFC4C6CE.toInt()
        val at = band * STEP_FT / TOP_FT.toFloat() * (COLORS.size - 1)
        val i = at.toInt().coerceAtMost(COLORS.size - 2)
        fun mix(shift: Int): Int {
            val a = COLORS[i] shr shift and 0xFF
            val b = COLORS[i + 1] shr shift and 0xFF
            return (a + (b - a) * (at - i)).toInt() shl shift
        }
        return 0xFF shl 24 or mix(16) or mix(8) or mix(0)
    }

    fun css(band: Int) = String.format("#%06X", argb(band) and 0xFFFFFF)
}
