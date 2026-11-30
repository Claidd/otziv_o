package com.hunt.otziv.archive.repository;

import com.hunt.otziv.analytics.service.AnalyticsAggregateReadService;
import com.hunt.otziv.archive.dto.ArchiveBatchSummary;
import com.hunt.otziv.archive.dto.ArchiveCandidateCounts;
import com.hunt.otziv.archive.dto.ArchiveLockStatus;
import com.hunt.otziv.archive.dto.ArchiveOrderCandidateItem;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.util.StringUtils;

@Repository
@RequiredArgsConstructor
public class OrderArchiveDryRunRepository {

    private static final List<String> ARCHIVE_METADATA_COLUMNS = List.of(
            "archived_at",
            "archive_reason",
            "archive_batch_id"
    );

    // An exact copy of PaymentLinkArchiveRepository.ARCHIVE_STATE_BLOCKER_SQL (OrderArchiveSelectionMirrorTest
    // compares the two texts). PaymentLinkArchiveService enforces that predicate after the order copy, so a clause
    // missing here rolled the whole nightly batch back instead of keeping one order live. The manual receipt mark
    // (receipt_status) is not a fence since 30.11.2026: it was never kept and had kept every card transfer live.
    private static final String PAYMENT_LINK_STATE_BLOCKER_SQL = """
            (
                pl.status = 'NEEDS_RECONCILIATION'
                OR pl.paper_bank_document_id IS NOT NULL
                OR COALESCE(pl.status, '') NOT IN (
                    'CREATED',
                    'TEST_CONFIRMED',
                    'CONFIRMED',
                    'REJECTED',
                    'CANCELED',
                    'REVERSED',
                    'REFUNDED',
                    'EXPIRED',
                    'FAILED'
                )
                OR pl.bank_init_nonce IS NOT NULL
                OR pl.bank_cancel_nonce IS NOT NULL
                OR pl.bank_cancel_origin_status IS NOT NULL
                OR COALESCE(pl.return_recovery_outcome, '') = 'MANUAL_RECONCILIATION'
                OR NOT (
                    (
                        pl.return_recovery_processed_at IS NULL
                        AND pl.return_recovery_payment_check_id IS NULL
                        AND pl.return_recovery_outcome IS NULL
                        AND pl.return_recovery_resolved_at IS NULL
                        AND pl.return_recovery_resolved_by IS NULL
                        AND pl.return_recovery_resolution_reason IS NULL
                    )
                    OR (
                        pl.return_recovery_processed_at IS NOT NULL
                        AND (
                            (
                                COALESCE(pl.return_recovery_outcome, '') = 'APPLIED'
                                AND pl.return_recovery_payment_check_id IS NOT NULL
                                AND pl.return_recovery_resolved_at IS NULL
                                AND pl.return_recovery_resolved_by IS NULL
                                AND pl.return_recovery_resolution_reason IS NULL
                            )
                            OR (
                                COALESCE(pl.return_recovery_outcome, '') IN (
                                    'STALE_PAYMENT_CYCLE', 'MANUAL_RECONCILIATION'
                                )
                                AND pl.return_recovery_resolved_at IS NULL
                                AND pl.return_recovery_resolved_by IS NULL
                                AND pl.return_recovery_resolution_reason IS NULL
                            )
                            OR (
                                COALESCE(pl.return_recovery_outcome, '') IN (
                                    'APPLIED_MANUALLY', 'ACCEPTED_NOOP'
                                )
                                AND pl.return_recovery_resolved_at IS NOT NULL
                                AND NULLIF(TRIM(pl.return_recovery_resolved_by), '') IS NOT NULL
                                AND NULLIF(TRIM(pl.return_recovery_resolution_reason), '') IS NOT NULL
                            )
                        )
                    )
                )
                OR LOWER(TRIM(COALESCE(pl.last_error, ''))) LIKE 'manual_card_payment_pending:%'
                OR (
                    pl.manual_actual_recipient_frozen_at IS NOT NULL
                    AND NOT EXISTS (
                        SELECT 1
                        FROM contractor_actual_payment_attributions actual_attribution
                        WHERE actual_attribution.source_kind = 'PAYMENT_LINK'
                          AND (
                                actual_attribution.source_id = pl.id
                             OR (
                                    pl.contractor_evidence_original_link_id IS NOT NULL
                                    AND actual_attribution.source_id = pl.contractor_evidence_original_link_id
                                    AND actual_attribution.evidence_id = pl.id
                                )
                          )
                    )
                )
                OR (
                    pl.status = 'CONFIRMED'
                    AND pl.payment_success_notified_at IS NULL
                    AND COALESCE(pl.payment_success_notification_retry_eligible, 0) = 1
                )
                OR EXISTS (
                    SELECT 1
                    FROM payment_link_return_reconciliation_outbox return_outbox
                    WHERE return_outbox.payment_link_id = pl.id
                      AND return_outbox.status <> 'SUCCEEDED'
                )
            )
            """;

    // Accounting states of one payment link that only the reconciliation poller or a person can clear: a prepared
    // route without its durable SHADOW/LIVE decision, a latest allocation that is not archive-safe (the list equals
    // OrderArchiveDryRunService.ARCHIVE_SAFE_ALLOCATION_STATUSES, guarded by a test) or that the poller could not
    // reconcile (reconcile_last_error_code, cleared by its next successful pass; the run reconciles every selected
    // allocation again and would fail the same way), and confirmed manual evidence the allocation has not recorded. The live run asserts the same states after taking its locks; while they were
    // missing here, one such source rolled back every nightly batch (08.10-04.11 and 23.11-30.11.2026). How fresh
    // the last reconcile is stays out of the selection: the run reconciles every selected allocation itself.
    private static final String PAYMENT_LINK_CONTRACTOR_HOLD_SQL = """
            (
                (
                    pl.shadow_route_generation IS NOT NULL
                    AND pl.shadow_route_prepared_at IS NOT NULL
                    AND NOT EXISTS (
                        SELECT 1
                        FROM contractor_payment_allocations link_route
                        WHERE link_route.mode IN ('SHADOW', 'LIVE')
                          AND link_route.source_type = 'PAYMENT_LINK'
                          AND link_route.source_id = pl.id
                          AND link_route.source_generation_snapshot = pl.shadow_route_generation
                    )
                )
                OR EXISTS (
                    SELECT 1
                    FROM contractor_payment_allocations link_allocation
                    WHERE link_allocation.mode IN ('SHADOW', 'LIVE')
                      AND link_allocation.source_type = 'PAYMENT_LINK'
                      AND link_allocation.source_id = pl.id
                      AND link_allocation.attempt_no = (
                          SELECT MAX(link_latest.attempt_no)
                          FROM contractor_payment_allocations link_latest
                          WHERE link_latest.mode = link_allocation.mode
                            AND link_latest.source_type = link_allocation.source_type
                            AND link_latest.source_id = link_allocation.source_id
                      )
                      AND (
                          link_allocation.status NOT IN (
                              'CONFIRMED',
                              'SIMULATED_PAID',
                              'LATE_PAYMENT_AFTER_RELEASE',
                              'OWNER_FALLBACK',
                              'RELEASED_UNPAID',
                              'EXPIRED',
                              'CANCELED',
                              'RETURNED',
                              'PARTIALLY_RETURNED'
                          )
                          OR link_allocation.needs_return_amount = TRUE
                          OR link_allocation.reconcile_last_error_code IS NOT NULL
                      )
                )
                OR (
                    pl.contractor_evidence_original_link_id IS NOT NULL
                    AND pl.status = 'CONFIRMED'
                    AND pl.payment_method = 'MANUAL_MOBILE_BANK'
                    AND NOT EXISTS (
                        SELECT 1
                        FROM contractor_actual_payment_attributions evidence_attribution
                        WHERE evidence_attribution.source_kind = 'PAYMENT_LINK'
                          AND evidence_attribution.source_id = pl.contractor_evidence_original_link_id
                          AND evidence_attribution.evidence_id = pl.id
                    )
                    AND EXISTS (
                        SELECT 1
                        FROM contractor_payment_allocations evidence_allocation
                        WHERE evidence_allocation.mode IN ('SHADOW', 'LIVE')
                          AND evidence_allocation.source_type = 'PAYMENT_LINK'
                          AND evidence_allocation.source_id = pl.contractor_evidence_original_link_id
                          AND evidence_allocation.recipient_profile_id IS NOT NULL
                          AND evidence_allocation.attempt_no = (
                              SELECT MAX(evidence_latest.attempt_no)
                              FROM contractor_payment_allocations evidence_latest
                              WHERE evidence_latest.mode = evidence_allocation.mode
                                AND evidence_latest.source_type = evidence_allocation.source_type
                                AND evidence_latest.source_id = evidence_allocation.source_id
                          )
                          AND NOT EXISTS (
                              SELECT 1
                              FROM contractor_payment_allocation_events evidence_event
                              WHERE evidence_event.allocation_id = evidence_allocation.id
                                AND evidence_event.external_ref = CONCAT('MANUAL_EVIDENCE:', pl.id)
                          )
                    )
                )
            )
            """;

