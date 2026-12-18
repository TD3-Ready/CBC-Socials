package org.cinemabaptist.kiosk

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime

/** A weekly window when the TVs show the live stream, e.g. Sundays 10:00-11:15. */
data class StreamWindow(val days: Set<DayOfWeek>, val start: LocalTime, val end: LocalTime)

/** One item in the signage/announcement rotation. */
sealed class Slide {
    object Signage : Slide()
    data class Announcement(val id: String, val url: String) : Slide()
}

object Schedule {
    private val DAY_CODES = mapOf(
        "SUN" to DayOfWeek.SUNDAY, "MON" to DayOfWeek.MONDAY, "TUE" to DayOfWeek.TUESDAY,
        "WED" to DayOfWeek.WEDNESDAY, "THU" to DayOfWeek.THURSDAY, "FRI" to DayOfWeek.FRIDAY,
        "SAT" to DayOfWeek.SATURDAY,
    )

    fun parseDay(code: String): DayOfWeek? = DAY_CODES[code.trim().uppercase()]

    /** Parses "10:00" style times; returns null for anything else. */
    fun parseTime(text: String): LocalTime? = try {
        LocalTime.parse(text.trim())
    } catch (_: Exception) {
        null
    }

    /** True when [now] is inside any window: start inclusive, end exclusive. */
    fun isStreamTime(now: ZonedDateTime, windows: List<StreamWindow>): Boolean {
        val t = now.toLocalTime()
        return windows.any { w -> now.dayOfWeek in w.days && !t.isBefore(w.start) && t.isBefore(w.end) }
    }

    /** Signage first, then every announcement in order; the loop then repeats. */
    fun playlist(announcements: List<Slide.Announcement>): List<Slide> = listOf(Slide.Signage) + announcements
}
