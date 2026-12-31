package com.hunt.otziv.review_recovery.service;

import com.hunt.otziv.common.StaffCalendar;
import com.hunt.otziv.r_review.repository.ReviewRepository;
import com.hunt.otziv.review_recovery.model.ReviewRecoveryBatchStatus;
import com.hunt.otziv.review_recovery.model.ReviewRecoveryTaskStatus;
import com.hunt.otziv.review_recovery.repository.ReviewRecoveryTaskRepository;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ReviewRecoveryGateService {

    public static final int RECOVERY_SCHEDULE_STEP_DAYS = 3;

    private final ReviewRepository reviewRepository;
    private final ReviewRecoveryTaskRepository taskRepository;

    @Transactional(readOnly = true)
    public boolean hasActiveRecoveryTasks(Long orderId) {
        if (orderId == null) {
            return false;
        }
        return taskRepository.countByOrderIdAndStatusAndBatchStatus(
                orderId,
                ReviewRecoveryTaskStatus.PLANNED,
                ReviewRecoveryBatchStatus.OPEN
        ) > 0;
    }

    /** One consistent read for a caller's current transaction; never cached between requests. */
    @Transactional(readOnly = true)
    public Set<Long> activeRecoveryOrderIds(Collection<Long> orderIds) {
        List<Long> ids = orderIds == null ? List.of() : orderIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) return Set.of();
        return Set.copyOf(taskRepository.findActiveOrderIds(
                ids, ReviewRecoveryTaskStatus.PLANNED, ReviewRecoveryBatchStatus.OPEN));
    }

    @Transactional(readOnly = true)
    public LocalDate nextScheduledDate(Long orderId) {
        LocalDate today = LocalDate.now();
        if (orderId == null) {
            return StaffCalendar.nextWorkingDate(today.plusDays(RECOVERY_SCHEDULE_STEP_DAYS));
        }
        LocalDate baseDate = maxDate(
                reviewRepository.maxPublishedDateByOrderId(orderId),
                taskRepository.maxScheduledDateByOrderId(orderId, ReviewRecoveryTaskStatus.CANCELLED)
        );
        return StaffCalendar.nextWorkingDate(maxDate(baseDate, today).plusDays(RECOVERY_SCHEDULE_STEP_DAYS));
    }

    private LocalDate maxDate(LocalDate first, LocalDate second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return first.isAfter(second) ? first : second;
    }
}
