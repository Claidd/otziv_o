package com.hunt.otziv.common;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StaffCalendarTest {
    private static final LocalDate FIRST = LocalDate.of(2027, 1, 1);

    @Test
    void noImplicitHolidaysAndNoInvalidDates() {
        assertTrue(StaffCalendar.parse(null).isEmpty());
        assertTrue(StaffCalendar.parse(" ").isEmpty());
        assertThrows(DateTimeParseException.class, () -> StaffCalendar.parse("2027-02-29"));
        assertEquals(FIRST, StaffCalendar.nextWorkingDate(FIRST, StaffCalendar.parse("")));
    }

    @Test
    void excludeOnlyOverlappingTimeFromSla() {
        var off = StaffCalendar.parse("2027-01-02, 2027-01-01,2027-01-01");
        assertEquals(2, off.size());
        assertEquals(FIRST.plusDays(2), StaffCalendar.nextWorkingDate(FIRST, off));
        assertEquals(Duration.ofMinutes(80), StaffCalendar.elapsed(
                FIRST.minusDays(1).atTime(23, 20), FIRST.plusDays(2).atTime(0, 40), off));
        assertEquals(Duration.ZERO, StaffCalendar.elapsed(FIRST.atTime(10, 15), FIRST.plusDays(1).atTime(12, 0), off));
        assertEquals(Duration.ofHours(4), StaffCalendar.elapsed(FIRST.atTime(1, 30), FIRST.plusDays(2).atTime(4, 0), off));
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
        named = "OTZIV_STAFF_DAYS_OFF", matches = "2027-01-01,2027-01-02,2027-01-03,2027-01-04,2027-01-05,2027-01-06")
    void timersAcrossTheBreak() {
        var back = FIRST.plusDays(6);
        assertEquals(FIRST.minusDays(1), StaffCalendar.workingDaysBefore(back, 1));
        assertEquals(FIRST.minusDays(1).atTime(23, 55),
                StaffCalendar.cutoff(back.atTime(0, 5), Duration.ofMinutes(10)));
        assertEquals(back.atTime(0, 0), StaffCalendar.cutoff(back.atTime(0, 10), Duration.ofMinutes(10)));
        assertEquals(back.atTime(11, 0), StaffCalendar.deadline(FIRST.minusDays(1).atTime(23, 0), Duration.ofHours(12)));
        assertEquals(back.atTime(12, 0), StaffCalendar.deadline(FIRST.plusDays(2).atTime(13, 30), Duration.ofHours(12)));
    }
}