    // The same accounting states for a common invoice of an archive component (alias related_invoice).
    private static final String COMMON_INVOICE_CONTRACTOR_HOLD_SQL = """
            (
                (
                    related_invoice.shadow_route_generation IS NOT NULL
                    AND related_invoice.shadow_route_prepared_at IS NOT NULL
                    AND NOT EXISTS (
                        SELECT 1
                        FROM contractor_payment_allocations invoice_route
                        WHERE invoice_route.mode IN ('SHADOW', 'LIVE')
                          AND invoice_route.source_type = 'COMMON_INVOICE'
                          AND invoice_route.source_id = related_invoice.invoice_id
                          AND invoice_route.source_generation_snapshot = related_invoice.shadow_route_generation
                    )
                )
                OR EXISTS (
                    SELECT 1
                    FROM contractor_payment_allocations invoice_allocation
                    WHERE invoice_allocation.mode IN ('SHADOW', 'LIVE')
                      AND invoice_allocation.source_type = 'COMMON_INVOICE'
                      AND invoice_allocation.source_id = related_invoice.invoice_id
                      AND invoice_allocation.attempt_no = (
                          SELECT MAX(invoice_latest.attempt_no)
                          FROM contractor_payment_allocations invoice_latest
                          WHERE invoice_latest.mode = invoice_allocation.mode
                            AND invoice_latest.source_type = invoice_allocation.source_type
                            AND invoice_latest.source_id = invoice_allocation.source_id
                      )
                      AND (
                          invoice_allocation.status NOT IN (
                              'CONFIRMED',
                              'SIMULATED_PAID',
                              'LATE_PAYMENT_AFTER_RELEASE',
                              'OWNER_FALLBACK',
                              'RELEASED_UNPAID',
                              'EXPIRED',
                              'CANCELED',
                              'RETURNED',
                              'PARTIALLY_RETURNED'
                          )
                          OR invoice_allocation.needs_return_amount = TRUE
                          OR invoice_allocation.reconcile_last_error_code IS NOT NULL
                      )
                )
            )
            """;

    private static final String PAYMENT_LINK_ARCHIVE_BLOCKER_SQL = """
            (
                """ + PAYMENT_LINK_STATE_BLOCKER_SQL + """
                OR EXISTS (
                    SELECT 1
                    FROM payment_success_notification_retry_claims notification_claim
                    WHERE notification_claim.payment_link_id = pl.id
                      AND notification_claim.processing_lease_until > CURRENT_TIMESTAMP(6)
                )
                OR """ + PAYMENT_LINK_CONTRACTOR_HOLD_SQL + """
            )
            """;

    // These workflows still own live-order references. Keep their evidence
    // until they have an explicit archive/restore protocol of their own.
    private static String retainedOperationalEvidence(String orderId) {
        return """
                (EXISTS (SELECT 1 FROM review_performer_assignments assignment WHERE assignment.order_id = %s)
                 OR EXISTS (SELECT 1 FROM review_recovery_batches recovery_batch WHERE recovery_batch.review_recovery_batch_order = %s)
                 OR EXISTS (SELECT 1 FROM review_recovery_tasks recovery_task WHERE recovery_task.review_recovery_task_order = %s))
                """.formatted(orderId, orderId, orderId);
    }

    private static final String AGED_FINAL_ORDER_WHERE = """
            FROM orders o
            JOIN order_statuses s ON s.order_status_id = o.order_status
            WHERE s.order_status_title IN ('Архив', 'Оплачено', 'Бан')
              AND (
                    (s.order_status_title = 'Оплачено'
                     AND COALESCE(o.order_pay_day, o.order_changed, o.order_created) <= :cutoffDate)
                 OR (s.order_status_title = 'Архив'
                     AND COALESCE(o.order_changed, o.order_pay_day, o.order_created) <= :cutoffDate)
                 OR (s.order_status_title = 'Бан'
                     AND COALESCE(DATE(o.order_status_changed_at), o.order_changed, o.order_pay_day, o.order_created) <= :cutoffDate)
              )
            """;

    // Orders old enough for the archive that stay live because one of their payment sources (or a common invoice
    // they belong to) waits for an accounting decision. The nightly batch skips them and names them in its message.
    private static final String HELD_BACK_ORDER_WHERE = AGED_FINAL_ORDER_WHERE + """
              AND (
                    EXISTS (
                        SELECT 1
                        FROM payment_links pl
                        WHERE pl.order_id = o.order_id
                          AND (
                                """ + PAYMENT_LINK_STATE_BLOCKER_SQL + """
                             OR """ + PAYMENT_LINK_CONTRACTOR_HOLD_SQL + """
                          )
                    )
                 OR EXISTS (
                        SELECT 1
                        FROM common_invoice_orders held_item
                        JOIN common_invoices related_invoice
                          ON related_invoice.invoice_id = held_item.invoice_id
                        WHERE held_item.order_id = o.order_id
                          AND """ + COMMON_INVOICE_CONTRACTOR_HOLD_SQL + """
                    )
              )
            """;

    private static final String ELIGIBLE_ORDER_WHERE = AGED_FINAL_ORDER_WHERE + """
              AND NOT EXISTS (
                    SELECT 1
                    FROM bad_review_tasks brt
                    WHERE brt.bad_review_task_order = o.order_id
                      AND brt.bad_review_task_status = 'NEW'
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM next_order_requests nor
                    WHERE nor.source_order_id = o.order_id
                      AND nor.request_status IN ('PENDING', 'FAILED')
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM payment_links pl
                    WHERE pl.order_id = o.order_id
                      AND """ + PAYMENT_LINK_ARCHIVE_BLOCKER_SQL + """
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM common_invoice_orders cio
                    WHERE cio.order_id = o.order_id
              )
              AND NOT """ + retainedOperationalEvidence("o.order_id") + """
              AND NOT EXISTS (
                    SELECT 1 FROM order_payment_reconciliations reconciliation
                    WHERE reconciliation.order_id = o.order_id
              )
              AND NOT EXISTS (
                    -- RESTRICT foreign keys to reviews: archiving would fail the whole batch
                    -- on every run, so such orders stay live until their evidence is cleared.
                    SELECT 1
                    FROM review_external_checks external_check
                    JOIN reviews checked_review ON checked_review.review_id = external_check.review_id
                    JOIN order_details checked_detail ON checked_detail.order_detail_id = checked_review.review_order_details
                    WHERE checked_detail.order_detail_order = o.order_id
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM workload_transfer_emergency_assignments emergency
                    JOIN reviews emergency_review ON emergency_review.review_id = emergency.review_id
                    JOIN order_details emergency_detail ON emergency_detail.order_detail_id = emergency_review.review_order_details
                    WHERE emergency_detail.order_detail_order = o.order_id
              )
            """;

