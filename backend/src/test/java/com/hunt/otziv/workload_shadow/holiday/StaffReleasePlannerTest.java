package com.hunt.otziv.workload_shadow.holiday;

import com.hunt.otziv.workload_shadow.holiday.StaffReleasePlanner.Order;
import com.hunt.otziv.workload_shadow.holiday.StaffReleasePlanner.Slot;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StaffReleasePlannerTest {
    private static final LocalDate FIRST = LocalDate.of(2027, 1, 1);
    private static final LocalDate BACK = FIRST.plusDays(6);
    private static final Set<LocalDate> BREAK = FIRST.datesUntil(BACK).collect(Collectors.toSet());
    private static final List<LocalDate> DAYS = StaffReleasePlanner.dates(BACK, BREAK, 5);

    private Order order(int id, long worker, int minutes, boolean correction) {
        return new Order(id, worker, correction ? 2 : 1, FIRST.atTime(11, 0).plusMinutes(id),
                correction, minutes, null);
    }

    @Test void sameWindowAcrossBreakWithOnlyOneCatchupDay() {
        for (LocalDate d : FIRST.datesUntil(BACK.plusDays(1)).toList()) {
            assertEquals(new StaffReleasePlanner.Window(FIRST, BACK), StaffReleasePlanner.window(d, BREAK));
        }
        assertNull(StaffReleasePlanner.window(FIRST, Set.of()));
        assertNull(StaffReleasePlanner.window(BACK.plusDays(1), BREAK));
        assertEquals(List.of(BACK, BACK.plusDays(1), BACK.plusDays(3), BACK.plusDays(4), BACK.plusDays(5)), DAYS);
        assertEquals(List.of(BACK, BACK.plusDays(3)), StaffReleasePlanner.dates(BACK, Set.of(BACK.plusDays(1)), 2));
    }

    @Test void correctionHasPriorityAndEarlierReservationsAndOtherWorkersAreRespected() {
        var correction = order(3, 1, 10, true);
        var first = order(1, 1, 60, false);
        var other = order(2, 2, 20, false);
        var baseline = Map.of(new Slot(1, BACK), 40L, new Slot(2, DAYS.get(1)), 100L);
        var plan = StaffReleasePlanner.plan(List.of(other, first, correction), baseline, DAYS, 2, 60);
        assertEquals(DAYS.get(2), plan.get(correction));
        assertEquals(DAYS.get(1), plan.get(first));
        // For worker 2, Jan 7 and Jan 10 are both free. Jan 10 has less work across the team.
        assertEquals(DAYS.get(2), plan.get(other));
        assertEquals(BACK, StaffReleasePlanner.plan(List.of(other), Map.of(), DAYS, 2, 60).get(other));
        assertEquals(plan, StaffReleasePlanner.plan(List.of(correction, first, other), baseline, DAYS, 2, 60));
    }

    @Test void oneLargeOrderUsesOneSlotAndBusyWorkerExpandsBeyondThreeDays() {
        var orders = IntStream.range(0, 5).mapToObj(i -> order(i, 1, i == 0 ? 75 : 40, false)).toList();
        var plan = StaffReleasePlanner.plan(orders, Map.of(), DAYS, 14, 60);
        assertEquals(orders.size(), plan.size());
        assertEquals(Set.copyOf(DAYS), Set.copyOf(plan.values()));
        assertEquals(BACK, plan.get(orders.getFirst()));
    }

    @Test void reopeningDoesNotRedistributePublishedPlanAndLeavesRoomForLastMinuteArrivals() {
        Order reserved = new Order(10, 1, 1, FIRST.atStartOfDay(), false, 55, BACK);
        Order incoming = order(11, 1, 10, true);
        assertEquals(Map.of(incoming, DAYS.get(1)),
                StaffReleasePlanner.plan(List.of(incoming, reserved), Map.of(), DAYS, 1, 60));
        assertTrue(StaffReleasePlanner.plan(List.of(reserved), Map.of(), DAYS, 1, 60).isEmpty());
    }
}
