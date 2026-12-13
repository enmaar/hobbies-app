package com.hobbies.tracker.prayer

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * P4-15 (D161): prayer times worked out on the phone, with no network and no library. The standard astronomical method used
 * by common prayer-time apps (approximate sun position from the Julian day: declination and equation of time), for any
 * place and any of the usual published methods. Times come out as UTC instants, so time zones and DST never shift them; the
 * screens show them in the phone's zone.
 *
 * Generic code: which method, which prayers and which place a person uses are their own settings, kept only in the private
 * box (never in this file or anywhere in the repository).
 */
object PrayerTimes {

    /** One published parameter set. [ishaMinutes] replaces [isha] where a method uses a fixed time after Maghrib. */
    data class Method(
        val id: String, val label: String, val fajr: Double, val isha: Double?, val ishaMinutes: Int? = null,
        /** Maghrib as a sun angle below the horizon, or null = minutes after sunset ([maghribMinutes]). */
        val maghrib: Double? = null, val maghribMinutes: Int = 0,
        /** true = midnight is halfway from sunset to dawn; false = halfway from sunset to sunrise. */
        val midnightToDawn: Boolean = false,
    )

    val methods = listOf(
        Method("MWL", "Muslim World League", 18.0, 17.0),
        Method("ISNA", "Islamic Society of North America", 15.0, 15.0),
        Method("Egypt", "Egyptian General Authority of Survey", 19.5, 17.5),
        Method("Makkah", "Umm Al-Qura University, Makkah", 18.5, null, ishaMinutes = 90),
        Method("Karachi", "University of Islamic Sciences, Karachi", 18.0, 18.0),
        Method("Tehran", "Institute of Geophysics, University of Tehran", 17.7, 14.0, maghrib = 4.5, midnightToDawn = true),
        Method("Jafari", "Shia Ithna-Ashari, Leva Institute, Qum", 16.0, 14.0, maghrib = 4.0, midnightToDawn = true),
    )

    fun method(id: String): Method = methods.firstOrNull { it.id == id } ?: methods.first()

    /** How a time is found where the sun never gets low enough for a twilight angle (summer nights far from the equator). */
    enum class HighLat(val label: String) { ANGLE("Angle-based"), MIDDLE("Middle of the night"), SEVENTH("One-seventh of the night") }

    /** The day's times as UTC hours from 00:00 UTC of [date] (can be below 0 or above 24 far from Greenwich). */
    data class Hours(
        val fajr: Double, val sunrise: Double, val dhuhr: Double, val asr: Double,
        val sunset: Double, val maghrib: Double, val isha: Double, val midnight: Double,
    ) {
        fun all() = listOf(fajr, sunrise, dhuhr, asr, sunset, maghrib, isha, midnight)
    }

    /** The times as UTC instants (ms). Null from [day] where the sun doesn't rise or set that day. */
    data class Day(
        val date: LocalDate, val fajr: Long, val sunrise: Long, val dhuhr: Long, val asr: Long,
        val sunset: Long, val maghrib: Long, val isha: Long, val midnight: Long,
    ) {
        fun of(key: String): Long = when (key) {
            "fajr" -> fajr; "sunrise" -> sunrise; "dhuhr" -> dhuhr; "asr" -> asr
            "sunset" -> sunset; "maghrib" -> maghrib; "isha" -> isha; "midnight" -> midnight
            else -> throw IllegalArgumentException("unknown time")
        }
    }

    /**
     * [asrFactor] 1 = shadow equal to the object (most methods), 2 = twice (Hanafi). [offsets]: minutes added per time
     * (to match a local timetable).
     */
    fun day(date: LocalDate, lat: Double, lng: Double, m: Method, asrFactor: Int = 1, highLat: HighLat = HighLat.ANGLE,
            offsets: Map<String, Int> = emptyMap()): Day? {
        val h = hours(date, lat, lng, m, asrFactor, highLat)
        // Polar day or night: no sunrise or sunset, so no times (the screen says so instead of guessing).
        if (h.all().any { it.isNaN() }) return null
        val base = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        fun at(key: String, hrs: Double): Long = base + Math.round(hrs * 3_600_000.0) + (offsets[key] ?: 0) * 60_000L
        return Day(date, at("fajr", h.fajr), at("sunrise", h.sunrise), at("dhuhr", h.dhuhr), at("asr", h.asr),
            at("sunset", h.sunset), at("maghrib", h.maghrib), at("isha", h.isha), at("midnight", h.midnight))
    }