    private static final String ELIGIBLE_COMMON_INVOICE_WHERE = """
            FROM common_invoices ci
            WHERE ci.status IN ('ARCHIVED', 'BAN', 'PAID')
              AND ci.closed_at IS NOT NULL
              AND DATE(ci.closed_at) <= :cutoffDate
              AND NOT EXISTS (
                    SELECT 1
                    FROM common_invoice_orders reconciliation_seed
                    JOIN common_invoice_orders reconciliation_invoice
                      ON reconciliation_invoice.order_id = reconciliation_seed.order_id
                    JOIN common_invoice_orders reconciliation_order
                      ON reconciliation_order.invoice_id = reconciliation_invoice.invoice_id
                    WHERE reconciliation_seed.invoice_id = ci.invoice_id
                      AND (EXISTS (SELECT 1 FROM order_payment_reconciliations reconciliation
                                   WHERE reconciliation.order_id = reconciliation_order.order_id)
                           OR """ + retainedOperationalEvidence("reconciliation_order.order_id") + """
                      )
              )
              AND EXISTS (
                    SELECT 1
                    FROM common_invoice_orders cio
                    WHERE cio.invoice_id = ci.invoice_id
                      AND cio.active_membership = TRUE
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM common_invoice_orders seed_item
                    JOIN common_invoice_orders related_item
                      ON related_item.order_id = seed_item.order_id
                    JOIN common_invoices related_invoice
                      ON related_invoice.invoice_id = related_item.invoice_id
                    WHERE seed_item.invoice_id = ci.invoice_id
                      AND (
                            related_invoice.closed_at IS NULL
                         OR DATE(related_invoice.closed_at) > :cutoffDate
                         OR related_invoice.status NOT IN (
                                'UNPAID', 'NEEDS_ATTENTION', 'ARCHIVED', 'BAN', 'PAID'
                            )
                         OR (
                                related_invoice.status IN ('UNPAID', 'NEEDS_ATTENTION')
                                AND EXISTS (
                                    SELECT 1
                                    FROM common_invoice_orders active_related_item
                                    WHERE active_related_item.invoice_id = related_invoice.invoice_id
                                      AND active_related_item.active_membership = TRUE
                                )
                            )
                         OR EXISTS (
                                SELECT 1
                                FROM common_invoice_orders status_item
                                JOIN orders status_order ON status_order.order_id = status_item.order_id
                                JOIN order_statuses status_value
                                  ON status_value.order_status_id = status_order.order_status
                                WHERE status_item.invoice_id = related_invoice.invoice_id
                                  AND (
                                        status_value.order_status_title NOT IN ('Архив', 'Бан', 'Оплачено')
                                     OR (related_invoice.status = 'ARCHIVED' AND status_value.order_status_title <> 'Архив')
                                     OR (related_invoice.status = 'BAN' AND status_value.order_status_title NOT IN ('Бан', 'Оплачено'))
                                     OR (related_invoice.status = 'PAID' AND status_value.order_status_title <> 'Оплачено')
                                  )
                            )
                         OR EXISTS (
                                SELECT 1
                                FROM common_invoice_orders task_item
                                JOIN bad_review_tasks task
                                  ON task.bad_review_task_order = task_item.order_id
                                WHERE task_item.invoice_id = related_invoice.invoice_id
                                  AND task.bad_review_task_status = 'NEW'
                            )
                         OR EXISTS (
                                SELECT 1
                                FROM common_invoice_orders request_item
                                JOIN next_order_requests request
                                  ON request.source_order_id = request_item.order_id
                                WHERE request_item.invoice_id = related_invoice.invoice_id
                                  AND request.request_status IN ('PENDING', 'FAILED')
                            )
                         OR EXISTS (
                                SELECT 1
                                FROM common_invoice_orders payment_item
                                JOIN payment_links pl ON pl.order_id = payment_item.order_id
                                WHERE payment_item.invoice_id = related_invoice.invoice_id
                                  AND """ + PAYMENT_LINK_ARCHIVE_BLOCKER_SQL + """
                            )
                         OR EXISTS (
                                SELECT 1
                                FROM common_invoice_payment_refs related_ref
                                WHERE related_ref.invoice_id = related_invoice.invoice_id
                                  AND UPPER(TRIM(COALESCE(related_ref.status, ''))) NOT IN (
                                        'APPLIED', 'ARCHIVED', 'CANCELED', 'REJECTED',
                                        'REFUNDED', 'PARTIAL_REFUNDED', 'REVERSED', 'PARTIAL_REVERSED',
                                        'EXPIRED'
                                  )
                            )
                         OR """ + COMMON_INVOICE_CONTRACTOR_HOLD_SQL + """
                      )
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM common_invoice_orders cio
                    JOIN orders o ON o.order_id = cio.order_id
                    JOIN order_statuses s ON s.order_status_id = o.order_status
                    WHERE cio.invoice_id = ci.invoice_id
                      AND (
                            (ci.status = 'ARCHIVED' AND s.order_status_title <> 'Архив')
                         OR (ci.status = 'BAN' AND s.order_status_title NOT IN ('Бан', 'Оплачено'))
                         OR (ci.status = 'PAID' AND s.order_status_title <> 'Оплачено')
                      )
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM common_invoice_orders cio
                    JOIN bad_review_tasks brt ON brt.bad_review_task_order = cio.order_id
                    WHERE cio.invoice_id = ci.invoice_id
                      AND brt.bad_review_task_status = 'NEW'
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM common_invoice_orders cio
                    JOIN next_order_requests nor ON nor.source_order_id = cio.order_id
                    WHERE cio.invoice_id = ci.invoice_id
                      AND nor.request_status IN ('PENDING', 'FAILED')
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM common_invoice_orders cio
                    JOIN payment_links pl ON pl.order_id = cio.order_id
                    WHERE cio.invoice_id = ci.invoice_id
                      AND """ + PAYMENT_LINK_ARCHIVE_BLOCKER_SQL + """
              )
              AND NOT EXISTS (
                    SELECT 1
                    FROM common_invoice_payment_refs ref
                    WHERE ref.invoice_id = ci.invoice_id
                      AND UPPER(TRIM(COALESCE(ref.status, ''))) NOT IN (
                            'APPLIED',
                            'ARCHIVED',
                            'CANCELED',
                            'REJECTED',
                            'REFUNDED',
                            'PARTIAL_REFUNDED',
                            'REVERSED',
                            'PARTIAL_REVERSED',
                            'EXPIRED'
                      )
              )
            """;

    private static final String ELIGIBLE_COMMON_COMPONENT_INVOICES_SQL = """
            SELECT DISTINCT related_item.invoice_id
            FROM common_invoice_orders seed_item
            JOIN (
                SELECT ci.invoice_id
                """ + ELIGIBLE_COMMON_INVOICE_WHERE + """
            ) eligible_seed ON eligible_seed.invoice_id = seed_item.invoice_id
            JOIN common_invoice_orders related_item
              ON related_item.order_id = seed_item.order_id
            """;

    private static final String ELIGIBLE_COMMON_COMPONENT_ORDERS_SQL = """
            SELECT DISTINCT component_item.order_id
            FROM common_invoice_orders component_item
            JOIN (
                """ + ELIGIBLE_COMMON_COMPONENT_INVOICES_SQL + """
            ) component_invoice
              ON component_invoice.invoice_id = component_item.invoice_id
            """;

    private final NamedParameterJdbcTemplate jdbc;

