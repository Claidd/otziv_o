package com.hunt.otziv.workload_shadow.holiday;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.hibernate.annotations.Immutable;

/** A plan belongs to one assignment and status episode, never to the lifetime of the order. */
@Entity
@Immutable
@Table(name = "staff_order_releases")
public class StaffOrderRelease {
    @Id @Column(name = "order_id") private Long orderId;
    @Column(name = "worker_id") private Long workerId;
    @Column(name = "status_id") private Long statusId;
    @Column(name = "entered_at") private LocalDateTime enteredAt;
    @Column(name = "available_from") private LocalDate availableFrom;

    // The enclosing JPQL must use "o". A waiting client's order stays visible.
    private static final String AVAILABLE = """
             AND NOT EXISTS (SELECT 1 FROM StaffOrderRelease plan
                 WHERE plan.orderId = o.id AND plan.workerId = o.worker.id
                   AND plan.statusId = o.status.id AND plan.enteredAt = o.statusChangedAt
                   AND o.waitingForClient = false AND plan.availableFrom >
            """;
    public static final String BY_CUTOFF = AVAILABLE + " :cutoff) ";
    public static final String TODAY = AVAILABLE + " CURRENT_DATE) ";

    public static final String BOARD_FILTER = "staffRelease";
    public static final String VISIBLE = """
            NOT EXISTS (SELECT 1 FROM staff_order_releases rel
             WHERE rel.order_id = {alias}.order_id AND rel.worker_id = {alias}.order_worker
               AND rel.status_id = {alias}.order_status AND rel.entered_at = {alias}.order_status_changed_at
               AND {alias}.order_waiting_for_client = FALSE AND rel.available_from > :staffDate)
            """;
}