    fun hours(date: LocalDate, lat: Double, lng: Double, m: Method, asrFactor: Int = 1, highLat: HighLat = HighLat.ANGLE): Hours {
        require(lat in -90.0..90.0 && lng in -180.0..180.0) { "place out of range" }
        val jDate = julian(date.year, date.monthValue, date.dayOfMonth) - lng / (15.0 * 24.0)
        // First guess per time (local solar hours), then each time is worked out again at its own moment of the day.
        var t = doubleArrayOf(5.0, 6.0, 12.0, 13.0, 18.0, 18.0, 18.0)
        repeat(2) {
            val p = t.map { it / 24.0 }
            t = doubleArrayOf(
                sunAngleTime(jDate, m.fajr, p[0], lat, ccw = true),
                sunAngleTime(jDate, RISE_SET, p[1], lat, ccw = true),
                midDay(jDate, p[2]),
                asrTime(jDate, asrFactor.toDouble(), p[3], lat),
                sunAngleTime(jDate, RISE_SET, p[4], lat, ccw = false),
                sunAngleTime(jDate, m.maghrib ?: RISE_SET, p[5], lat, ccw = false),
                sunAngleTime(jDate, m.isha ?: RISE_SET, p[6], lat, ccw = false),
            )
        }
        var (fajr, sunrise, dhuhr, asr, sunset, maghrib, isha) = t.toList().let { L -> Seven(L[0], L[1], L[2], L[3], L[4], L[5], L[6]) }
        // To UTC hours.
        val shift = -lng / 15.0
        fajr += shift; sunrise += shift; dhuhr += shift; asr += shift; sunset += shift; maghrib += shift; isha += shift
        if (m.maghrib == null) maghrib = sunset + m.maghribMinutes / 60.0
        if (m.ishaMinutes != null) isha = maghrib + m.ishaMinutes / 60.0
        // High latitudes: a twilight that never ends (or lasts longer than the method's share of the night) is replaced.
        val night = diff(sunset, sunrise)
        fun portion(angle: Double) = when (highLat) { HighLat.ANGLE -> angle / 60.0; HighLat.MIDDLE -> 0.5; HighLat.SEVENTH -> 1.0 / 7.0 } * night
        if (fajr.isNaN() || diff(fajr, sunrise) > portion(m.fajr)) fajr = sunrise - portion(m.fajr)
        if (m.ishaMinutes == null && (isha.isNaN() || diff(sunset, isha) > portion(m.isha!!))) isha = sunset + portion(m.isha!!)
        if (m.maghrib != null && (maghrib.isNaN() || diff(sunset, maghrib) > portion(m.maghrib))) maghrib = sunset + portion(m.maghrib)
        val midnight = sunset + (if (m.midnightToDawn) diff(sunset, fajr) else diff(sunset, sunrise)) / 2.0
        return Hours(fajr, sunrise, dhuhr, asr, sunset, maghrib, isha, midnight)
    }

    private data class Seven(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double, val g: Double)

    private const val RISE_SET = 0.833

    // ------------------------------------------------------------------ astronomy (degrees and hours)

    private fun julian(year: Int, month: Int, day: Int): Double {
        var y = year; var m = month
        if (m <= 2) { y -= 1; m += 12 }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4.0)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + day + b - 1524.5
    }

    /** Declination (degrees) and equation of time (hours) at Julian day [jd]. */
    private fun sun(jd: Double): Pair<Double, Double> {
        val d = jd - 2451545.0
        val g = fixAngle(357.529 + 0.98560028 * d)
        val q = fixAngle(280.459 + 0.98564736 * d)
        val l = fixAngle(q + 1.915 * dsin(g) + 0.020 * dsin(2 * g))
        val e = 23.439 - 0.00000036 * d
        val ra = darctan2(dcos(e) * dsin(l), dcos(l)) / 15.0
        val eqt = q / 15.0 - fixHour(ra)
        val decl = darcsin(dsin(e) * dsin(l))
        return decl to eqt
    }

    private fun midDay(jDate: Double, portion: Double): Double = fixHour(12 - sun(jDate + portion).second)

    /** When the sun is [angle] degrees below the horizon (before noon if [ccw]). NaN when it never gets there. */
    private fun sunAngleTime(jDate: Double, angle: Double, portion: Double, lat: Double, ccw: Boolean): Double {
        val decl = sun(jDate + portion).first
        val noon = midDay(jDate, portion)
        val x = (-dsin(angle) - dsin(decl) * dsin(lat)) / (dcos(decl) * dcos(lat))
        if (x < -1.0 || x > 1.0) return Double.NaN
        val t = darccos(x) / 15.0
        return noon + if (ccw) -t else t
    }

    private fun asrTime(jDate: Double, factor: Double, portion: Double, lat: Double): Double {
        val decl = sun(jDate + portion).first
        val angle = -darccot(factor + dtan(abs(lat - decl)))
        return sunAngleTime(jDate, angle, portion, lat, ccw = false)
    }

    /** Hours from [a] to [b], going forward through midnight when needed. */
    private fun diff(a: Double, b: Double) = fixHour(b - a)

    private fun fixAngle(a: Double) = fix(a, 360.0)
    private fun fixHour(h: Double) = fix(h, 24.0)
    private fun fix(a: Double, b: Double): Double { val r = a - b * floor(a / b); return if (r < 0) r + b else r }
    private fun dsin(d: Double) = sin(Math.toRadians(d))
    private fun dcos(d: Double) = cos(Math.toRadians(d))
    private fun dtan(d: Double) = tan(Math.toRadians(d))
    private fun darcsin(x: Double) = Math.toDegrees(asin(x))
    private fun darccos(x: Double) = Math.toDegrees(acos(x))
    private fun darctan2(y: Double, x: Double) = Math.toDegrees(atan2(y, x))
    private fun darccot(x: Double) = Math.toDegrees(atan(1 / x))
}
