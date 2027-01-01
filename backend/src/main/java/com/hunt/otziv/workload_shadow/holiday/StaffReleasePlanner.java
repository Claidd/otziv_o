package com.hunt.otziv.workload_shadow.holiday;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Plans whole orders. Already scheduled work is a reservation, never a candidate to move. */
final class StaffReleasePlanner {
    private StaffReleasePlanner() {}

    record Window(LocalDate start, LocalDate back) {}
    record Order(long id, long worker, long status, LocalDateTime enteredAt, boolean correction,
                 long minutes, LocalDate reserved) {}
    record Slot(long worker, LocalDate date) {}

    // Only catch up on the first working day. Never postpone an old backlog retrospectively.
    static Window window(LocalDate today, Set<LocalDate> holidays) {
        LocalDate start = today;
        while (holidays.contains(start.minusDays(1))) start = start.minusDays(1);
        LocalDate back = today;
        while (holidays.contains(back)) back = back.plusDays(1);
        return start.equals(back) ? null : new Window(start, back);
    }

    static List<LocalDate> dates(LocalDate back, Set<LocalDate> holidays, int count) {
        List<LocalDate> days = new ArrayList<>();
        for (LocalDate date = back; days.size() < count; date = date.plusDays(1)) {
            if (date.getDayOfWeek() != DayOfWeek.SATURDAY && !holidays.contains(date)) days.add(date);
        }
        return days;
    }

    static Map<Order, LocalDate> plan(List<Order> orders, Map<Slot, Long> baseline,
                                    List<LocalDate> dates, int staff, int extraMinutes) {
        Map<Slot, Long> work = new HashMap<>(baseline);
        Map<Slot, Long> assigned = new HashMap<>();
        Map<LocalDate, Long> team = new HashMap<>();
        baseline.forEach((slot, minutes) -> team.merge(slot.date(), minutes, Long::sum));
        Map<Order, LocalDate> result = new LinkedHashMap<>();
        List<Order> queue = orders.stream().sorted(Comparator
                .comparing((Order o) -> o.reserved() == null)
                .thenComparing(o -> !o.correction())
                .thenComparing(o -> o.enteredAt().toLocalDate())
                .thenComparing(Comparator.comparingLong(Order::minutes).reversed())
                .thenComparing(Order::enteredAt).thenComparingLong(Order::id)).toList();
        for (Order order : queue) {
            LocalDate selected = order.reserved();
            if (selected == null) {
                // Same cost as the January rehearsal. Expand only a busy specialist's horizon.
                long best = Long.MAX_VALUE;
                for (int i = 0; i < dates.size(); i++) {
                    if (i >= 3 && selected != null) break;
                    LocalDate date = dates.get(i);
                    Slot slot = new Slot(order.worker(), date);
                    long used = assigned.getOrDefault(slot, 0L);
                    // A large, indivisible order gets a day of its own.
                    if (used > 0 && used + order.minutes() > extraMinutes) continue;
                    long cost = work.getOrDefault(slot, 0L) * 2 * Math.max(1, staff)
                            + team.getOrDefault(date, 0L);
                    if (cost < best) {
                        selected = date;
                        best = cost;
                    }
                }
                if (selected == null) throw new IllegalStateException("Insufficient staff release horizon");
                result.put(order, selected);
            }
            Slot slot = new Slot(order.worker(), selected);
            work.merge(slot, order.minutes(), Long::sum);
            assigned.merge(slot, order.minutes(), Long::sum);
            team.merge(selected, order.minutes(), Long::sum);
        }
        return result;
    }
}