    public long countEligibleOrders(LocalDate cutoffDate) {
        Long standalone = jdbc.queryForObject(
                "SELECT COUNT(*) " + ELIGIBLE_ORDER_WHERE,
                Map.of("cutoffDate", cutoffDate),
                Long.class
        );
        Long grouped = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM (
                    """ + ELIGIBLE_COMMON_COMPONENT_ORDERS_SQL + """
                ) eligible_component_order
                """, Map.of("cutoffDate", cutoffDate), Long.class);
        return (standalone == null ? 0L : standalone) + (grouped == null ? 0L : grouped);
    }

    public void prepareCandidateOrders(LocalDate cutoffDate, int batchLimit) {
        jdbc.update("""
                CREATE TEMPORARY TABLE IF NOT EXISTS archive_candidate_common_invoice_seeds (
                    invoice_id BIGINT NOT NULL,
                    PRIMARY KEY (invoice_id)
                ) ENGINE = MEMORY
                """, Map.of());
        jdbc.update("""
                CREATE TEMPORARY TABLE IF NOT EXISTS archive_candidate_common_invoices (
                    invoice_id BIGINT NOT NULL,
                    PRIMARY KEY (invoice_id)
                ) ENGINE = MEMORY
                """, Map.of());
        jdbc.update("""
                CREATE TEMPORARY TABLE IF NOT EXISTS archive_candidate_orders (
                    order_id BIGINT NOT NULL,
                    PRIMARY KEY (order_id)
                ) ENGINE = MEMORY
                """, Map.of());
        jdbc.update("DELETE FROM archive_candidate_common_invoice_seeds", Map.of());
        jdbc.update("DELETE FROM archive_candidate_common_invoices", Map.of());
        jdbc.update("DELETE FROM archive_candidate_orders", Map.of());
        jdbc.update("""
                INSERT INTO archive_candidate_common_invoice_seeds (invoice_id)
                SELECT ci.invoice_id
                """ + ELIGIBLE_COMMON_INVOICE_WHERE + """
                ORDER BY ci.closed_at, ci.invoice_id
                LIMIT :batchLimit
                """, candidateParams(cutoffDate, batchLimit));
        jdbc.update("""
                INSERT IGNORE INTO archive_candidate_common_invoices (invoice_id)
                SELECT DISTINCT related_item.invoice_id
                FROM archive_candidate_common_invoice_seeds seed
                JOIN common_invoice_orders seed_item
                  ON seed_item.invoice_id = seed.invoice_id
                JOIN common_invoice_orders related_item
                  ON related_item.order_id = seed_item.order_id
                """, Map.of());
        jdbc.update("""
                INSERT IGNORE INTO archive_candidate_orders (order_id)
                SELECT cio.order_id
                FROM common_invoice_orders cio
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = cio.invoice_id
                ORDER BY candidate.invoice_id, cio.invoice_order_id
                """, Map.of());
        jdbc.update("""
                INSERT IGNORE INTO archive_candidate_orders (order_id)
                SELECT o.order_id
                """ + ELIGIBLE_ORDER_WHERE + """
                ORDER BY
                    CASE
                        WHEN s.order_status_title = 'Оплачено'
                            THEN COALESCE(o.order_pay_day, o.order_changed, o.order_created)
                        WHEN s.order_status_title = 'Бан'
                            THEN COALESCE(DATE(o.order_status_changed_at), o.order_changed, o.order_pay_day, o.order_created)
                        ELSE COALESCE(o.order_changed, o.order_pay_day, o.order_created)
                    END,
                    o.order_id
                LIMIT :batchLimit
                """, candidateParams(cutoffDate, batchLimit));
    }

    /**
     * Freezes the selected order aggregates before any live archive copy.
     * Payment mutations use the same ascending parent-order lock prelude.
     */
    public int lockPreparedCandidateOrders() {
        return jdbc.queryForList("""
                SELECT o.order_id
                FROM orders o
                JOIN archive_candidate_orders candidate
                  ON candidate.order_id = o.order_id
                ORDER BY o.order_id
                FOR UPDATE
                """, Map.of(), Long.class).size();
    }

    public List<Long> findPreparedCandidateContractorRewardIds() {
        return jdbc.queryForList("""
                SELECT z.zp_id
                FROM zp z
                JOIN archive_candidate_orders candidate
                  ON candidate.order_id = z.zp_order
                WHERE z.zp_contractor_role IS NOT NULL
                ORDER BY z.zp_id
                """, Map.of(), Long.class);
    }

    /** Latest SHADOW and LIVE accounting decisions whose durable evidence is
     * about to leave the live tables. The archive service reconciles these
     * while holding all source locks until copy/delete commits. */
    public List<Long> findPreparedCandidateContractorAllocationIds() {
        return jdbc.queryForList("""
                SELECT allocation.id
                FROM contractor_payment_allocations allocation
                WHERE allocation.attempt_no = (
                    SELECT MAX(latest.attempt_no)
                    FROM contractor_payment_allocations latest
                    WHERE latest.mode = allocation.mode
                      AND latest.source_type = allocation.source_type
                      AND latest.source_id = allocation.source_id
                )
                  AND (
                        (
                            allocation.source_type = 'PAYMENT_LINK'
                            AND EXISTS (
                                SELECT 1
                                FROM payment_links link
                                JOIN archive_candidate_orders candidate
                                  ON candidate.order_id = link.order_id
                                WHERE link.id = allocation.source_id
                            )
                        )
                        OR (
                            allocation.source_type = 'COMMON_INVOICE'
                            AND EXISTS (
                                SELECT 1
                                FROM archive_candidate_common_invoices candidate_invoice
                                WHERE candidate_invoice.invoice_id = allocation.source_id
                            )
                        )
                  )
                ORDER BY allocation.source_type, allocation.source_id, allocation.mode, allocation.id
                """, Map.of(), Long.class);
    }

    private static final String PREPARED_LINK_UNMATERIALIZED_ROUTE_WHERE = """
                    FROM payment_links link
                    JOIN archive_candidate_orders candidate_order
                      ON candidate_order.order_id = link.order_id
                    WHERE link.shadow_route_generation IS NOT NULL
                      AND link.shadow_route_prepared_at IS NOT NULL
                      AND NOT EXISTS (
                          SELECT 1
                          FROM contractor_payment_allocations allocation
                          WHERE allocation.mode IN ('SHADOW', 'LIVE')
                            AND allocation.source_type = 'PAYMENT_LINK'
                            AND allocation.source_id = link.id
                            AND allocation.source_generation_snapshot = link.shadow_route_generation
                      )
            """;

    private static final String PREPARED_INVOICE_UNMATERIALIZED_ROUTE_WHERE = """
                    FROM common_invoices invoice
                    JOIN archive_candidate_common_invoices candidate_invoice
                      ON candidate_invoice.invoice_id = invoice.invoice_id
                    WHERE invoice.shadow_route_generation IS NOT NULL
                      AND invoice.shadow_route_prepared_at IS NOT NULL
                      AND NOT EXISTS (
                          SELECT 1
                          FROM contractor_payment_allocations allocation
                          WHERE allocation.mode IN ('SHADOW', 'LIVE')
                            AND allocation.source_type = 'COMMON_INVOICE'
                            AND allocation.source_id = invoice.invoice_id
                            AND allocation.source_generation_snapshot = invoice.shadow_route_generation
                      )
            """;

    private static final String PREPARED_UNRECORDED_MANUAL_EVIDENCE_WHERE = """
                    FROM payment_links evidence
                    JOIN archive_candidate_orders candidate
                      ON candidate.order_id = evidence.order_id
                    JOIN contractor_payment_allocations allocation
                      ON allocation.source_type = 'PAYMENT_LINK'
                     AND allocation.source_id = evidence.contractor_evidence_original_link_id
                     AND allocation.recipient_profile_id IS NOT NULL
                     AND allocation.attempt_no = (
                         SELECT MAX(latest.attempt_no)
                         FROM contractor_payment_allocations latest
                         WHERE latest.mode = allocation.mode
                           AND latest.source_type = allocation.source_type
                           AND latest.source_id = allocation.source_id
                     )
                    WHERE evidence.contractor_evidence_original_link_id IS NOT NULL
                      AND evidence.status = 'CONFIRMED'
                      AND evidence.payment_method = 'MANUAL_MOBILE_BANK'
                      AND NOT EXISTS (
                          SELECT 1
                          FROM contractor_actual_payment_attributions attribution
                          WHERE attribution.source_kind = 'PAYMENT_LINK'
                            AND attribution.source_id = evidence.contractor_evidence_original_link_id
                            AND attribution.evidence_id = evidence.id
                      )
                      AND NOT EXISTS (
                          SELECT 1
                          FROM contractor_payment_allocation_events event
                          WHERE event.allocation_id = allocation.id
                            AND event.external_ref = CONCAT('MANUAL_EVIDENCE:', evidence.id)
                      )
            """;

    /** Must be evaluated after candidate Orders and common invoices are
     * locked. A prepared source is not archivable until the durable routing
     * decision for that exact generation exists: the SHADOW one while routing
     * was only observed, the LIVE one since live routing decides the recipient
     * (from 24.08.2026; such sources never get a SHADOW row). The candidate
     * selection already leaves such sources live, so this fires only when one
     * changed between the selection and the locks. */
    public boolean hasPreparedCandidateUnmaterializedShadowRoutes() {
        Long missing = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    """ + PREPARED_LINK_UNMATERIALIZED_ROUTE_WHERE + """
                    UNION ALL
                    SELECT 1
                    """ + PREPARED_INVOICE_UNMATERIALIZED_ROUTE_WHERE + """
                )
                """, Map.of(), Long.class);
        return missing != null && missing > 0;
    }

    /** The sources behind {@link #hasPreparedCandidateUnmaterializedShadowRoutes()}, named in the run failure. */
    public List<String> findPreparedCandidateUnmaterializedRouteSources(int limit) {
        return jdbc.queryForList("""
                SELECT source
                FROM (
                    SELECT CONCAT('payment link ', link.id) AS source
                    """ + PREPARED_LINK_UNMATERIALIZED_ROUTE_WHERE + """
                    UNION ALL
                    SELECT CONCAT('common invoice ', invoice.invoice_id) AS source
                    """ + PREPARED_INVOICE_UNMATERIALIZED_ROUTE_WHERE + """
                ) unmaterialized
                ORDER BY source
                LIMIT :limit
                """, Map.of("limit", Math.max(1, limit)), String.class);
    }

    public boolean hasPreparedCandidateUnrecordedContractorManualEvidence() {
        Long pending = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    """ + PREPARED_UNRECORDED_MANUAL_EVIDENCE_WHERE + """
                )
                """, Map.of(), Long.class);
        return pending != null && pending > 0;
    }

    /** The evidence rows behind {@link #hasPreparedCandidateUnrecordedContractorManualEvidence()}. */
    public List<Long> findPreparedCandidateUnrecordedManualEvidenceIds(int limit) {
        return jdbc.queryForList("""
                SELECT DISTINCT evidence.id
                """ + PREPARED_UNRECORDED_MANUAL_EVIDENCE_WHERE + """
                ORDER BY evidence.id
                LIMIT :limit
                """, Map.of("limit", Math.max(1, limit)), Long.class);
    }

    /** Orders old enough for the archive that their payment accounting keeps live (see HELD_BACK_ORDER_WHERE). */
    public long countHeldBackOrders(LocalDate cutoffDate) {
        Long held = jdbc.queryForObject(
                "SELECT COUNT(*) " + HELD_BACK_ORDER_WHERE,
                Map.of("cutoffDate", cutoffDate),
                Long.class
        );
        return held == null ? 0L : held;
    }

    public List<Long> findHeldBackOrderIds(LocalDate cutoffDate, int limit) {
        return jdbc.queryForList("""
                SELECT o.order_id
                """ + HELD_BACK_ORDER_WHERE + """
                ORDER BY o.order_id
                LIMIT :limit
                """, new MapSqlParameterSource()
                .addValue("cutoffDate", cutoffDate)
                .addValue("limit", Math.max(1, limit)), Long.class);
    }

    public int countPreparedCandidateCommonInvoices() {
        return Math.toIntExact(count("SELECT COUNT(*) FROM archive_candidate_common_invoices"));
    }

    /** Locks invoice parents only after all candidate Orders are locked. */
    public int lockPreparedCandidateCommonInvoices() {
        return jdbc.queryForList("""
                SELECT invoice.invoice_id
                FROM common_invoices invoice
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = invoice.invoice_id
                ORDER BY invoice.invoice_id
                FOR UPDATE
                """, Map.of(), Long.class).size();
    }

    /**
     * Re-checks the complete candidate predicate after parent locks were
     * acquired. The live archive transaction uses READ_COMMITTED so this sees
     * the state that won any lock wait, rather than the original temp snapshot.
     */
    public boolean hasPreparedCandidateEligibilityDrift(LocalDate cutoffDate) {
        Map<String, Object> params = Map.of("cutoffDate", cutoffDate);
        Long ineligibleOrder = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM archive_candidate_orders candidate
                    WHERE NOT EXISTS (
                        SELECT 1
                        FROM (
                            SELECT o.order_id
                            """ + ELIGIBLE_ORDER_WHERE + """
                            UNION DISTINCT
                            """ + ELIGIBLE_COMMON_COMPONENT_ORDERS_SQL + """
                        ) current_eligible
                        WHERE current_eligible.order_id = candidate.order_id
                    )
                )
                """, params, Long.class);
        if (ineligibleOrder != null && ineligibleOrder > 0) {
            return true;
        }

        Long ineligibleInvoice = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM archive_candidate_common_invoices candidate
                    WHERE NOT EXISTS (
                        SELECT 1
                        FROM (
                            """ + ELIGIBLE_COMMON_COMPONENT_INVOICES_SQL + """
                        ) current_eligible
                        WHERE current_eligible.invoice_id = candidate.invoice_id
                    )
                )
                """, params, Long.class);
        if (ineligibleInvoice != null && ineligibleInvoice > 0) {
            return true;
        }

        Long newInvoiceMember = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1
                    FROM common_invoice_orders item
                    JOIN archive_candidate_common_invoices candidate_invoice
                      ON candidate_invoice.invoice_id = item.invoice_id
                    LEFT JOIN archive_candidate_orders candidate_order
                      ON candidate_order.order_id = item.order_id
                    WHERE candidate_order.order_id IS NULL
                )
                """, Map.of(), Long.class);
        return newInvoiceMember != null && newInvoiceMember > 0;
    }

    public List<ArchiveOrderCandidateItem> findPreparedCandidateOrders(int previewLimit) {
        return jdbc.query("""
                SELECT
                    o.order_id,
                    o.order_company,
                    COALESCE(c.company_title, '') AS company_title,
                    COALESCE(c.company_phone, '') AS company_phone,
                    COALESCE(c.company_city, city.city_title, '') AS company_city,
                    COALESCE(f.filial_title, '') AS filial_title,
                    COALESCE(s.order_status_title, '') AS order_status_title,
                    o.order_sum,
                    o.order_amount,
                    o.order_counter,
                    COALESCE(mu.fio, mu.username, '') AS manager_name,
                    COALESCE(wu.fio, wu.username, '') AS worker_name,
                    o.order_created,
                    o.order_changed,
                    o.order_pay_day,
                    CASE
                        WHEN s.order_status_title = 'Оплачено'
                            THEN COALESCE(o.order_pay_day, o.order_changed, o.order_created)
                        WHEN s.order_status_title = 'Бан'
                            THEN COALESCE(DATE(o.order_status_changed_at), o.order_changed, o.order_pay_day, o.order_created)
                        ELSE COALESCE(o.order_changed, o.order_pay_day, o.order_created)
                    END AS candidate_date,
                    (
                        SELECT COUNT(*)
                        FROM order_details od
                        WHERE od.order_detail_order = o.order_id
                    ) AS order_details_count,
                    (
                        SELECT COUNT(*)
                        FROM reviews r
                        JOIN order_details od ON od.order_detail_id = r.review_order_details
                        WHERE od.order_detail_order = o.order_id
                    ) AS reviews_count
                FROM archive_candidate_orders co
                JOIN orders o ON o.order_id = co.order_id
                LEFT JOIN companies c ON c.company_id = o.order_company
                LEFT JOIN filial f ON f.filial_id = o.order_filial
                LEFT JOIN cities city ON city.city_id = f.city_id
                LEFT JOIN order_statuses s ON s.order_status_id = o.order_status
                LEFT JOIN managers m ON m.manager_id = o.order_manager
                LEFT JOIN users mu ON mu.id = m.user_id
                LEFT JOIN workers w ON w.worker_id = o.order_worker
                LEFT JOIN users wu ON wu.id = w.user_id
                ORDER BY candidate_date, o.order_id
                LIMIT :previewLimit
                """, Map.of("previewLimit", previewLimit), (rs, rowNum) -> candidateItem(rs));
    }

    public ArchiveCandidateCounts countPreparedCandidates() {
        return new ArchiveCandidateCounts(
                count("""
                        SELECT COUNT(*)
                        FROM archive_candidate_orders
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM order_details od
                        JOIN archive_candidate_orders co ON co.order_id = od.order_detail_order
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM reviews r
                        JOIN order_details od ON od.order_detail_id = r.review_order_details
                        JOIN archive_candidate_orders co ON co.order_id = od.order_detail_order
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM bad_review_tasks brt
                        JOIN archive_candidate_orders co ON co.order_id = brt.bad_review_task_order
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM next_order_requests nor
                        JOIN archive_candidate_orders co ON co.order_id = nor.source_order_id
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM zp z
                        JOIN archive_candidate_orders co ON co.order_id = z.zp_order
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM payment_check pc
                        JOIN archive_candidate_orders co ON co.order_id = pc.check_order
                        """)
        );
    }

    public long countMissingClosedAnalyticsMonthsForPreparedCandidates(LocalDate currentMonthStart) {
        jdbc.update("""
                CREATE TEMPORARY TABLE IF NOT EXISTS archive_candidate_dates (
                    metric_date DATE NULL
                ) ENGINE = MEMORY
                """, Map.of());
        jdbc.update("DELETE FROM archive_candidate_dates", Map.of());
        jdbc.update("""
                INSERT INTO archive_candidate_dates (metric_date)
                SELECT CASE
                    WHEN s.order_status_title = 'Оплачено'
                        THEN COALESCE(o.order_pay_day, o.order_changed, o.order_created)
                    WHEN s.order_status_title = 'Бан'
                        THEN COALESCE(DATE(o.order_status_changed_at), o.order_changed, o.order_pay_day, o.order_created)
                    ELSE COALESCE(o.order_changed, o.order_pay_day, o.order_created)
                END
                FROM orders o
                JOIN archive_candidate_orders co ON co.order_id = o.order_id
                JOIN order_statuses s ON s.order_status_id = o.order_status
                """, Map.of());
        jdbc.update("""
                INSERT INTO archive_candidate_dates (metric_date)
                SELECT r.review_publish_date
                FROM reviews r
                JOIN order_details od ON od.order_detail_id = r.review_order_details
                JOIN archive_candidate_orders co ON co.order_id = od.order_detail_order
                """, Map.of());
        jdbc.update("""
                INSERT INTO archive_candidate_dates (metric_date)
                SELECT z.zp_date
                FROM zp z
                JOIN archive_candidate_orders co ON co.order_id = z.zp_order
                """, Map.of());
        jdbc.update("""
                INSERT INTO archive_candidate_dates (metric_date)
                SELECT pc.check_date
                FROM payment_check pc
                JOIN archive_candidate_orders co ON co.order_id = pc.check_order
                """, Map.of());

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("currentMonthStart", currentMonthStart)
                .addValue("adminScopeKey", AnalyticsAggregateReadService.SCOPE_ADMIN_ALL);
        Long count = jdbc.queryForObject("""
                WITH candidate_months AS (
                    SELECT DISTINCT DATE_SUB(metric_date, INTERVAL (DAYOFMONTH(metric_date) - 1) DAY) AS month_start
                    FROM archive_candidate_dates
                    WHERE metric_date IS NOT NULL
                      AND metric_date < :currentMonthStart
                )
                SELECT COUNT(*)
                FROM candidate_months cm
                LEFT JOIN analytics_monthly_total amt
                  ON amt.month_start = cm.month_start
                 AND amt.scope_key = :adminScopeKey
                 AND amt.period_closed = 1
                WHERE amt.analytics_monthly_total_id IS NULL
                """, params, Long.class);
        return count == null ? 0L : count;
    }

    public Long insertDryRunBatch(
            LocalDateTime startedAt,
            LocalDateTime finishedAt,
            String archiveReason,
            int retentionDays,
            long eligibleOrders,
            ArchiveCandidateCounts selected,
            String message
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("startedAt", startedAt)
                .addValue("finishedAt", finishedAt)
                .addValue("archiveReason", archiveReason)
                .addValue("retentionDays", retentionDays)
                .addValue("ordersSelected", selected.orders())
                .addValue("ordersArchived", selected.orders())
                .addValue("orderDetailsArchived", selected.orderDetails())
                .addValue("reviewsArchived", selected.reviews())
                .addValue("badReviewTasksArchived", selected.badReviewTasks())
                .addValue("nextOrderRequestsArchived", selected.nextOrderRequests())
                .addValue("zpArchived", selected.zp())
                .addValue("paymentCheckArchived", selected.paymentCheck())
                .addValue("message", trim(message + "; eligibleOrders=" + eligibleOrders, 1000));

        jdbc.update("""
                INSERT INTO archive_batches (
                    started_at,
                    finished_at,
                    dry_run,
                    status,
                    archive_reason,
                    retention_days,
                    orders_selected,
                    orders_archived,
                    order_details_archived,
                    reviews_archived,
                    bad_review_tasks_archived,
                    next_order_requests_archived,
                    zp_archived,
                    payment_check_archived,
                    message
                )
                VALUES (
                    :startedAt,
                    :finishedAt,
                    1,
                    'DRY_RUN_COMPLETED',
                    :archiveReason,
                    :retentionDays,
                    :ordersSelected,
                    :ordersArchived,
                    :orderDetailsArchived,
                    :reviewsArchived,
                    :badReviewTasksArchived,
                    :nextOrderRequestsArchived,
                    :zpArchived,
                    :paymentCheckArchived,
                    :message
                )
                """, params);

        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Map.of(), Long.class);
    }

    public Long insertStartedArchiveBatch(
            LocalDateTime startedAt,
            String archiveReason,
            int retentionDays,
            ArchiveCandidateCounts selected,
            String message
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("startedAt", startedAt)
                .addValue("archiveReason", archiveReason)
                .addValue("retentionDays", retentionDays)
                .addValue("ordersSelected", selected.orders())
                .addValue("message", trim(message, 1000));

        jdbc.update("""
                INSERT INTO archive_batches (
                    started_at,
                    dry_run,
                    status,
                    archive_reason,
                    retention_days,
                    orders_selected,
                    message
                )
                VALUES (
                    :startedAt,
                    0,
                    'STARTED',
                    :archiveReason,
                    :retentionDays,
                    :ordersSelected,
                    :message
                )
                """, params);

        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Map.of(), Long.class);
    }

    /**
     * A live run that failed rolls its STARTED row back with everything else; this row, written in a transaction of
     * its own, is what keeps the failure visible in the archive journal and to the archive health metrics.
     */
    public Long insertFailedArchiveBatch(
            LocalDateTime startedAt,
            LocalDateTime finishedAt,
            String archiveReason,
            int retentionDays,
            String message
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("startedAt", startedAt)
                .addValue("finishedAt", finishedAt)
                .addValue("archiveReason", trim(archiveReason, 100))
                .addValue("retentionDays", retentionDays)
                .addValue("message", trim(message, 1000));

        jdbc.update("""
                INSERT INTO archive_batches (
                    started_at,
                    finished_at,
                    dry_run,
                    status,
                    archive_reason,
                    retention_days,
                    orders_selected,
                    message
                )
                VALUES (
                    :startedAt,
                    :finishedAt,
                    0,
                    'FAILED',
                    :archiveReason,
                    :retentionDays,
                    0,
                    :message
                )
                """, params);

        return jdbc.queryForObject("SELECT LAST_INSERT_ID()", Map.of(), Long.class);
    }

    /** What the archive health metrics publish: the last completed and the last failed live run. */
    public LiveRunHealth findLiveRunHealth() {
        return jdbc.queryForObject("""
                SELECT
                    (SELECT MAX(completed.finished_at)
                     FROM archive_batches completed
                     WHERE completed.dry_run = 0
                       AND completed.status = 'COMPLETED') AS last_completed_at,
                    (SELECT MAX(failed.finished_at)
                     FROM archive_batches failed
                     WHERE failed.dry_run = 0
                       AND failed.status = 'FAILED') AS last_failed_at,
                    (SELECT latest.message
                     FROM archive_batches latest
                     WHERE latest.dry_run = 0
                       AND latest.status = 'COMPLETED'
                     ORDER BY latest.archive_batch_id DESC
                     LIMIT 1) AS last_completed_message
                """, Map.of(), (rs, rowNum) -> new LiveRunHealth(
                toLocalDateTime(rs.getTimestamp("last_completed_at")),
                toLocalDateTime(rs.getTimestamp("last_failed_at")),
                rs.getString("last_completed_message")
        ));
    }

    public record LiveRunHealth(LocalDateTime lastCompletedAt, LocalDateTime lastFailedAt, String lastCompletedMessage) {
    }

    public void copyPreparedCandidatesToArchive(Long batchId, LocalDateTime archivedAt, String archiveReason) {
        MapSqlParameterSource params = archiveParams(batchId, archivedAt, archiveReason);
        clearRestoredArchiveSnapshotsForPreparedCandidates();
        copyOrders(params);
        copyTable(
                "order_details",
                "archive_order_details",
                "od",
                """
                        FROM order_details od
                        JOIN archive_candidate_orders co ON co.order_id = od.order_detail_order
                """,
                params
        );
        copyTable(
                "common_invoices",
                "archive_common_invoices",
                "ci",
                """
                        FROM common_invoices ci
                        JOIN archive_candidate_common_invoices candidate
                          ON candidate.invoice_id = ci.invoice_id
                        """,
                params
        );
        copyTable(
                "common_invoice_orders",
                "archive_common_invoice_orders",
                "cio",
                """
                        FROM common_invoice_orders cio
                        JOIN archive_candidate_common_invoices candidate
                          ON candidate.invoice_id = cio.invoice_id
                        """,
                params
        );
        copyTable(
                "common_invoice_payment_refs",
                "archive_common_invoice_payment_refs",
                "cipr",
                """
                        FROM common_invoice_payment_refs cipr
                        JOIN archive_candidate_common_invoices candidate
                          ON candidate.invoice_id = cipr.invoice_id
                        """,
                params
        );
        verifyPreparedCommonInvoiceCopy();
        copyReviews(params);
        copyTable(
                "bad_review_tasks",
                "archive_bad_review_tasks",
                "brt",
                """
                        FROM bad_review_tasks brt
                        JOIN archive_candidate_orders co ON co.order_id = brt.bad_review_task_order
                        """,
                params
        );
        copyTable(
                "next_order_requests",
                "archive_next_order_requests",
                "nor",
                """
                        FROM next_order_requests nor
                        JOIN archive_candidate_orders co ON co.order_id = nor.source_order_id
                        """,
                params
        );
        copyTable(
                "zp",
                "archive_zp",
                "z",
                """
                        FROM zp z
                        JOIN archive_candidate_orders co ON co.order_id = z.zp_order
                        """,
                params
        );
        copyTable(
                "payment_check",
                "archive_payment_check",
                "pc",
                """
                        FROM payment_check pc
                        JOIN archive_candidate_orders co ON co.order_id = pc.check_order
                        """,
                params
        );
    }

    private void clearRestoredArchiveSnapshotsForPreparedCandidates() {
        jdbc.update("""
                DELETE archived_ref
                FROM archive_common_invoice_payment_refs archived_ref
                JOIN archive_common_invoices archived_invoice
                  ON archived_invoice.invoice_id = archived_ref.invoice_id
                 AND archived_invoice.restored_at IS NOT NULL
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = archived_invoice.invoice_id
                """, Map.of());
        jdbc.update("""
                DELETE archived_item
                FROM archive_common_invoice_orders archived_item
                JOIN archive_common_invoices archived_invoice
                  ON archived_invoice.invoice_id = archived_item.invoice_id
                 AND archived_invoice.restored_at IS NOT NULL
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = archived_invoice.invoice_id
                """, Map.of());
        jdbc.update("""
                DELETE archived_invoice
                FROM archive_common_invoices archived_invoice
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = archived_invoice.invoice_id
                WHERE archived_invoice.restored_at IS NOT NULL
                """, Map.of());

        jdbc.update("""
                DELETE archived_review
                FROM archive_reviews archived_review
                JOIN archive_order_details archived_detail
                  ON archived_detail.order_detail_id = archived_review.review_order_details
                JOIN archive_orders archived_order
                  ON archived_order.order_id = archived_detail.order_detail_order
                 AND archived_order.restored_at IS NOT NULL
                JOIN archive_candidate_orders candidate
                  ON candidate.order_id = archived_order.order_id
                """, Map.of());
        jdbc.update("""
                DELETE archived_row
                FROM archive_bad_review_tasks archived_row
                JOIN archive_orders archived_order
                  ON archived_order.order_id = archived_row.bad_review_task_order
                 AND archived_order.restored_at IS NOT NULL
                JOIN archive_candidate_orders candidate
                  ON candidate.order_id = archived_order.order_id
                """, Map.of());
        jdbc.update("""
                DELETE archived_row
                FROM archive_next_order_requests archived_row
                JOIN archive_orders archived_order
                  ON archived_order.order_id = archived_row.source_order_id
                 AND archived_order.restored_at IS NOT NULL
                JOIN archive_candidate_orders candidate
                  ON candidate.order_id = archived_order.order_id
                """, Map.of());
        jdbc.update("""
                DELETE archived_row
                FROM archive_zp archived_row
                JOIN archive_orders archived_order
                  ON archived_order.order_id = archived_row.zp_order
                 AND archived_order.restored_at IS NOT NULL
                JOIN archive_candidate_orders candidate
                  ON candidate.order_id = archived_order.order_id
                """, Map.of());
        jdbc.update("""
                DELETE archived_row
                FROM archive_payment_check archived_row
                JOIN archive_orders archived_order
                  ON archived_order.order_id = archived_row.check_order
                 AND archived_order.restored_at IS NOT NULL
                JOIN archive_candidate_orders candidate
                  ON candidate.order_id = archived_order.order_id
                """, Map.of());
        jdbc.update("""
                DELETE archived_detail
                FROM archive_order_details archived_detail
                JOIN archive_orders archived_order
                  ON archived_order.order_id = archived_detail.order_detail_order
                 AND archived_order.restored_at IS NOT NULL
                JOIN archive_candidate_orders candidate
                  ON candidate.order_id = archived_order.order_id
                """, Map.of());
        jdbc.update("""
                DELETE archived_order
                FROM archive_orders archived_order
                JOIN archive_candidate_orders candidate
                  ON candidate.order_id = archived_order.order_id
                WHERE archived_order.restored_at IS NOT NULL
                """, Map.of());
    }

    public ArchiveCandidateCounts countArchivedPreparedCandidates() {
        return new ArchiveCandidateCounts(
                count("""
                        SELECT COUNT(*)
                        FROM archive_orders ao
                        JOIN archive_candidate_orders co ON co.order_id = ao.order_id
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM archive_order_details aod
                        JOIN order_details od ON od.order_detail_id = aod.order_detail_id
                        JOIN archive_candidate_orders co ON co.order_id = od.order_detail_order
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM archive_reviews ar
                        JOIN order_details od ON od.order_detail_id = ar.review_order_details
                        JOIN archive_candidate_orders co ON co.order_id = od.order_detail_order
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM archive_bad_review_tasks abrt
                        JOIN archive_candidate_orders co ON co.order_id = abrt.bad_review_task_order
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM archive_next_order_requests anor
                        JOIN archive_candidate_orders co ON co.order_id = anor.source_order_id
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM archive_zp az
                        JOIN archive_candidate_orders co ON co.order_id = az.zp_order
                        """),
                count("""
                        SELECT COUNT(*)
                        FROM archive_payment_check apc
                        JOIN archive_candidate_orders co ON co.order_id = apc.check_order
                        """)
        );
    }

    public void bindPreparedContractorRewardsToArchive() {
        // The verified archive copy exists before this atomic route switch.
        // Paid-status FKs stay enforced and active earnings keep their identity.
        jdbc.update("""
                UPDATE contractor_reward_ledger ledger
                JOIN archive_candidate_orders candidate ON candidate.order_id = ledger.order_id
                JOIN archive_orders archived ON archived.order_id = candidate.order_id
                SET ledger.archived_order_id = archived.order_id
                """, Map.of());
    }

    public ArchiveCandidateCounts deletePreparedCandidatesFromLive() {
        long expectedCommonInvoices = count("SELECT COUNT(*) FROM archive_candidate_common_invoices");
        jdbc.update("""
                DELETE ref
                FROM common_invoice_payment_refs ref
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = ref.invoice_id
                """, Map.of());
        jdbc.update("""
                DELETE item
                FROM common_invoice_orders item
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = item.invoice_id
                """, Map.of());
        // The archived copy already contains the predecessor relation. Break
        // only the live self-FK inside the fully selected chain so MySQL can
        // delete parent and child rows in one verified batch.
        jdbc.update("""
                UPDATE common_invoices invoice
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = invoice.invoice_id
                SET invoice.supersedes_invoice_id = NULL
                """, Map.of());
        long deletedCommonInvoices = jdbc.update("""
                DELETE invoice
                FROM common_invoices invoice
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = invoice.invoice_id
                """, Map.of());
        if (deletedCommonInvoices != expectedCommonInvoices) {
            throw new IllegalStateException(
                    "Common invoice archive delete verification failed: selected="
                            + expectedCommonInvoices + ", deleted=" + deletedCommonInvoices
            );
        }
        long paymentCheck = jdbc.update("""
                DELETE pc
                FROM payment_check pc
                JOIN archive_candidate_orders co ON co.order_id = pc.check_order
                """, Map.of());
        long zp = jdbc.update("""
                DELETE z
                FROM zp z
                JOIN archive_candidate_orders co ON co.order_id = z.zp_order
                """, Map.of());
        long nextOrderRequests = jdbc.update("""
                DELETE nor
                FROM next_order_requests nor
                JOIN archive_candidate_orders co ON co.order_id = nor.source_order_id
                """, Map.of());
        long badReviewTasks = jdbc.update("""
                DELETE brt
                FROM bad_review_tasks brt
                JOIN archive_candidate_orders co ON co.order_id = brt.bad_review_task_order
                """, Map.of());
        long reviews = jdbc.update("""
                DELETE r
                FROM reviews r
                JOIN order_details od ON od.order_detail_id = r.review_order_details
                JOIN archive_candidate_orders co ON co.order_id = od.order_detail_order
                """, Map.of());
        long orderDetails = jdbc.update("""
                DELETE od
                FROM order_details od
                JOIN archive_candidate_orders co ON co.order_id = od.order_detail_order
                """, Map.of());
        long orders = jdbc.update("""
                DELETE o
                FROM orders o
                JOIN archive_candidate_orders co ON co.order_id = o.order_id
                """, Map.of());

        return new ArchiveCandidateCounts(
                orders,
                orderDetails,
                reviews,
                badReviewTasks,
                nextOrderRequests,
                zp,
                paymentCheck
        );
    }

    private void verifyPreparedCommonInvoiceCopy() {
        long selectedInvoices = count("SELECT COUNT(*) FROM archive_candidate_common_invoices");
        long archivedInvoices = count("""
                SELECT COUNT(*)
                FROM archive_common_invoices archived
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = archived.invoice_id
                """);
        long selectedItems = count("""
                SELECT COUNT(*)
                FROM common_invoice_orders item
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = item.invoice_id
                """);
        long archivedItems = count("""
                SELECT COUNT(*)
                FROM archive_common_invoice_orders archived
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = archived.invoice_id
                """);
        long selectedRefs = count("""
                SELECT COUNT(*)
                FROM common_invoice_payment_refs ref
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = ref.invoice_id
                """);
        long archivedRefs = count("""
                SELECT COUNT(*)
                FROM archive_common_invoice_payment_refs archived
                JOIN archive_candidate_common_invoices candidate
                  ON candidate.invoice_id = archived.invoice_id
                """);
        if (selectedInvoices != archivedInvoices
                || selectedItems != archivedItems
                || selectedRefs != archivedRefs) {
            throw new IllegalStateException(
                    "Common invoice archive copy verification failed: invoices="
                            + selectedInvoices + "/" + archivedInvoices
                            + ", items=" + selectedItems + "/" + archivedItems
                            + ", paymentRefs=" + selectedRefs + "/" + archivedRefs
            );
        }
    }

    public void completeArchiveBatch(
            Long batchId,
            LocalDateTime finishedAt,
            ArchiveCandidateCounts archived,
            ArchiveCandidateCounts deleted,
            String message
    ) {
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("batchId", batchId)
                .addValue("finishedAt", finishedAt)
                .addValue("ordersArchived", archived.orders())
                .addValue("orderDetailsArchived", archived.orderDetails())
                .addValue("reviewsArchived", archived.reviews())
                .addValue("badReviewTasksArchived", archived.badReviewTasks())
                .addValue("nextOrderRequestsArchived", archived.nextOrderRequests())
                .addValue("zpArchived", archived.zp())
                .addValue("paymentCheckArchived", archived.paymentCheck())
                .addValue("message", trim(message + "; deleted=" + deleted, 1000));

        jdbc.update("""
                UPDATE archive_batches
                SET finished_at = :finishedAt,
                    status = 'COMPLETED',
                    orders_archived = :ordersArchived,
                    order_details_archived = :orderDetailsArchived,
                    reviews_archived = :reviewsArchived,
                    bad_review_tasks_archived = :badReviewTasksArchived,
                    next_order_requests_archived = :nextOrderRequestsArchived,
                    zp_archived = :zpArchived,
                    payment_check_archived = :paymentCheckArchived,
                    message = :message
                WHERE archive_batch_id = :batchId
                """, params);
    }

    public List<ArchiveBatchSummary> findLatestBatches(int limit) {
        return jdbc.query("""
                SELECT
                    archive_batch_id,
                    started_at,
                    finished_at,
                    dry_run,
                    status,
                    archive_reason,
                    retention_days,
                    orders_selected,
                    orders_archived,
                    order_details_archived,
                    reviews_archived,
                    bad_review_tasks_archived,
                    next_order_requests_archived,
                    zp_archived,
                    payment_check_archived,
                    message
                FROM archive_batches
                ORDER BY archive_batch_id DESC
                LIMIT :limit
                """, Map.of("limit", limit), batchSummaryMapper());
    }

    public ArchiveBatchSummary findBatch(Long batchId) {
        List<ArchiveBatchSummary> batches = jdbc.query("""
                SELECT
                    archive_batch_id,
                    started_at,
                    finished_at,
                    dry_run,
                    status,
                    archive_reason,
                    retention_days,
                    orders_selected,
                    orders_archived,
                    order_details_archived,
                    reviews_archived,
                    bad_review_tasks_archived,
                    next_order_requests_archived,
                    zp_archived,
                    payment_check_archived,
                    message
                FROM archive_batches
                WHERE archive_batch_id = :batchId
                LIMIT 1
                """, Map.of("batchId", batchId), batchSummaryMapper());
        return batches.stream()
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Archive batch not found: " + batchId));
    }

    public List<ArchiveOrderCandidateItem> findArchivedOrdersByBatch(Long batchId, int limit) {
        return jdbc.query("""
                SELECT
                    ao.order_id,
                    ao.order_company,
                    COALESCE(ao.company_title_snapshot, c.company_title, '') AS company_title,
                    COALESCE(ao.company_phone_snapshot, c.company_phone, '') AS company_phone,
                    COALESCE(ao.company_city_snapshot, c.company_city, city.city_title, '') AS company_city,
                    COALESCE(ao.filial_title_snapshot, f.filial_title, '') AS filial_title,
                    COALESCE(s.order_status_title, '') AS order_status_title,
                    ao.order_sum,
                    ao.order_amount,
                    ao.order_counter,
                    COALESCE(ao.manager_name_snapshot, mu.fio, mu.username, '') AS manager_name,
                    COALESCE(ao.worker_name_snapshot, wu.fio, wu.username, '') AS worker_name,
                    ao.order_created,
                    ao.order_changed,
                    ao.order_pay_day,
                    COALESCE(ao.order_pay_day, ao.order_changed, ao.order_created) AS candidate_date,
                    (
                        SELECT COUNT(*)
                        FROM archive_order_details aod
                        WHERE aod.order_detail_order = ao.order_id
                    ) AS order_details_count,
                    (
                        SELECT COUNT(*)
                        FROM archive_reviews ar
                        JOIN archive_order_details aod ON aod.order_detail_id = ar.review_order_details
                        WHERE aod.order_detail_order = ao.order_id
                    ) AS reviews_count
                FROM archive_orders ao
                LEFT JOIN companies c ON c.company_id = ao.order_company
                LEFT JOIN filial f ON f.filial_id = ao.order_filial
                LEFT JOIN cities city ON city.city_id = f.city_id
                LEFT JOIN order_statuses s ON s.order_status_id = ao.order_status
                LEFT JOIN managers m ON m.manager_id = ao.order_manager
                LEFT JOIN users mu ON mu.id = m.user_id
                LEFT JOIN workers w ON w.worker_id = ao.order_worker
                LEFT JOIN users wu ON wu.id = w.user_id
                WHERE ao.archive_batch_id = :batchId
                ORDER BY ao.order_id
                LIMIT :limit
                """, Map.of("batchId", batchId, "limit", limit), (rs, rowNum) -> candidateItem(rs));
    }

    public boolean tryAcquireArchiveLock(String lockName, int timeoutSeconds) {
        Long acquired = jdbc.queryForObject("""
                SELECT GET_LOCK(:lockName, :timeoutSeconds)
                """, Map.of("lockName", lockName, "timeoutSeconds", timeoutSeconds), Long.class);
        return acquired != null && acquired == 1L;
    }

    public void releaseArchiveLock(String lockName) {
        jdbc.queryForObject("SELECT RELEASE_LOCK(:lockName)", Map.of("lockName", lockName), Long.class);
    }

    public ArchiveLockStatus lockStatus(String lockName) {
        Long ownerConnectionId = jdbc.queryForObject(
                "SELECT IS_USED_LOCK(:lockName)",
                Map.of("lockName", lockName),
                Long.class
        );
        Long currentConnectionId = jdbc.queryForObject("SELECT CONNECTION_ID()", Map.of(), Long.class);
        return new ArchiveLockStatus(
                lockName,
                ownerConnectionId != null,
                ownerConnectionId,
                ownerConnectionId != null && ownerConnectionId.equals(currentConnectionId)
        );
    }

    private MapSqlParameterSource candidateParams(LocalDate cutoffDate, int batchLimit) {
        return new MapSqlParameterSource()
                .addValue("cutoffDate", cutoffDate)
                .addValue("batchLimit", batchLimit);
    }

    private MapSqlParameterSource archiveParams(Long batchId, LocalDateTime archivedAt, String archiveReason) {
        return new MapSqlParameterSource()
                .addValue("batchId", batchId)
                .addValue("archivedAt", archivedAt)
                .addValue("archiveReason", archiveReason);
    }

    private long count(String sql) {
        Long value = jdbc.queryForObject(sql, Map.of(), Long.class);
        return value == null ? 0L : value;
    }

    private void copyOrders(MapSqlParameterSource params) {
        List<String> columns = commonColumns("orders", "archive_orders");
        String archiveColumns = quoteList(columns) + """
                , archived_at, archive_reason, archive_batch_id,
                  company_title_snapshot, company_phone_snapshot, company_city_snapshot,
                  filial_title_snapshot, manager_name_snapshot, worker_name_snapshot
                """;
        String selectColumns = selectList("o", columns) + """
                , :archivedAt, :archiveReason, :batchId,
                  c.company_title,
                  c.company_phone,
                  COALESCE(city.city_title, c.company_city),
                  f.filial_title,
                  manager_user.fio,
                  worker_user.fio
                """;

        jdbc.update("""
                INSERT IGNORE INTO archive_orders (
                """ + archiveColumns + """
                )
                SELECT
                """ + selectColumns + """
                FROM orders o
                JOIN archive_candidate_orders co ON co.order_id = o.order_id
                LEFT JOIN companies c ON c.company_id = o.order_company
                LEFT JOIN filial f ON f.filial_id = o.order_filial
                LEFT JOIN cities city ON city.city_id = f.city_id
                LEFT JOIN managers m ON m.manager_id = o.order_manager
                LEFT JOIN users manager_user ON manager_user.id = m.user_id
                LEFT JOIN workers w ON w.worker_id = o.order_worker
                LEFT JOIN users worker_user ON worker_user.id = w.user_id
                """, params);
    }

    void copyReviews(MapSqlParameterSource params) {
        List<String> columns = commonColumns("reviews", "archive_reviews");
        String archiveColumns = quoteList(columns) + """
                , archived_at, archive_reason, archive_batch_id,
                  review_filial_title_snapshot
                """;
        String selectColumns = selectList("r", columns) + """
                , :archivedAt, :archiveReason, :batchId,
                  COALESCE(
                      NULLIF(TRIM(review_filial.filial_title), ''),
                      CASE
                          WHEN r.review_filial IS NULL OR r.review_filial = o.order_filial
                              THEN NULLIF(TRIM(order_filial.filial_title), '')
                          ELSE NULL
                      END,
                      ''
                  )
                """;

        jdbc.update("""
                INSERT IGNORE INTO archive_reviews (
                """ + archiveColumns + """
                )
                SELECT
                """ + selectColumns + """
                FROM reviews r
                JOIN order_details od ON od.order_detail_id = r.review_order_details
                JOIN orders o ON o.order_id = od.order_detail_order
                JOIN archive_candidate_orders co ON co.order_id = o.order_id
                LEFT JOIN filial review_filial ON review_filial.filial_id = r.review_filial
                LEFT JOIN filial order_filial ON order_filial.filial_id = o.order_filial
                """, params);
    }

    private void copyTable(
            String sourceTable,
            String archiveTable,
            String sourceAlias,
            String fromClause,
            MapSqlParameterSource params
    ) {
        List<String> columns = commonColumns(sourceTable, archiveTable);
        String sql = "INSERT IGNORE INTO " + archiveTable
                + " (" + quoteList(columns) + ", archived_at, archive_reason, archive_batch_id) "
                + "SELECT " + selectList(sourceAlias, columns) + ", :archivedAt, :archiveReason, :batchId "
                + fromClause;
        jdbc.update(sql, params);
    }

    private List<String> commonColumns(String sourceTable, String archiveTable) {
        return jdbc.queryForList("""
                        SELECT source_cols.COLUMN_NAME
                        FROM INFORMATION_SCHEMA.COLUMNS source_cols
                        JOIN INFORMATION_SCHEMA.COLUMNS archive_cols
                          ON archive_cols.TABLE_SCHEMA = source_cols.TABLE_SCHEMA
                         AND archive_cols.TABLE_NAME = :archiveTable
                         AND archive_cols.COLUMN_NAME = source_cols.COLUMN_NAME
                        WHERE source_cols.TABLE_SCHEMA = DATABASE()
                          AND source_cols.TABLE_NAME = :sourceTable
                          AND COALESCE(source_cols.GENERATION_EXPRESSION, '') = ''
                          AND COALESCE(archive_cols.GENERATION_EXPRESSION, '') = ''
                        ORDER BY source_cols.ORDINAL_POSITION
                        """,
                Map.of(
                        "sourceTable", sourceTable,
                        "archiveTable", archiveTable
                ),
                String.class
        ).stream()
                .filter(column -> !ARCHIVE_METADATA_COLUMNS.contains(column))
                .map(this::safeIdentifier)
                .toList();
    }

    private String quoteList(List<String> columns) {
        return columns.stream()
                .map(column -> "`" + column + "`")
                .reduce((left, right) -> left + ", " + right)
                .orElseThrow(() -> new IllegalStateException("No columns available for archive copy"));
    }

    private String selectList(String alias, List<String> columns) {
        String prefix = safeIdentifier(alias);
        return columns.stream()
                .map(column -> prefix + ".`" + column + "`")
                .reduce((left, right) -> left + ", " + right)
                .orElseThrow(() -> new IllegalStateException("No columns available for archive copy"));
    }

    private String safeIdentifier(String identifier) {
        if (!StringUtils.hasText(identifier) || !identifier.matches("[A-Za-z0-9_]+")) {
            throw new IllegalStateException("Unsafe SQL identifier: " + identifier);
        }
        return identifier;
    }

    private RowMapper<ArchiveBatchSummary> batchSummaryMapper() {
        return (rs, rowNum) -> new ArchiveBatchSummary(
                rs.getLong("archive_batch_id"),
                toLocalDateTime(rs.getTimestamp("started_at")),
                toLocalDateTime(rs.getTimestamp("finished_at")),
                rs.getBoolean("dry_run"),
                rs.getString("status"),
                rs.getString("archive_reason"),
                rs.getInt("retention_days"),
                rs.getLong("orders_selected"),
                rs.getLong("orders_archived"),
                rs.getLong("order_details_archived"),
                rs.getLong("reviews_archived"),
                rs.getLong("bad_review_tasks_archived"),
                rs.getLong("next_order_requests_archived"),
                rs.getLong("zp_archived"),
                rs.getLong("payment_check_archived"),
                rs.getString("message")
        );
    }

    private ArchiveOrderCandidateItem candidateItem(ResultSet rs) throws SQLException {
        return new ArchiveOrderCandidateItem(
                rowLong(rs, "order_id"),
                rowLong(rs, "order_company"),
                safeString(rs.getString("company_title")),
                safeString(rs.getString("company_phone")),
                safeString(rs.getString("company_city")),
                safeString(rs.getString("filial_title")),
                safeString(rs.getString("order_status_title")),
                rowBigDecimal(rs, "order_sum"),
                rowInteger(rs, "order_amount"),
                rowInteger(rs, "order_counter"),
                safeString(rs.getString("manager_name")),
                safeString(rs.getString("worker_name")),
                rowLocalDate(rs, "order_created"),
                rowLocalDate(rs, "order_changed"),
                rowLocalDate(rs, "order_pay_day"),
                rowLocalDate(rs, "candidate_date"),
                rowLong(rs, "order_details_count", 0L),
                rowLong(rs, "reviews_count", 0L)
        );
    }

    private LocalDateTime toLocalDateTime(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toLocalDateTime();
    }

    private String trim(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private Long rowLong(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        return value instanceof Number number ? number.longValue() : null;
    }

    private long rowLong(ResultSet rs, String column, long fallback) throws SQLException {
        Long value = rowLong(rs, column);
        return value == null ? fallback : value;
    }

    private Integer rowInteger(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        return value instanceof Number number ? number.intValue() : null;
    }

    private BigDecimal rowBigDecimal(ResultSet rs, String column) throws SQLException {
        BigDecimal value = rs.getBigDecimal(column);
        return value == null ? BigDecimal.ZERO : value;
    }

    private LocalDate rowLocalDate(ResultSet rs, String column) throws SQLException {
        java.sql.Date value = rs.getDate(column);
        return value == null ? null : value.toLocalDate();
    }

    private String safeString(String value) {
        return value == null ? "" : value;
    }
}
