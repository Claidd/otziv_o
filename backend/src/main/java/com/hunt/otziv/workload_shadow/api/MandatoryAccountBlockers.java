package com.hunt.otziv.workload_shadow.api;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Today's work items waiting for an active account. Notices use the same classification
 * as the separate blocked count on the specialist's progress bar.
 * Callers pass only worker ids they already resolved; nothing here sends messages or mutates data.
 */
public interface MandatoryAccountBlockers {

    /** The current business zone, shift window and workload observation switch. */
    WorkloadDay currentDay();

    /** Blocked items per worker id at {@code observedAt} (business-zone local time). */
    Map<Long, List<BlockedTask>> blockedTasks(Collection<Long> workerIds, LocalDateTime observedAt);

    record WorkloadDay(ZoneId zone, LocalTime shiftStart, LocalTime shiftEnd, boolean observationEnabled) {
    }

    enum Kind { NAGUL, PUBLISH, BAD, RECOVERY }

    /**
     * {@code recoveryAccountMissing} is true for a recovery task without a login or password: the
     * specialist screen offers «Получить аккаунт» there; every other blocked card offers «смена».
     */
    record BlockedTask(
            long workerId,
            Kind kind,
            Long taskId,
            Long companyId,
            String companyTitle,
            Long orderId,
            boolean recoveryAccountMissing
    ) {
    }
}
