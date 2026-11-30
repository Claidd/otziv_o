package com.hunt.otziv.payments.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
class PaymentLinkArchiveMySqlIntegrationTest {

    private static final long ORDER_ID = 17L;
    private static final long LINK_ID = 42L;
    private static final LocalDateTime PAID_CUTOFF = LocalDateTime.of(2026, 1, 1, 0, 0);
    private static final LocalDateTime FINAL_CUTOFF = LocalDateTime.of(2026, 1, 2, 0, 0);

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql@sha256:8b879a3959bc59adcb7281a41950d39cf8c9b3fb23b87b9b62318ce884a7c383")
            .withDatabaseName("payment_link_archive_contract")
            .withUsername("root")
            .withPassword("root");

    private JdbcTemplate jdbc;
    private PaymentLinkArchiveRepository repository;
    private TransactionTemplate transaction;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(),
                MYSQL.getUsername(),
                MYSQL.getPassword()
        );
        initializeSchema(dataSource);
        new JdbcTemplate(dataSource).execute("ALTER TABLE payment_links ADD paper_bank_document_id CHAR(36) NULL");
        jdbc = new JdbcTemplate(dataSource);
        repository = new PaymentLinkArchiveRepository(new NamedParameterJdbcTemplate(dataSource));
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        jdbc.update("INSERT INTO orders (order_id) VALUES (?)", ORDER_ID);
    }

    @Test void bankDocumentBindingCannotBeLostByDeletingOrArchivingItsPaymentSource() {
        insertOldLink(LINK_ID,"CREATED");
        jdbc.update("UPDATE payment_links SET paper_bank_document_id=? WHERE id=?","a".repeat(36),LINK_ID);
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();
        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF,FINAL_CUTOFF,10)).isEmpty();
        jdbc.update("UPDATE payment_links SET status='CONFIRMED' WHERE id=?",LINK_ID);
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();
        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF,FINAL_CUTOFF,10)).isEmpty();
    }

    @Test
    void waitsForPaymentOrderLockThenRevalidatesSnapshotWithoutDeadlockOrDelete() throws Exception {
        insertOldLink(LINK_ID, "CONFIRMED");
        List<Long> snapshotIds = repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10);
        assertThat(snapshotIds).containsExactly(LINK_ID);

        CountDownLatch paymentUpdatedAndHoldingLocks = new CountDownLatch(1);
        CountDownLatch releasePayment = new CountDownLatch(1);
        CountDownLatch archiveAboutToLockOrder = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CompletableFuture<Void> payment = CompletableFuture.runAsync(() -> transaction.execute(status -> {
                jdbc.queryForObject(
                        "SELECT order_id FROM orders WHERE order_id = ? FOR UPDATE",
                        Long.class,
                        ORDER_ID
                );
                jdbc.update("UPDATE payment_links SET status = 'INITIATED' WHERE id = ?", LINK_ID);
                paymentUpdatedAndHoldingLocks.countDown();
                await(releasePayment, "payment release");
                return null;
            }), executor);
            await(paymentUpdatedAndHoldingLocks, "payment transaction update");

            CompletableFuture<List<Long>> archive = CompletableFuture.supplyAsync(
                    () -> transaction.execute(status -> {
                        List<Long> orderIds = repository.findOrderIdsForPaymentLinkIds(snapshotIds);
                        archiveAboutToLockOrder.countDown();
                        assertThat(repository.lockOrderIdsForArchive(orderIds)).containsExactly(ORDER_ID);
                        return repository.findArchiveCandidateIdsForUpdate(
                                snapshotIds,
                                orderIds,
                                PAID_CUTOFF,
                                FINAL_CUTOFF
                        );
                    }),
                    executor
            );
            await(archiveAboutToLockOrder, "archive order-lock attempt");

            assertThatThrownBy(() -> archive.get(300, TimeUnit.MILLISECONDS))
                    .isInstanceOf(TimeoutException.class);
            releasePayment.countDown();

            payment.get(10, TimeUnit.SECONDS);
            assertThat(archive.get(10, TimeUnit.SECONDS)).isEmpty();
            assertThat(jdbc.queryForObject(
                    "SELECT status FROM payment_links WHERE id = ?",
                    String.class,
                    LINK_ID
            )).isEqualTo("INITIATED");
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM payment_links WHERE id = ?",
                    Integer.class,
                    LINK_ID
            )).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                    "SELECT COUNT(*) FROM archive_payment_links WHERE id = ?",
                    Integer.class,
                    LINK_ID
            )).isZero();
        } finally {
            releasePayment.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void candidateQueryExcludesNonTerminalStatusesWithoutNoncesAndSelectsOldConfirmed() {
        List<String> blockedStatuses = List.of(
                "INITIATED",
                "AUTHORIZED",
                "AMOUNT_MISMATCH",
                "PARTIAL_REVERSED",
                "PARTIAL_REFUNDED",
                "WAITING_MANUAL_PAYMENT",
                "MANUAL_REPORTED"
        );
        long id = 100L;
        for (String status : blockedStatuses) {
            insertOldLink(id++, status);
        }
        long confirmedId = id;
        insertOldLink(confirmedId, "CONFIRMED");

        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 100))
                .containsExactly(confirmedId);
    }

    @Test
    void expiredClaimOnRefundedLinkIsCleanedAfterCanonicalLocksAndNoLongerBlocksDelete() {
        insertOldLink(LINK_ID, "REFUNDED");
        insertNotificationClaim(LINK_ID, false);

        List<Long> snapshotIds = repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10);
        assertThat(snapshotIds).containsExactly(LINK_ID);
        List<Long> orderIds = repository.findOrderIdsForPaymentLinkIds(snapshotIds);

        transaction.execute(status -> {
            assertThat(repository.lockOrderIdsForArchive(orderIds)).containsExactly(ORDER_ID);
            List<Long> lockedIds = repository.findArchiveCandidateIdsForUpdate(
                    snapshotIds,
                    orderIds,
                    PAID_CUTOFF,
                    FINAL_CUTOFF
            );
            assertThat(lockedIds).containsExactly(LINK_ID);
            assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();
            assertThat(repository.deleteExpiredIneligibleNotificationClaimsForLockedPaymentLinks(lockedIds))
                    .isEqualTo(1);
            assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isFalse();
            jdbc.update("INSERT INTO archive_payment_links (id) VALUES (?)", LINK_ID);
            assertThat(repository.deleteLiveIds(lockedIds)).isEqualTo(1);
            return null;
        });

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_success_notification_retry_claims WHERE payment_link_id = ?",
                Integer.class,
                LINK_ID
        )).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_links WHERE id = ?",
                Integer.class,
                LINK_ID
        )).isZero();
    }

    @Test
    void liveClaimRemainsADeleteBlockerEvenWhenRefundedLinkIsOtherwiseEligible() {
        insertOldLink(LINK_ID, "REFUNDED");
        insertNotificationClaim(LINK_ID, true);

        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).isEmpty();
        transaction.execute(status -> {
            assertThat(repository.lockOrderIdsForArchive(List.of(ORDER_ID))).containsExactly(ORDER_ID);
            List<Long> lockedIds = repository.findLiveIdsByOrderIdForUpdate(ORDER_ID);
            assertThat(lockedIds).containsExactly(LINK_ID);
            assertThat(repository.deleteExpiredIneligibleNotificationClaimsForLockedPaymentLinks(lockedIds))
                    .isZero();
            assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();
            jdbc.update("INSERT INTO archive_payment_links (id) VALUES (?)", LINK_ID);
            assertThat(repository.deleteLiveIds(lockedIds)).isZero();
            return null;
        });

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_success_notification_retry_claims WHERE payment_link_id = ?",
                Integer.class,
                LINK_ID
        )).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_links WHERE id = ?",
                Integer.class,
                LINK_ID
        )).isEqualTo(1);
    }

    @Test
    void expiredClaimForStillRetryableConfirmedLinkIsPreservedForReclaim() {
        insertOldLink(LINK_ID, "CONFIRMED");
        jdbc.update("""
                UPDATE payment_links
                SET payment_success_notification_retry_eligible = 1,
                    payment_success_notified_at = NULL
                WHERE id = ?
                """, LINK_ID);
        insertNotificationClaim(LINK_ID, false);

        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).isEmpty();
        transaction.execute(status -> {
            assertThat(repository.lockOrderIdsForArchive(List.of(ORDER_ID))).containsExactly(ORDER_ID);
            List<Long> lockedIds = repository.findLiveIdsByOrderIdForUpdate(ORDER_ID);
            assertThat(repository.deleteExpiredIneligibleNotificationClaimsForLockedPaymentLinks(lockedIds))
                    .isZero();
            assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();
            return null;
        });

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_success_notification_retry_claims WHERE payment_link_id = ?",
                Integer.class,
                LINK_ID
        )).isEqualTo(1);
    }

    @Test
    void manualReturnReconciliationMarkerKeepsFinancialEvidenceLive() {
        insertOldLink(LINK_ID, "REFUNDED");
        jdbc.update("""
                UPDATE payment_links
                SET return_recovery_processed_at = CURRENT_TIMESTAMP(6),
                    return_recovery_outcome = 'MANUAL_RECONCILIATION',
                    last_error = 'payment_return_manual_reconciliation: legacy snapshot'
                WHERE id = ?
                """, LINK_ID);

        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).isEmpty();
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();

        jdbc.update("""
                UPDATE payment_links
                SET return_recovery_outcome = 'APPLIED_MANUALLY',
                    return_recovery_resolved_at = CURRENT_TIMESTAMP(6),
                    return_recovery_resolved_by = 'owner@test',
                    return_recovery_resolution_reason = 'Сверено по выписке'
                WHERE id = ?
                """, LINK_ID);

        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10))
                .containsExactly(LINK_ID);
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isFalse();
    }

    /**
     * Every card transfer carries receipt_status PENDING from its creation and nobody ever marked a receipt; until
     * 30.11.2026 that alone kept the transfer, paid or closed, and through it the whole order out of the archive.
     */
    @Test
    void theRetiredReceiptMarkHoldsNeitherAPaidTransferNorAClosedInstruction() {
        insertOldLink(LINK_ID, "CONFIRMED");
        insertOldLink(LINK_ID + 1, "EXPIRED");
        insertOldLink(LINK_ID + 2, "CANCELED");
        jdbc.update("""
                UPDATE payment_links SET receipt_status = 'PENDING', payment_method = 'MANUAL_MOBILE_BANK'
                WHERE id IN (?, ?, ?)
                """, LINK_ID, LINK_ID + 1, LINK_ID + 2);

        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10))
                .containsExactlyInAnyOrder(LINK_ID, LINK_ID + 1, LINK_ID + 2);
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isFalse();

        // The other fences still hold such a row: an unfinished card payment keeps it, and its order, live.
        jdbc.update("UPDATE payment_links SET last_error = 'manual_card_payment_pending: wait' WHERE id = ?", LINK_ID);
        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10))
                .containsExactlyInAnyOrder(LINK_ID + 1, LINK_ID + 2);
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();
    }

    @Test
    void preparedRouteDecidedByLiveRoutingDoesNotHoldTheArchive() {
        // Since 24.08.2026 live routing writes the LIVE decision and never a SHADOW row; requiring SHADOW stopped
        // every nightly order archive from 23.11.2026 on.
        insertOldLink(LINK_ID, "CONFIRMED");
        jdbc.update("""
                UPDATE payment_links SET shadow_route_generation = 'route-g1',
                    shadow_route_prepared_at = '2025-01-01 00:00:00.000000' WHERE id = ?
                """, LINK_ID);
        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).isEmpty();
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();

        // A decision for another generation is still no decision for this route.
        jdbc.update("""
                INSERT INTO contractor_payment_allocations
                    (mode, source_type, source_id, source_generation_snapshot, attempt_no, status, last_reconciled_at)
                VALUES ('LIVE', 'PAYMENT_LINK', ?, 'route-g0', 1, 'CONFIRMED', '2025-01-02 00:00:00.000000')
                """, LINK_ID);
        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).isEmpty();

        jdbc.update("UPDATE contractor_payment_allocations SET source_generation_snapshot = 'route-g1' WHERE source_id = ?", LINK_ID);
        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).containsExactly(LINK_ID);
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isFalse();
    }

    /**
     * A card transfer confirmed against a bank link is a separate evidence row that inherits the frozen recipient
     * intent of the bank link; the ledger records the attribution under the original link and the evidence row
     * (production pair 6871/6932). Looking it up by the evidence row's own id held every such transfer forever and
     * would have stopped the nightly order archive again from about 7.12.2026.
     */
    @Test
    void frozenRecipientOfAnAttributedEvidenceRowNoLongerHoldsTheArchive() {
        insertOldLink(LINK_ID, "CANCELED");
        insertOldLink(LINK_ID + 1, "CONFIRMED");
        jdbc.update("""
                UPDATE payment_links SET manual_actual_recipient_frozen_at = '2025-01-01 00:00:00.000000'
                WHERE id IN (?, ?)
                """, LINK_ID, LINK_ID + 1);
        jdbc.update("""
                UPDATE payment_links SET payment_method = 'MANUAL_MOBILE_BANK', contractor_evidence_original_link_id = ?
                WHERE id = ?
                """, LINK_ID, LINK_ID + 1);
        jdbc.update("UPDATE payment_links SET payment_method = 'BANK_FORM' WHERE id = ?", LINK_ID);

        // No attribution yet: both rows wait for the accounting decision.
        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).isEmpty();
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();

        jdbc.update("""
                INSERT INTO contractor_actual_payment_attributions (source_kind, source_id, evidence_id)
                VALUES ('PAYMENT_LINK', ?, ?)
                """, LINK_ID, LINK_ID + 1);
        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10))
                .containsExactlyInAnyOrder(LINK_ID, LINK_ID + 1);
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isFalse();
    }

    /** The corrected key releases nothing else: an attribution of another evidence row or another link never counts. */
    @Test
    void frozenRecipientWithoutItsOwnAttributionStillHoldsTheArchive() {
        insertOldLink(LINK_ID, "CONFIRMED");
        insertOldLink(LINK_ID + 1, "CONFIRMED");
        jdbc.update("""
                UPDATE payment_links SET manual_actual_recipient_frozen_at = '2025-01-01 00:00:00.000000',
                    payment_method = 'MANUAL_MOBILE_BANK', contractor_evidence_original_link_id = ?
                WHERE id = ?
                """, LINK_ID + 50, LINK_ID);
        // A paid link with a frozen intent and no attribution at all (production link 7619, SBP QR).
        jdbc.update("""
                UPDATE payment_links SET manual_actual_recipient_frozen_at = '2025-01-01 00:00:00.000000',
                    payment_method = 'SBP_QR'
                WHERE id = ?
                """, LINK_ID + 1);
        jdbc.update("""
                INSERT INTO contractor_actual_payment_attributions (source_kind, source_id, evidence_id)
                VALUES ('PAYMENT_LINK', ?, ?), ('PAYMENT_LINK', ?, ?), ('COMMON_INVOICE', ?, ?)
                """, LINK_ID + 50, LINK_ID + 99, LINK_ID + 77, LINK_ID, LINK_ID + 1, LINK_ID + 1);

        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).isEmpty();
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();

        // The paid link is released by an attribution of the link itself.
        jdbc.update("""
                INSERT INTO contractor_actual_payment_attributions (source_kind, source_id, evidence_id)
                VALUES ('PAYMENT_LINK', ?, ?)
                """, LINK_ID + 1, LINK_ID + 1);
        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).containsExactly(LINK_ID + 1);
    }

    @Test
    void activePaymentCheckKeepsExactSourceLiveUntilFinancialCycleCloses() {
        insertOldLink(LINK_ID, "REFUNDED");
        jdbc.update("""
                INSERT INTO payment_check (check_id, check_payment_link, check_active)
                VALUES (81, ?, 1)
                """, LINK_ID);
        jdbc.update("INSERT INTO archive_payment_links (id) VALUES (?)", LINK_ID);

        assertThat(repository.findArchiveCandidateIds(PAID_CUTOFF, FINAL_CUTOFF, 10)).isEmpty();
        assertThat(repository.hasLiveArchiveBlockerForOrder(ORDER_ID)).isTrue();
        assertThat(repository.deleteLiveIds(List.of(LINK_ID))).isZero();

        jdbc.update("UPDATE payment_check SET check_active = 0 WHERE check_id = 81");
        assertThat(repository.deleteLiveIds(List.of(LINK_ID))).isEqualTo(1);
    }

    @Test
    void preparedPaidOrderArchiveCopiesAndDeletesExactActiveCheckSourceAtomically() {
        insertOldLink(LINK_ID, "REFUNDED");
        jdbc.update("UPDATE payment_links SET provider_payment_type = 'digitalRuble' WHERE id = ?", LINK_ID);
        jdbc.update("""
                INSERT INTO payment_check (check_id, check_payment_link, check_active)
                VALUES (81, ?, 1)
                """, LINK_ID);

        assertThat(repository.archivePreparedOrderIds(
                List.of(LINK_ID),
                LocalDateTime.of(2026, 1, 1, 0, 0),
                "paid order archive",
                9L
        )).isEqualTo(1);
        assertThat(repository.deletePreparedOrderLiveIds(List.of(LINK_ID))).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM archive_payment_links WHERE id = ?",
                Integer.class,
                LINK_ID
        )).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT provider_payment_type FROM archive_payment_links WHERE id = ?",
                String.class,
                LINK_ID
        )).isEqualTo("digitalRuble");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM payment_links WHERE id = ?",
                Integer.class,
                LINK_ID
        )).isZero();
    }

    @Test
    void preparedRearchiveReplacesRestoredSourceSnapshotInsteadOfKeepingStaleMarker() {
        insertOldLink(LINK_ID, "REFUNDED");
        jdbc.update("""
                INSERT INTO payment_check (check_id, check_payment_link, check_active)
                VALUES (81, ?, 1)
                """, LINK_ID);
        assertThat(repository.archivePreparedOrderIds(
                List.of(LINK_ID),
                LocalDateTime.of(2026, 1, 1, 0, 0),
                "first archive",
                8L
        )).isEqualTo(1);

        jdbc.update("""
                UPDATE payment_links
                SET status = 'CANCELED',
                    return_recovery_processed_at = CURRENT_TIMESTAMP(6),
                    return_recovery_payment_check_id = 81,
                    return_recovery_outcome = 'APPLIED'
                WHERE id = ?
                """, LINK_ID);

        assertThat(repository.deleteArchivedSnapshotsForPreparedRearchive(List.of(LINK_ID))).isEqualTo(1);
        assertThat(repository.archivePreparedOrderIds(
                List.of(LINK_ID),
                LocalDateTime.of(2026, 2, 1, 0, 0),
                "rearchive",
                9L
        )).isEqualTo(1);
        assertThat(jdbc.queryForObject(
                "SELECT status FROM archive_payment_links WHERE id = ?",
                String.class,
                LINK_ID
        )).isEqualTo("CANCELED");
        assertThat(jdbc.queryForObject(
                "SELECT return_recovery_outcome FROM archive_payment_links WHERE id = ?",
                String.class,
                LINK_ID
        )).isEqualTo("APPLIED");
    }

    @Test
    void allLiveAndArchiveContractorRouteConstraintsRejectPlaintextCommentSnapshots() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO payment_links (
                    id,
                    order_id,
                    status,
                    payment_method,
                    manual_source,
                    manual_comment,
                    receipt_status,
                    payment_success_notification_retry_eligible,
                    created_at,
                    updated_at
                ) VALUES (?, ?, 'WAITING_MANUAL_PAYMENT', 'MANUAL_MOBILE_BANK',
                          'CONTRACTOR_PAYMENT_PROFILE', 'Комментарий с персональными данными',
                          'PENDING', 0, CURRENT_TIMESTAMP(6), CURRENT_TIMESTAMP(6))
                """, LINK_ID, ORDER_ID))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO archive_payment_links (
                    id, manual_source, manual_comment
                ) VALUES (?, 'CONTRACTOR_PAYMENT_PROFILE', 'Архивный персональный комментарий')
                """, LINK_ID + 1))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO common_invoices (
                    invoice_id, payment_route_manual_source, payment_route_manual_comment
                ) VALUES (?, 'CONTRACTOR_PAYMENT_PROFILE', 'Комментарий общего счёта')
                """, LINK_ID + 2))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO archive_common_invoices (
                    invoice_id, payment_route_manual_source, payment_route_manual_comment
                ) VALUES (?, 'CONTRACTOR_PAYMENT_PROFILE', 'Архивный комментарий общего счёта')
                """, LINK_ID + 3))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO common_invoices (
                    invoice_id, payment_route_manual_source, payment_route_instruction_text
                ) VALUES (?, 'CONTRACTOR_PAYMENT_PROFILE', 'Перевести по персональным реквизитам')
                """, LINK_ID + 4))
                .isInstanceOf(Exception.class);
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO archive_common_invoices (
                    invoice_id, payment_route_manual_source, payment_route_instruction_text
                ) VALUES (?, 'CONTRACTOR_PAYMENT_PROFILE', 'Архивная инструкция с реквизитами')
                """, LINK_ID + 5))
                .isInstanceOf(Exception.class);
    }

    private void insertOldLink(long id, String status) {
        jdbc.update("""
                INSERT INTO payment_links (
                    id,
                    order_id,
                    status,
                    receipt_status,
                    payment_success_notification_retry_eligible,
                    created_at,
                    updated_at,
                    paid_at
                ) VALUES (?, ?, ?, 'DONE', 0, '2025-01-01 00:00:00.000000',
                          '2025-01-01 00:00:00.000000', '2025-01-01 00:00:00.000000')
                """, id, ORDER_ID, status);
    }

    private void insertNotificationClaim(long paymentLinkId, boolean live) {
        jdbc.update("""
                INSERT INTO payment_success_notification_retry_claims (
                    payment_link_id,
                    processing_token,
                    processing_owner,
                    processing_started_at,
                    processing_lease_until
                ) VALUES (
                    ?,
                    '00000000-0000-0000-0000-000000000042',
                    'test-node',
                    TIMESTAMPADD(SECOND, -2, CURRENT_TIMESTAMP(6)),
                    TIMESTAMPADD(SECOND, ?, CURRENT_TIMESTAMP(6))
                )
                """, paymentLinkId, live ? 60 : -1);
    }

    private void await(CountDownLatch latch, String operation) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException(operation + " timed out");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(operation + " interrupted", exception);
        }
    }

    private void initializeSchema(DataSource dataSource) {
        JdbcTemplate setup = new JdbcTemplate(dataSource);
        setup.execute("DROP TABLE IF EXISTS payment_link_return_reconciliation_outbox");
        setup.execute("DROP TABLE IF EXISTS contractor_actual_payment_attributions");
        setup.execute("DROP TABLE IF EXISTS payment_success_notification_retry_claims");
        setup.execute("DROP TABLE IF EXISTS contractor_payment_allocation_events");
        setup.execute("DROP TABLE IF EXISTS archive_common_invoices");
        setup.execute("DROP TABLE IF EXISTS common_invoices");
        setup.execute("DROP TABLE IF EXISTS archive_payment_links");
        setup.execute("DROP TABLE IF EXISTS payment_check");
        setup.execute("DROP TABLE IF EXISTS payment_links");
        setup.execute("DROP TABLE IF EXISTS contractor_payment_allocations");
        setup.execute("DROP TABLE IF EXISTS orders");
        setup.execute("DROP TABLE IF EXISTS managers");
        setup.execute("DROP TABLE IF EXISTS users");
        setup.execute("DROP TABLE IF EXISTS companies");
        setup.execute("DROP TABLE IF EXISTS filial");
        setup.execute("""
                CREATE TABLE companies (
                    company_id BIGINT NOT NULL PRIMARY KEY,
                    company_title VARCHAR(255) NULL
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE filial (
                    filial_id BIGINT NOT NULL PRIMARY KEY,
                    filial_title VARCHAR(255) NULL
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE users (
                    id BIGINT NOT NULL PRIMARY KEY,
                    fio VARCHAR(255) NULL
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE managers (
                    manager_id BIGINT NOT NULL PRIMARY KEY,
                    user_id BIGINT NULL
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE orders (
                    order_id BIGINT NOT NULL,
                    order_company BIGINT NULL,
                    order_filial BIGINT NULL,
                    order_manager BIGINT NULL,
                    PRIMARY KEY (order_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE contractor_payment_allocations (
                    id BIGINT NOT NULL AUTO_INCREMENT,
                    mode VARCHAR(16) NOT NULL,
                    source_type VARCHAR(24) NOT NULL,
                    source_id BIGINT NOT NULL,
                    source_generation_snapshot VARCHAR(36) NULL,
                    attempt_no INT NOT NULL DEFAULT 1,
                    recipient_profile_id BIGINT NULL,
                    status VARCHAR(32) NOT NULL,
                    needs_return_amount BOOLEAN NOT NULL DEFAULT FALSE,
                    last_reconciled_at DATETIME(6) NULL,
                    reconcile_claim_token VARCHAR(36) NULL,
                    reconcile_lease_until DATETIME(6) NULL,
                    reconcile_next_retry_at DATETIME(6) NULL,
                    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    PRIMARY KEY (id),
                    CONSTRAINT uk_contractor_allocations_source_attempt
                        UNIQUE (mode, source_type, source_id, attempt_no),
                    KEY idx_contractor_allocations_source_generation
                        (mode, source_type, source_id, source_generation_snapshot),
                    KEY idx_contractor_allocations_reconcile
                        (mode, source_type, status, reconcile_next_retry_at,
                         reconcile_lease_until, last_reconciled_at, id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE payment_links (
                    id BIGINT NOT NULL,
                    order_id BIGINT NOT NULL,
                    status VARCHAR(32) NOT NULL,
                    payment_method VARCHAR(32) NULL,
                    manual_source VARCHAR(32) NULL,
                    manual_phone VARCHAR(32) NULL,
                    manual_recipient_name VARCHAR(160) NULL,
                    manual_bank_name VARCHAR(120) NULL,
                    manual_comment VARCHAR(255) NULL,
                    contractor_allocation_id BIGINT NULL,
                    shadow_route_generation VARCHAR(36) NULL,
                    shadow_route_order_id BIGINT NULL,
                    shadow_route_worker_id BIGINT NULL,
                    shadow_route_worker_user_id BIGINT NULL,
                    shadow_route_manager_id BIGINT NULL,
                    shadow_route_manager_user_id BIGINT NULL,
                    shadow_route_amount_kopecks BIGINT NULL,
                    shadow_route_company_routing_allowed BOOLEAN NOT NULL DEFAULT TRUE,
                    shadow_route_prepared_at DATETIME(6) NULL,
                    contractor_evidence_original_link_id BIGINT NULL,
                    receipt_status VARCHAR(32) NULL,
                    bank_init_nonce VARCHAR(64) NULL,
                    bank_cancel_nonce VARCHAR(64) NULL,
                    bank_cancel_origin_status VARCHAR(32) NULL,
                    return_recovery_processed_at DATETIME(6) NULL,
                    return_recovery_payment_check_id BIGINT NULL,
                    return_recovery_outcome VARCHAR(32) NULL,
                    return_recovery_resolved_at DATETIME(6) NULL,
                    return_recovery_resolved_by VARCHAR(150) NULL,
                    return_recovery_resolution_reason VARCHAR(512) NULL,
                    last_error VARCHAR(1000) NULL,
                    manual_actual_recipient_frozen_at DATETIME(6) NULL,
                    payment_success_notified_at DATETIME(6) NULL,
                    payment_success_notification_retry_eligible TINYINT(1) NOT NULL DEFAULT 0,
                    created_at DATETIME(6) NOT NULL,
                    updated_at DATETIME(6) NOT NULL,
                    paid_at DATETIME(6) NULL,
                    PRIMARY KEY (id),
                    CONSTRAINT uk_payment_links_contractor_allocation
                        UNIQUE (contractor_allocation_id),
                    CONSTRAINT fk_test_payment_links_order
                        FOREIGN KEY (order_id) REFERENCES orders (order_id),
                    CONSTRAINT fk_payment_links_contractor_allocation
                        FOREIGN KEY (contractor_allocation_id)
                        REFERENCES contractor_payment_allocations (id),
                    CONSTRAINT ck_payment_links_contractor_pii_blank CHECK (
                        COALESCE(manual_source, '') <> 'CONTRACTOR_PAYMENT_PROFILE'
                        OR (
                            COALESCE(TRIM(manual_phone), '') = ''
                            AND COALESCE(TRIM(manual_recipient_name), '') = ''
                            AND COALESCE(TRIM(manual_comment), '') = ''
                        )
                    ),
                    KEY idx_payment_links_order (order_id),
                    KEY idx_payment_links_contractor_shadow_backfill (created_at, id),
                    KEY idx_payment_links_shadow_route_generation (shadow_route_generation),
                    KEY idx_payment_links_contractor_evidence_original
                        (contractor_evidence_original_link_id, id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                ALTER TABLE payment_links
                    ADD COLUMN token VARCHAR(96) NULL,
                    ADD COLUMN amount_kopecks BIGINT NULL,
                    ADD COLUMN reserved_amount_kopecks BIGINT NULL,
                    ADD COLUMN confirmed_amount_kopecks BIGINT NULL,
                    ADD COLUMN description VARCHAR(140) NULL,
                    ADD COLUMN payer_email VARCHAR(320) NULL,
                    ADD COLUMN manual_task_id BIGINT NULL,
                    ADD COLUMN manual_payment_type VARCHAR(32) NULL,
                    ADD COLUMN tbank_payment_id VARCHAR(64) NULL,
                    ADD COLUMN tbank_order_id VARCHAR(64) NULL,
                    ADD COLUMN tbank_terminal_key VARCHAR(64) NULL,
                    ADD COLUMN payment_profile_id BIGINT NULL,
                    ADD COLUMN payment_profile_code VARCHAR(64) NULL,
                    ADD COLUMN payment_profile_name VARCHAR(255) NULL,
                    ADD COLUMN payment_url VARCHAR(1024) NULL,
                    ADD COLUMN sbp_qr_payload TEXT NULL,
                    ADD COLUMN sbp_qr_image MEDIUMTEXT NULL,
                    ADD COLUMN sbp_qr_data_type VARCHAR(64) NULL,
                    ADD COLUMN sbp_qr_created_at DATETIME(6) NULL,
                    ADD COLUMN manual_payment_url VARCHAR(1024) NULL,
                    ADD COLUMN manual_payment_button_label VARCHAR(120) NULL,
                    ADD COLUMN manual_reported_at DATETIME(6) NULL,
                    ADD COLUMN manual_confirmed_by VARCHAR(150) NULL,
                    ADD COLUMN manual_confirmed_at DATETIME(6) NULL,
                    ADD COLUMN payment_success_notification_error VARCHAR(1000) NULL,
                    ADD COLUMN provider_payment_type VARCHAR(32) NULL,
                    ADD COLUMN expires_at DATETIME(6) NULL,
                    ADD COLUMN initiated_at DATETIME(6) NULL,
                    ADD COLUMN offer_consent_at DATETIME(6) NULL,
                    ADD COLUMN privacy_consent_at DATETIME(6) NULL,
                    ADD COLUMN receipt_consent_at DATETIME(6) NULL,
                    ADD COLUMN consent_ip VARCHAR(64) NULL,
                    ADD COLUMN consent_user_agent VARCHAR(512) NULL,
                    ADD COLUMN offer_document_url VARCHAR(1024) NULL,
                    ADD COLUMN privacy_document_url VARCHAR(1024) NULL,
                    ADD COLUMN receipt_consent_document_url VARCHAR(1024) NULL
                """);
        setup.execute("""
                CREATE TABLE payment_check (
                    check_id BIGINT NOT NULL,
                    check_payment_link BIGINT NULL,
                    check_active TINYINT(1) NOT NULL DEFAULT 0,
                    PRIMARY KEY (check_id),
                    KEY idx_test_payment_check_source (check_payment_link, check_active)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE contractor_payment_allocation_events (
                    id BIGINT NOT NULL AUTO_INCREMENT,
                    allocation_id BIGINT NOT NULL,
                    event_type VARCHAR(32) NOT NULL,
                    amount_kopecks BIGINT NOT NULL DEFAULT 0,
                    status_before VARCHAR(32) NULL,
                    status_after VARCHAR(32) NULL,
                    effective_at DATETIME(6) NOT NULL,
                    observed_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
                    reason VARCHAR(255) NULL,
                    external_ref VARCHAR(160) NOT NULL,
                    actor VARCHAR(150) NOT NULL DEFAULT 'system',
                    PRIMARY KEY (id),
                    CONSTRAINT uk_contractor_allocation_event_ref
                        UNIQUE (allocation_id, external_ref),
                    CONSTRAINT fk_contractor_allocation_event_allocation
                        FOREIGN KEY (allocation_id)
                        REFERENCES contractor_payment_allocations (id),
                    KEY idx_contractor_allocation_event_profile_stats
                        (event_type, effective_at, allocation_id),
                    KEY idx_contractor_allocation_event_allocation_time
                        (allocation_id, effective_at, id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE contractor_actual_payment_attributions (
                    id BIGINT NOT NULL AUTO_INCREMENT,
                    source_kind VARCHAR(32) NOT NULL,
                    source_id BIGINT NOT NULL,
                    evidence_id BIGINT NULL,
                    PRIMARY KEY (id),
                    KEY idx_test_actual_payment_source (source_kind, source_id, evidence_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE payment_link_return_reconciliation_outbox (
                    id BIGINT NOT NULL AUTO_INCREMENT,
                    payment_link_id BIGINT NOT NULL,
                    status VARCHAR(32) NOT NULL,
                    PRIMARY KEY (id),
                    KEY idx_test_return_outbox_source (payment_link_id, status)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE archive_payment_links (
                    id BIGINT NOT NULL,
                    manual_source VARCHAR(32) NULL,
                    manual_phone VARCHAR(32) NULL,
                    manual_recipient_name VARCHAR(160) NULL,
                    manual_comment VARCHAR(255) NULL,
                    return_recovery_processed_at DATETIME(6) NULL,
                    return_recovery_payment_check_id BIGINT NULL,
                    return_recovery_outcome VARCHAR(32) NULL,
                    return_recovery_resolved_at DATETIME(6) NULL,
                    return_recovery_resolved_by VARCHAR(150) NULL,
                    return_recovery_resolution_reason VARCHAR(512) NULL,
                    PRIMARY KEY (id),
                    CONSTRAINT ck_archive_payment_links_contractor_pii_blank CHECK (
                        COALESCE(manual_source, '') <> 'CONTRACTOR_PAYMENT_PROFILE'
                        OR (
                            COALESCE(TRIM(manual_phone), '') = ''
                            AND COALESCE(TRIM(manual_recipient_name), '') = ''
                            AND COALESCE(TRIM(manual_comment), '') = ''
                        )
                    )
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                ALTER TABLE archive_payment_links
                    ADD COLUMN token VARCHAR(96) NULL,
                    ADD COLUMN order_id BIGINT NULL,
                    ADD COLUMN amount_kopecks BIGINT NULL,
                    ADD COLUMN reserved_amount_kopecks BIGINT NULL,
                    ADD COLUMN confirmed_amount_kopecks BIGINT NULL,
                    ADD COLUMN description VARCHAR(140) NULL,
                    ADD COLUMN payer_email VARCHAR(320) NULL,
                    ADD COLUMN status VARCHAR(32) NULL,
                    ADD COLUMN payment_method VARCHAR(32) NULL,
                    ADD COLUMN manual_task_id BIGINT NULL,
                    ADD COLUMN manual_payment_type VARCHAR(32) NULL,
                    ADD COLUMN tbank_payment_id VARCHAR(64) NULL,
                    ADD COLUMN tbank_order_id VARCHAR(64) NULL,
                    ADD COLUMN tbank_terminal_key VARCHAR(64) NULL,
                    ADD COLUMN payment_profile_id BIGINT NULL,
                    ADD COLUMN payment_profile_code VARCHAR(64) NULL,
                    ADD COLUMN payment_profile_name VARCHAR(255) NULL,
                    ADD COLUMN contractor_allocation_id BIGINT NULL,
                    ADD COLUMN shadow_route_generation VARCHAR(36) NULL,
                    ADD COLUMN shadow_route_order_id BIGINT NULL,
                    ADD COLUMN shadow_route_worker_id BIGINT NULL,
                    ADD COLUMN shadow_route_worker_user_id BIGINT NULL,
                    ADD COLUMN shadow_route_manager_id BIGINT NULL,
                    ADD COLUMN shadow_route_manager_user_id BIGINT NULL,
                    ADD COLUMN shadow_route_amount_kopecks BIGINT NULL,
                    ADD COLUMN shadow_route_company_routing_allowed BOOLEAN NULL,
                    ADD COLUMN shadow_route_prepared_at DATETIME(6) NULL,
                    ADD COLUMN contractor_evidence_original_link_id BIGINT NULL,
                    ADD COLUMN payment_url VARCHAR(1024) NULL,
                    ADD COLUMN sbp_qr_payload TEXT NULL,
                    ADD COLUMN sbp_qr_image MEDIUMTEXT NULL,
                    ADD COLUMN sbp_qr_data_type VARCHAR(64) NULL,
                    ADD COLUMN sbp_qr_created_at DATETIME(6) NULL,
                    ADD COLUMN manual_bank_name VARCHAR(120) NULL,
                    ADD COLUMN manual_payment_url VARCHAR(1024) NULL,
                    ADD COLUMN manual_payment_button_label VARCHAR(120) NULL,
                    ADD COLUMN manual_reported_at DATETIME(6) NULL,
                    ADD COLUMN manual_confirmed_by VARCHAR(150) NULL,
                    ADD COLUMN manual_confirmed_at DATETIME(6) NULL,
                    ADD COLUMN receipt_status VARCHAR(32) NULL,
                    ADD COLUMN payment_success_notified_at DATETIME(6) NULL,
                    ADD COLUMN payment_success_notification_error VARCHAR(1000) NULL,
                    ADD COLUMN payment_success_notification_retry_eligible TINYINT(1) NULL,
                    ADD COLUMN last_error VARCHAR(1000) NULL,
                    ADD COLUMN provider_payment_type VARCHAR(32) NULL,
                    ADD COLUMN created_at DATETIME(6) NULL,
                    ADD COLUMN updated_at DATETIME(6) NULL,
                    ADD COLUMN expires_at DATETIME(6) NULL,
                    ADD COLUMN initiated_at DATETIME(6) NULL,
                    ADD COLUMN paid_at DATETIME(6) NULL,
                    ADD COLUMN offer_consent_at DATETIME(6) NULL,
                    ADD COLUMN privacy_consent_at DATETIME(6) NULL,
                    ADD COLUMN receipt_consent_at DATETIME(6) NULL,
                    ADD COLUMN consent_ip VARCHAR(64) NULL,
                    ADD COLUMN consent_user_agent VARCHAR(512) NULL,
                    ADD COLUMN offer_document_url VARCHAR(1024) NULL,
                    ADD COLUMN privacy_document_url VARCHAR(1024) NULL,
                    ADD COLUMN receipt_consent_document_url VARCHAR(1024) NULL,
                    ADD COLUMN archived_at DATETIME(6) NULL,
                    ADD COLUMN archive_reason VARCHAR(255) NULL,
                    ADD COLUMN archive_batch_id BIGINT NULL,
                    ADD COLUMN company_title_snapshot VARCHAR(255) NULL,
                    ADD COLUMN filial_title_snapshot VARCHAR(255) NULL,
                    ADD COLUMN manager_name_snapshot VARCHAR(255) NULL
                """);
        setup.execute("""
                CREATE TABLE common_invoices (
                    invoice_id BIGINT NOT NULL,
                    payment_route_manual_source VARCHAR(32) NULL,
                    payment_route_manual_phone VARCHAR(32) NULL,
                    payment_route_manual_recipient VARCHAR(160) NULL,
                    payment_route_manual_comment VARCHAR(255) NULL,
                    payment_route_instruction_text VARCHAR(1000) NULL,
                    PRIMARY KEY (invoice_id),
                    CONSTRAINT ck_common_invoices_contractor_pii_blank CHECK (
                        COALESCE(payment_route_manual_source, '') <> 'CONTRACTOR_PAYMENT_PROFILE'
                        OR (
                            COALESCE(TRIM(payment_route_manual_phone), '') = ''
                            AND COALESCE(TRIM(payment_route_manual_recipient), '') = ''
                            AND COALESCE(TRIM(payment_route_manual_comment), '') = ''
                            AND COALESCE(TRIM(payment_route_instruction_text), '') = ''
                        )
                    )
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE archive_common_invoices (
                    invoice_id BIGINT NOT NULL,
                    payment_route_manual_source VARCHAR(32) NULL,
                    payment_route_manual_phone VARCHAR(32) NULL,
                    payment_route_manual_recipient VARCHAR(160) NULL,
                    payment_route_manual_comment VARCHAR(255) NULL,
                    payment_route_instruction_text VARCHAR(1000) NULL,
                    PRIMARY KEY (invoice_id),
                    CONSTRAINT ck_archive_common_invoices_contractor_pii_blank CHECK (
                        COALESCE(payment_route_manual_source, '') <> 'CONTRACTOR_PAYMENT_PROFILE'
                        OR (
                            COALESCE(TRIM(payment_route_manual_phone), '') = ''
                            AND COALESCE(TRIM(payment_route_manual_recipient), '') = ''
                            AND COALESCE(TRIM(payment_route_manual_comment), '') = ''
                            AND COALESCE(TRIM(payment_route_instruction_text), '') = ''
                        )
                    )
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE payment_success_notification_retry_claims (
                    payment_link_id BIGINT NOT NULL,
                    processing_token CHAR(36) NOT NULL,
                    processing_owner VARCHAR(128) NOT NULL,
                    processing_started_at DATETIME(6) NOT NULL,
                    processing_lease_until DATETIME(6) NOT NULL,
                    PRIMARY KEY (payment_link_id),
                    CONSTRAINT fk_test_payment_notification_claim_link
                        FOREIGN KEY (payment_link_id) REFERENCES payment_links (id)
                        ON DELETE CASCADE,
                    CONSTRAINT ck_test_payment_notification_claim_lease
                        CHECK (processing_lease_until > processing_started_at)
                ) ENGINE=InnoDB
                """);
    }
}
