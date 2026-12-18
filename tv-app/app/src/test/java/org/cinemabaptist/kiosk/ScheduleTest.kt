package org.cinemabaptist.kiosk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTest {
    private val zone = ZoneId.of("America/Chicago")
    private val sundayService = listOf(StreamWindow(setOf(DayOfWeek.SUNDAY), LocalTime.of(10, 0), LocalTime.of(11, 15)))

    // 2026-12-20 is a Sunday.
    private fun at(day: Int, h: Int, m: Int, s: Int = 0) = ZonedDateTime.of(2026, 12, day, h, m, s, 0, zone)

    @Test fun signageBeforeService() = assertFalse(Schedule.isStreamTime(at(20, 9, 59, 59), sundayService))

    @Test fun streamAtTenSharp() = assertTrue(Schedule.isStreamTime(at(20, 10, 0), sundayService))

    @Test fun streamDuringService() = assertTrue(Schedule.isStreamTime(at(20, 11, 14, 59), sundayService))

    @Test fun backToSignageAtEleven15() = assertFalse(Schedule.isStreamTime(at(20, 11, 15), sundayService))

    @Test fun noStreamOnSaturdayAtTen() = assertFalse(Schedule.isStreamTime(at(19, 10, 30), sundayService))

    @Test fun noStreamOnMondayAtTen() = assertFalse(Schedule.isStreamTime(at(21, 10, 30), sundayService))

    @Test fun extraWindowsWork() {
        val withWednesday = sundayService +
            StreamWindow(setOf(DayOfWeek.WEDNESDAY), LocalTime.of(18, 30), LocalTime.of(20, 0))
        assertTrue(Schedule.isStreamTime(at(23, 19, 0), withWednesday))
        assertFalse(Schedule.isStreamTime(at(23, 20, 0), withWednesday))
    }

    @Test fun emptyScheduleNeverStreams() = assertFalse(Schedule.isStreamTime(at(20, 10, 30), emptyList()))

    @Test fun parsesDaysAndTimes() {
        assertEquals(DayOfWeek.SUNDAY, Schedule.parseDay("sun"))
        assertNull(Schedule.parseDay("Sunday"))
        assertEquals(LocalTime.of(10, 0), Schedule.parseTime("10:00"))
        assertNull(Schedule.parseTime("10am"))
    }

    @Test fun playlistStartsWithSignageThenAnnouncementsInOrder() {
        val a = Slide.Announcement("a", "/media/a.png")
        val b = Slide.Announcement("b", "/media/b.png")
        assertEquals(listOf(Slide.Signage, a, b), Schedule.playlist(listOf(a, b)))
        assertEquals(listOf<Slide>(Slide.Signage), Schedule.playlist(emptyList()))
    }

    @Test fun mediaNamesAreSanitised() {
        assertEquals("abc123.png", MediaNames.fromUrl("/media/abc123.png"))
        assertNull(MediaNames.fromUrl("/media/.."))
        assertNull(MediaNames.fromUrl("/media/a b.png"))
    }
}
