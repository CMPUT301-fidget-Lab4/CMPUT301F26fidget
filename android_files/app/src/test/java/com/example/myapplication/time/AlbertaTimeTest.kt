package com.example.myapplication.time

import com.example.myapplication.core.datetime.AlbertaTime
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Verifies the fixed UTC−06:00 offset used by [AlbertaTime] for app decisions.
 *
 * Date-boundary, DST-transition, and round-trip cases protect this application convention.
 */
class AlbertaTimeTest {

    /** The zone should be exactly UTC-06:00. */
    @Test
    fun zoneIsMinusSixHours() {
        assertEquals(ZoneOffset.ofHours(-6), AlbertaTime.zone)
        assertEquals(-6 * 60 * 60, AlbertaTime.zone.totalSeconds)
        assertEquals("-06:00", AlbertaTime.zone.id)
    }

    /** Midnight UTC maps to 18:00 the previous day at the app offset. */
    @Test
    fun midnightUtcIsSixPmThePreviousDay() {
        val time = LocalDateTime.ofInstant(Instant.parse("2026-11-12T00:00:00Z"), AlbertaTime.zone)

        assertEquals(LocalDateTime.of(2026, 11, 11, 18, 0), time)
    }

    /** 06:00 UTC is midnight at the app offset. */
    @Test
    fun sixAmUtcIsMidnightInAlberta() {
        val time = LocalDateTime.ofInstant(Instant.parse("2026-11-12T06:00:00Z"), AlbertaTime.zone)

        assertEquals(LocalDateTime.of(2026, 11, 12, 0, 0), time)
    }

    /** One minute before that is still the previous day. */
    @Test
    fun oneMinuteBeforeMidnightStaysOnThePreviousDay() {
        val time = LocalDateTime.ofInstant(Instant.parse("2026-11-12T05:59:00Z"), AlbertaTime.zone)

        assertEquals(LocalDateTime.of(2026, 11, 11, 23, 59), time)
    }

    /** The app’s fixed offset advances normally across Alberta’s November clock-change date. */
    @Test
    fun novemberDoesNotFallBackAnHour() {
        val before = LocalDateTime.ofInstant(Instant.parse("2026-11-01T07:30:00Z"), AlbertaTime.zone)
        val after = LocalDateTime.ofInstant(Instant.parse("2026-11-01T08:30:00Z"), AlbertaTime.zone)

        assertEquals(LocalDateTime.of(2026, 11, 1, 1, 30), before)
        assertEquals(LocalDateTime.of(2026, 11, 1, 2, 30), after)
    }

    /** The app’s fixed offset includes the hour skipped by local daylight saving time in March. */
    @Test
    fun marchDoesNotSpringForwardAnHour() {
        val before = LocalDateTime.ofInstant(Instant.parse("2027-03-14T08:30:00Z"), AlbertaTime.zone)
        val after = LocalDateTime.ofInstant(Instant.parse("2027-03-14T09:30:00Z"), AlbertaTime.zone)

        assertEquals(LocalDateTime.of(2027, 3, 14, 2, 30), before)
        assertEquals(LocalDateTime.of(2027, 3, 14, 3, 30), after)
    }

    /** Winter and summer dates use the same offset. */
    @Test
    fun summerAndWinterUseTheSameOffset() {
        val winter = Instant.parse("2027-01-15T12:00:00Z").atZone(AlbertaTime.zone)
        val summer = Instant.parse("2027-07-15T12:00:00Z").atZone(AlbertaTime.zone)

        assertEquals(ZoneOffset.ofHours(-6), winter.offset)
        assertEquals(ZoneOffset.ofHours(-6), summer.offset)
        assertEquals(6, winter.hour)
        assertEquals(6, summer.hour)
    }

    /** Every month of 2027 has the same offset. */
    @Test
    fun offsetNeverChangesDuringTheYear() {
        for (month in 1..12) {
            val instant = LocalDateTime.of(2027, month, 15, 12, 0).toInstant(ZoneOffset.UTC)

            assertEquals(ZoneOffset.ofHours(-6), instant.atZone(AlbertaTime.zone).offset)
        }
    }

    /** Turning a local time into an instant and back gives the same local time. */
    @Test
    fun convertingToInstantAndBackKeepsTheLocalTime() {
        val local = LocalDateTime.of(2027, 6, 30, 14, 45)

        val instant = local.atZone(AlbertaTime.zone).toInstant()
        val backAgain = LocalDateTime.ofInstant(instant, AlbertaTime.zone)

        assertEquals(local, backAgain)
    }

    /** A local timestamp at the app offset converts to the expected UTC instant. */
    @Test
    fun localTimeConvertsToTheCorrectUtcInstant() {
        val local = LocalDateTime.of(2026, 11, 11, 18, 0)

        assertEquals(Instant.parse("2026-11-12T00:00:00Z"), local.atZone(AlbertaTime.zone).toInstant())
    }

    /** A fixed clock at the app offset gives a deterministic local date and time. */
    @Test
    fun nowUsesTheAlbertaOffsetWithAFixedClock() {
        val clock = Clock.fixed(Instant.parse("2027-02-03T03:15:00Z"), AlbertaTime.zone)

        assertEquals(LocalDateTime.of(2027, 2, 2, 21, 15), LocalDateTime.now(clock))
    }
}