package com.hunt.otziv.worker_performance.service;

import com.hunt.otziv.common.StaffCalendar;
import com.hunt.otziv.config.settings.service.AppSettingService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** One read per worker batch. Never classify a carry-over again on each refresh. */
final class StaffTaskDeadlines {
    private static final LocalTime END_OF_DAY = LocalTime.of(23, 59, 59, 999_999_000);
    private record Task(long worker, String type, long item) {}
    private record Key(Task task, LocalDate day) {}
    private record Decision(boolean late, LocalDateTime lastSeen) {}
    record Timing(LocalDateTime due, boolean deferred) {}

    private final AppSettingService settings;
    private final LocalDate day;
    private final boolean observing;
    private final LocalTime cutoff;
    private final LocalTime orderDeadline;
    private final Map<Key, List<Decision>> decisions = new HashMap<>();
    private final Map<Task, LocalDateTime> lateReleases = new HashMap<>();
    private final Map<LocalDate, String> extensions = new HashMap<>();

    StaffTaskDeadlines(AppSettingService settings, LocalDate day) {
        this.settings = settings;
        this.day = day;
        observing = settings.getBoolean("workload.shadow.observation-enabled", true);
        int hour = settings.getInt(AppSettingService.WORKER_PROGRESS_LATE_TASK_HOUR, 22);
        LocalTime configured = LocalTime.of(Math.clamp(hour, 0, 23), 0);
        String shiftEnd = observing ? settings.getString("workload.shadow.shift-end", "") : "";
        cutoff = shiftEnd == null || shiftEnd.isBlank() ? configured : LocalTime.parse(shiftEnd);
        orderDeadline = LocalTime.of(Math.clamp(settings.getInt(
                AppSettingService.WORKER_PROGRESS_LATE_TASK_DEADLINE_HOUR, 12), 0, 23), 0);
    }

    void readDecisions(NamedParameterJdbcTemplate jdbc, List<Long> workers) {
        if (!observing || StaffCalendar.isDayOff(day)) return;
        // A decision is retained after its card disappears. The active flag only describes
        // the latest observation. It cannot be used when checking a completed task.
        jdbc.query("""
                SELECT progress_date, worker_id, section_code, batch_key, cohort_key, decision_code,
                       source_available_at, last_seen_at
                FROM workload_shadow_late_batches
                WHERE progress_date IN (:today, :previous) AND worker_id IN (:workers)
                """, new MapSqlParameterSource("workers", workers)
                .addValue("today", day).addValue("previous", StaffCalendar.workingDaysBefore(day, 1)),
                row -> {
                    record(row.getLong("worker_id"), row.getObject("progress_date", LocalDate.class),
                            row.getString("section_code"), row.getString("batch_key"),
                            row.getString("cohort_key"), row.getString("decision_code"),
                            row.getObject("source_available_at", LocalDateTime.class),
                            row.getObject("last_seen_at", LocalDateTime.class));
                });
    }

    void record(long worker, LocalDate date, String section, String batch, String cohort,
                String code, LocalDateTime source, LocalDateTime seen) {
        String type = switch (section) {
            case "NEW", "CORRECTION" -> "order";
            case "PUBLISH" -> "review_publish";
            case "NAGUL" -> "review_nagul";
            case "BAD" -> "bad_task";
            case "RECOVERY" -> "recovery_task";
            default -> null;
        };
        // NEW:<review id> is counted per review in SHADOW and per order in discipline.
        String identity = "NEW".equals(section) ? cohort : batch;
        if (type == null || identity == null || !identity.startsWith(section + ":")) return;
        int begin = section.length() + 1;
        int end = identity.indexOf(':', begin);
        long id;
        try {
            id = Long.parseLong(identity, begin, end < 0 ? identity.length() : end, 10);
        } catch (NumberFormatException unrecognizedLegacyKey) {
            return;
        }
        Task task = new Task(worker, type, id);
        // A previously seen card may genuinely reopen. An old availability time or
        // a later observation of a carry-over cannot restart a missed deadline.
        if ("LATE".equals(code) && source != null && source.toLocalDate().equals(date)) {
            lateReleases.merge(task, source, (left, right) -> left.isAfter(right) ? left : right);
        }
        decisions.computeIfAbsent(new Key(task, date), ignored -> new ArrayList<>())
                .add(new Decision("LATE".equals(code), seen));
    }

    Timing timing(long worker, String type, long item, LocalDateTime opened, LocalDateTime added) {
        return timing(worker, type, item, opened, added, null);
    }

    Timing timing(long worker, String type, long item, LocalDateTime opened, LocalDateTime added,
                  LocalDateTime completedAt) {
        Task task = new Task(worker, type, item);
        LocalDateTime release = lateReleases.get(task);
        if (release != null && (completedAt == null || !release.isAfter(completedAt))
                && (added == null || release.isAfter(added))) {
            added = release;
        }
        LocalDateTime start = opened == null || added != null && added.isAfter(opened) ? added : opened;
        if (start == null) return new Timing(null, false);
        // For a walk, opened can be a future publication date. Preserve that later deadline.
        boolean walk = "review_nagul".equals(type);
        LocalDateTime arrival = walk && added != null ? added : start;
        if (walk && arrival.toLocalDate().isAfter(day)) {
            // A future publication date can occupy both lifecycle timestamps. The
            // observed walk is still today's work unless its own plan says LATE.
            arrival = day.atStartOfDay();
        }
        LocalDate arrived = arrival.toLocalDate();
        // The progress job may first record a card just after the SHADOW observation.
        // Match the same-day opening, keeping the later observation for the fallback clock.
        LocalDateTime episode = opened != null && opened.toLocalDate().equals(arrived) && opened.isBefore(arrival)
                ? opened : arrival;
        boolean late = late(new Key(task, arrived), episode, arrival);
        LocalDate dueDate = start.toLocalDate();
        LocalTime time = END_OF_DAY;
        if (late && !dueDate.isAfter(arrived)) {
            dueDate = arrived.plusDays(1);
            if ("order".equals(type)) time = orderDeadline;
        }
        String extension = extensions.computeIfAbsent(dueDate,
                date -> settings.getString("worker.progress.deadline-extension." + date, ""));
        LocalDateTime adjusted = StaffDailyProgressService.incidentAdjustedDeadline(
                dueDate.atTime(time), extension);
        LocalDateTime due = StaffCalendar.nextWorkingDate(adjusted.toLocalDate()).atTime(adjusted.toLocalTime());
        return new Timing(due, observing && late && arrived.equals(day));
    }

    private boolean late(Key key, LocalDateTime episode, LocalDateTime arrival) {
        if (StaffCalendar.isDayOff(key.day())) return false;
        boolean matched = false;
        for (Decision decision : decisions.getOrDefault(key, List.of())) {
            // A new assignment or return from client wait starts a different episode.
            if (decision.lastSeen().isBefore(episode)) continue;
            // Even one mandatory card (including PARTIAL_COMPLETION) keeps the order in the goal.
            if (!decision.late()) return false;
            matched = true;
        }
        // The last arrival of the day may precede the next observation.
        return matched || !arrival.toLocalTime().isBefore(cutoff);
    }
}
