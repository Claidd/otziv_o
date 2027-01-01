package com.hunt.otziv.common;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** Explicit local business dates. Read once at startup, never query the database per task. */
public final class StaffCalendar {
    private static final ZoneId ZONE = ZoneId.of("Asia/Irkutsk");
    private static final Set<LocalDate> DAYS_OFF = parse(System.getenv("OTZIV_STAFF_DAYS_OFF"));

    private StaffCalendar() {}

    static Set<LocalDate> parse(String value) {
        if (value == null || value.isBlank()) return Set.of();
        return Arrays.stream(value.split(",", -1)).map(String::trim)
                .map(LocalDate::parse).collect(Collectors.toUnmodifiableSet());
    }

    public static LocalDate today() {
        return LocalDate.now(ZONE);
    }

    public static Set<LocalDate> daysOff() {
        return DAYS_OFF;
    }

    public static boolean isDayOff(LocalDate date) {
        return date != null && DAYS_OFF.contains(date);
    }

    public static boolean todayOff() {
        return !DAYS_OFF.isEmpty() && isDayOff(LocalDate.now(ZONE));
    }

    public static boolean offAtStorageTime(LocalDateTime timestamp) {
        return timestamp != null && !DAYS_OFF.isEmpty() && isDayOff(timestamp.atZone(ZoneId.systemDefault())
                .withZoneSameInstant(ZONE).toLocalDate());
    }

    public static LocalDate workingDaysBefore(LocalDate date, int days) {
        if (DAYS_OFF.isEmpty() || days <= 0) return date.minusDays(days);
        while (days > 0) {
            date = date.minusDays(1);
            if (!isDayOff(date)) days--;
        }
        return date;
    }

    /** Latest timestamp whose working-time age has reached the requested threshold. */
    public static LocalDateTime cutoff(LocalDateTime now, Duration age) {
        LocalDateTime cutoff = now.minus(age);
        if (DAYS_OFF.isEmpty() || age.isZero()) return cutoff;
        for (LocalDate date = now.toLocalDate().minusDays(1); !date.isBefore(cutoff.toLocalDate());
                date = date.minusDays(1)) {
            if (isDayOff(date)) cutoff = cutoff.minusDays(1);
        }
        return cutoff;
    }

    /** Count real elapsed time outside days off. Preserve the timestamps used as evidence. */
    public static Duration elapsed(LocalDateTime start, LocalDateTime end) {
        return elapsed(start, end, DAYS_OFF);
    }

    static Duration elapsed(LocalDateTime start, LocalDateTime end, Set<LocalDate> days) {
        Duration result = Duration.between(start, end);
        for (LocalDate day : days) {
            LocalDateTime from = day.atStartOfDay(), until = day.plusDays(1).atStartOfDay();
            if (from.isBefore(start)) from = start;
            if (until.isAfter(end)) until = end;
            if (until.isAfter(from)) result = result.minus(Duration.between(from, until));
        }
        return result;
    }

    public static LocalDateTime deadline(LocalDateTime started, Duration duration) {
        LocalDateTime due = started.plus(duration);
        if (DAYS_OFF.isEmpty()) return due;
        // A timer starting on a day off starts at midnight of the first working day.
        if (isDayOff(started.toLocalDate())) {
            started = nextWorkingDate(started.toLocalDate()).atStartOfDay();
            due = started.plus(duration);
        }
        for (LocalDate date = started.toLocalDate(); !date.isAfter(due.toLocalDate()); date = date.plusDays(1)) {
            if (isDayOff(date)) due = due.plusDays(1);
        }
        return due;
    }

    public static LocalDate nextWorkingDate(LocalDate date) {
        return nextWorkingDate(date, DAYS_OFF);
    }

    static LocalDate nextWorkingDate(LocalDate date, Set<LocalDate> days) {
        while (days.contains(date)) date = date.plusDays(1);
        return date;
    }
}
