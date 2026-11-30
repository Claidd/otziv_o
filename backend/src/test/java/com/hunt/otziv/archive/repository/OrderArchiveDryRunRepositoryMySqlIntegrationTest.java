package com.hunt.otziv.archive.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
class OrderArchiveDryRunRepositoryMySqlIntegrationTest {

    private static final LocalDate CUTOFF_DATE = LocalDate.of(2026, 1, 1);

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql@sha256:8b879a3959bc59adcb7281a41950d39cf8c9b3fb23b87b9b62318ce884a7c383")
            .withDatabaseName("order_archive_drift_contract")
            .withUsername("root")
            .withPassword("root");

    private JdbcTemplate jdbc;
    private OrderArchiveDryRunRepository repository;
    private TransactionTemplate transaction;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(),
                MYSQL.getUsername(),
                MYSQL.getPassword()
        );
        initializeSchema(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        repository = new OrderArchiveDryRunRepository(new NamedParameterJdbcTemplate(dataSource));
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);

        jdbc.update("""
                INSERT INTO order_statuses (order_status_id, order_status_title)
                VALUES (1, 'Оплачено'), (2, 'В работе')
                """);
    }

    @Test
    void paymentReconciliationKeepsItsOrderLiveWithoutBlockingOtherCandidates() {
        insertPaidOrder(101L);
        insertPaidOrder(102L);
        jdbc.update("INSERT INTO order_payment_reconciliations VALUES (1,101,false)");

        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            assertThat(jdbc.queryForList("SELECT order_id FROM archive_candidate_orders", Long.class))
                    .containsExactly(102L);
            assertThat(repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE)).isFalse();
            jdbc.update("DELETE FROM orders WHERE order_id IN (SELECT order_id FROM archive_candidate_orders)");
        });
        assertThat(jdbc.queryForList("SELECT order_id FROM orders", Long.class)).containsExactly(101L);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_payment_reconciliations", Long.class)).isEqualTo(1);
    }

    @Test
    void reconciliationInRelatedHistoricalInvoiceProtectsTheWholeArchiveComponent() {
        insertPaidOrder(201L);
        insertPaidOrder(202L);
        insertPaidOrder(203L);
        jdbc.update("INSERT INTO common_invoices(invoice_id,status,closed_at) VALUES (301,'PAID','2025-01-01'),(302,'ARCHIVED','2025-01-01')");
        jdbc.update("INSERT INTO common_invoice_orders VALUES (401,301,201,true),(402,301,202,true),(403,302,201,false)");
        jdbc.update("INSERT INTO order_payment_reconciliations VALUES (1,202,true)");

        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            assertThat(jdbc.queryForList("SELECT order_id FROM archive_candidate_orders", Long.class))
                    .containsExactly(203L);
            assertThat(repository.countPreparedCandidateCommonInvoices()).isZero();
        });
    }

    @Test
    void reconciliationCreatedAfterPreparationIsDetectedBeforeArchival() {
        insertPaidOrder(101L);
        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            jdbc.update("INSERT INTO order_payment_reconciliations VALUES (1,101,true)");
            assertThat(repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE)).isTrue();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"review_performer_assignments", "review_recovery_batches", "review_recovery_tasks"})
    void retainedWorkHistoryProtectsOrderAndWholeRelatedInvoiceComponent(String table) {
        String column = retainedOrderColumn(table);
        insertPaidOrder(101L);
        insertPaidOrder(102L);
        jdbc.update("INSERT INTO " + table + " VALUES(1,101)");
        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            assertThat(jdbc.queryForList("SELECT order_id FROM archive_candidate_orders", Long.class)).containsExactly(102L);
        });
        jdbc.update("INSERT INTO common_invoices(invoice_id,status,closed_at) VALUES(301,'PAID','2025-01-01'),(302,'ARCHIVED','2025-01-01')");
        jdbc.update("INSERT INTO common_invoice_orders VALUES(401,301,101,true),(402,301,102,true),(403,302,101,false)");
        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM archive_candidate_orders", Long.class)).isZero();
            assertThat(repository.countPreparedCandidateCommonInvoices()).isZero();
        });
        assertThat(jdbc.queryForObject("SELECT " + column + " FROM " + table, Long.class)).isEqualTo(101L);
    }

    @ParameterizedTest
    @ValueSource(strings = {"review_performer_assignments", "review_recovery_batches", "review_recovery_tasks"})
    void workHistoryCreatedAfterSelectionForcesFreshArchiveSelection(String table) {
        insertPaidOrder(101L);
        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            jdbc.update("INSERT INTO " + table + " VALUES(1,101)");
            assertThat(repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE)).isTrue();
        });
    }

    private String retainedOrderColumn(String table) {
        return switch (table) {
            case "review_performer_assignments" -> "order_id";
            case "review_recovery_batches" -> "review_recovery_batch_order";
            case "review_recovery_tasks" -> "review_recovery_task_order";
            default -> throw new IllegalArgumentException(table);
        };
    }

    @Test
    void statusReactivationAfterPreparationIsDetectedByMySqlDriftQuery() {
        insertPaidOrder(101L);

        Boolean eligibilityDrift = transaction.execute(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);

            assertThat(repository.lockPreparedCandidateOrders()).isEqualTo(1);
            assertThat(repository.lockPreparedCandidateCommonInvoices()).isZero();
            assertThat(repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE)).isFalse();

            jdbc.update("UPDATE orders SET order_status = 2 WHERE order_id = 101");
            return repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE);
        });

        assertThat(eligibilityDrift).isTrue();
    }

    @Test
    void newCommonInvoiceMemberAfterPreparationIsDetectedByMySqlDriftQuery() {
        insertPaidOrder(201L);
        jdbc.update("""
                INSERT INTO common_invoices (invoice_id, status, closed_at)
                VALUES (301, 'PAID', '2025-01-01 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO common_invoice_orders (invoice_order_id, invoice_id, order_id)
                VALUES (401, 301, 201)
                """);

        Boolean membershipDrift = transaction.execute(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);

            assertThat(repository.lockPreparedCandidateOrders()).isEqualTo(1);
            assertThat(repository.countPreparedCandidateCommonInvoices()).isEqualTo(1);
            assertThat(repository.lockPreparedCandidateCommonInvoices()).isEqualTo(1);
            assertThat(repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE)).isFalse();

            insertPaidOrder(202L);
            jdbc.update("""
                    INSERT INTO common_invoice_orders (invoice_order_id, invoice_id, order_id)
                    VALUES (402, 301, 202)
                    """);
            return repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE);
        });

        assertThat(membershipDrift).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "INIT_PREPARED", "INIT_CONFLICT", "CURRENT", "CONFIRMED", "PREPAID", "APPLYING",
            "CANCEL_PENDING", "CANCELING", "CANCEL_FAILED", "CANCEL_FAILED_FINAL",
            "NEW", "AUTHORIZED", "WEBHOOK", "FUTURE_PROVIDER_STATE"
    })
    void unresolvedPaymentRegistryLifecycleBlocksCommonInvoiceArchive(String paymentRefStatus) {
        insertPaidCommonInvoiceWithPaymentRef(paymentRefStatus);

        assertThat(repository.countEligibleOrders(CUTOFF_DATE)).isZero();
        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            assertThat(repository.countPreparedCandidateCommonInvoices()).isZero();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "APPLIED", "ARCHIVED", "CANCELED", "REJECTED",
            "REFUNDED", "PARTIAL_REFUNDED", "REVERSED", "PARTIAL_REVERSED", "EXPIRED"
    })
    void terminalPaymentRegistryLifecycleAllowsCommonInvoiceArchive(String paymentRefStatus) {
        insertPaidCommonInvoiceWithPaymentRef(paymentRefStatus);

        assertThat(repository.countEligibleOrders(CUTOFF_DATE)).isEqualTo(1);
        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            assertThat(repository.countPreparedCandidateCommonInvoices()).isEqualTo(1);
        });
    }

    @Test
    void paymentReferenceReactivationAfterPreparationIsDetectedByMySqlDriftQuery() {
        insertPaidCommonInvoiceWithPaymentRef("APPLIED");

        Boolean eligibilityDrift = transaction.execute(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);

            assertThat(repository.lockPreparedCandidateOrders()).isEqualTo(1);
            assertThat(repository.lockPreparedCandidateCommonInvoices()).isEqualTo(1);
            assertThat(repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE)).isFalse();

            jdbc.update("""
                    UPDATE common_invoice_payment_refs
                    SET status = 'CURRENT'
                    WHERE invoice_id = 601
                    """);
            return repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE);
        });

        assertThat(eligibilityDrift).isTrue();
    }

    /**
     * Every card transfer carries receipt_status PENDING from its creation and nobody ever marked a receipt; until
     * 30.11.2026 that alone kept the order of every card transfer out of the archive.
     */
    @Test
    void anOrderPaidByCardTransferIsArchivedAlthoughItsReceiptWasNeverMarked() {
        insertPaidOrder(1251L);
        jdbc.update("""
                INSERT INTO payment_links (
                    id, order_id, status, receipt_status,
                    payment_success_notification_retry_eligible
                ) VALUES (1252, 1251, 'CONFIRMED', 'PENDING', 0), (1253, 1251, 'EXPIRED', 'PENDING', 0)
                """);

        assertThat(repository.countEligibleOrders(CUTOFF_DATE)).isEqualTo(1);
        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            assertThat(repository.lockPreparedCandidateOrders()).isEqualTo(1);
        });

        // The other fences are untouched: a client notice that still has to be retried keeps the order live.
        jdbc.update("""
                UPDATE payment_links SET payment_success_notification_retry_eligible = 1,
                    payment_success_notified_at = NULL WHERE id = 1252
                """);
        assertThat(repository.countEligibleOrders(CUTOFF_DATE)).isZero();
    }

    @Test
    void pendingPaymentReturnOutboxBlocksInitialCandidateSelectionUntilSucceeded() {
        insertPaidOrder(1201L);
        jdbc.update("""
                INSERT INTO payment_links (
                    id, order_id, status, receipt_status,
                    payment_success_notification_retry_eligible
                ) VALUES (1202, 1201, 'CONFIRMED', 'DONE', 0)
                """);
        jdbc.update("""
                INSERT INTO payment_link_return_reconciliation_outbox (
                    payment_link_id, status
                ) VALUES (1202, 'PENDING')
                """);

        assertThat(repository.countEligibleOrders(CUTOFF_DATE)).isZero();
        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            assertThat(repository.lockPreparedCandidateOrders()).isZero();
        });

        jdbc.update("""
                UPDATE payment_link_return_reconciliation_outbox
                SET status = 'SUCCEEDED'
                WHERE payment_link_id = 1202
                """);
        assertThat(repository.countEligibleOrders(CUTOFF_DATE)).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"review_external_checks", "workload_transfer_emergency_assignments"})
    void reviewEvidenceWithRestrictForeignKeyKeepsTheOrderOutOfTheArchiveBatch(String evidenceTable) {
        insertPaidOrder(1301L);
        UUID detail = insertOrderDetail(1301L);
        jdbc.update(
                "INSERT INTO reviews (review_id, review_order_details, review_filial) VALUES (1302, UUID_TO_BIN(?), NULL)",
                detail.toString()
        );
        jdbc.update("INSERT INTO " + evidenceTable + " (id, review_id) VALUES (1303, 1302)");

        assertThat(repository.countEligibleOrders(CUTOFF_DATE)).isZero();

        jdbc.update("DELETE FROM " + evidenceTable + " WHERE id = 1303");
        assertThat(repository.countEligibleOrders(CUTOFF_DATE)).isEqualTo(1);
    }

    @Test
    void terminalSuccessorArchivesTogetherWithItsImmutableUnpaidPredecessor() {
        insertPaidOrder(901L);
        jdbc.update("""
                INSERT INTO common_invoices (invoice_id, status, closed_at, supersedes_invoice_id)
                VALUES (1001, 'UNPAID', '2025-01-01 00:00:00', NULL),
                       (1002, 'PAID', '2025-02-01 00:00:00', 1001)
                """);
        jdbc.update("""
                INSERT INTO common_invoice_orders (
                    invoice_order_id, invoice_id, order_id, active_membership
                ) VALUES (1101, 1001, 901, FALSE),
                         (1102, 1002, 901, TRUE)
                """);

        assertThat(repository.countEligibleOrders(CUTOFF_DATE)).isEqualTo(1);
        transaction.executeWithoutResult(status -> {
            repository.prepareCandidateOrders(CUTOFF_DATE, 10);
            assertThat(repository.countPreparedCandidateCommonInvoices()).isEqualTo(2);
            assertThat(repository.lockPreparedCandidateOrders()).isEqualTo(1);
            assertThat(repository.lockPreparedCandidateCommonInvoices()).isEqualTo(2);
            assertThat(repository.hasPreparedCandidateEligibilityDrift(CUTOFF_DATE)).isFalse();
        });
    }

    @Test
    void reviewArchiveCopyUsesOrderFilialOnlyWhenTheReviewDoesNotPointElsewhere() {
        jdbc.update("""
                INSERT INTO filial (filial_id, filial_title)
                VALUES (1, 'Филиал заказа'), (2, 'Филиал отзыва'), (3, '   ')
                """);
        insertPaidOrder(801L);
        insertPaidOrder(802L);
        insertPaidOrder(803L);
        jdbc.update("UPDATE orders SET order_filial = 1 WHERE order_id IN (801, 802, 803)");
        jdbc.update("INSERT INTO archive_candidate_orders (order_id) VALUES (801), (802), (803)");

        UUID differentBlankDetail = insertOrderDetail(801L);
        UUID missingReviewFilialDetail = insertOrderDetail(802L);
        UUID differentNamedDetail = insertOrderDetail(803L);
        jdbc.update(
                "INSERT INTO reviews (review_id, review_order_details, review_filial) "
                        + "VALUES (1, UUID_TO_BIN(?), 3), (2, UUID_TO_BIN(?), NULL), "
                        + "(3, UUID_TO_BIN(?), 2)",
                differentBlankDetail.toString(),
                missingReviewFilialDetail.toString(),
                differentNamedDetail.toString()
        );
        jdbc.update("UPDATE reviews SET review_bot = 844537 WHERE review_id = 1");
        jdbc.update("UPDATE reviews SET review_bot = 844538 WHERE review_id = 3");

        repository.copyReviews(new MapSqlParameterSource()
                .addValue("archivedAt", LocalDateTime.of(2026, 8, 4, 10, 0))
                .addValue("archiveReason", "test")
                .addValue("batchId", 17L));

        Map<Long, String> snapshots = jdbc.query(
                "SELECT review_id, review_filial_title_snapshot FROM archive_reviews ORDER BY review_id",
                rs -> {
                    Map<Long, String> values = new java.util.LinkedHashMap<>();
                    while (rs.next()) {
                        values.put(rs.getLong("review_id"), rs.getString("review_filial_title_snapshot"));
                    }
                    return values;
                }
        );
        assertThat(snapshots)
                .containsEntry(1L, "")
                .containsEntry(2L, "Филиал заказа")
                .containsEntry(3L, "Филиал отзыва");
        assertThat(jdbc.queryForObject("SELECT review_bot FROM archive_reviews WHERE review_id=1", Long.class))
                .isEqualTo(844537L);
        assertThat(jdbc.queryForObject("SELECT review_bot FROM archive_reviews WHERE review_id=2", Long.class))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT review_bot FROM archive_reviews WHERE review_id=3", Long.class))
                .isEqualTo(844538L);
    }

    private void insertPaidOrder(long orderId) {
        jdbc.update("""
                INSERT INTO orders (
                    order_id,
                    order_status,
                    order_pay_day,
                    order_changed,
                    order_created,
                    order_status_changed_at
                ) VALUES (?, 1, '2025-01-01', '2025-01-01', '2025-01-01', '2025-01-01 00:00:00')
                """, orderId);
    }

    private UUID insertOrderDetail(long orderId) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO order_details (order_detail_id, order_detail_order) VALUES (UUID_TO_BIN(?), ?)",
                id.toString(),
                orderId
        );
        return id;
    }

    private void insertPaidCommonInvoiceWithPaymentRef(String paymentRefStatus) {
        insertPaidOrder(501L);
        jdbc.update("""
                INSERT INTO common_invoices (invoice_id, status, closed_at)
                VALUES (601, 'PAID', '2025-01-01 00:00:00')
                """);
        jdbc.update("""
                INSERT INTO common_invoice_orders (invoice_order_id, invoice_id, order_id)
                VALUES (701, 601, 501)
                """);
        jdbc.update("""
                INSERT INTO common_invoice_payment_refs (invoice_id, status)
                VALUES (601, ?)
                """, paymentRefStatus);
    }

    private void initializeSchema(DataSource dataSource) {
        JdbcTemplate setup = new JdbcTemplate(dataSource);
        setup.execute("DROP TABLE IF EXISTS payment_link_return_reconciliation_outbox");
        setup.execute("DROP TABLE IF EXISTS payment_success_notification_retry_claims");
        setup.execute("DROP TABLE IF EXISTS common_invoice_payment_refs");
        setup.execute("DROP TABLE IF EXISTS common_invoice_orders");
        setup.execute("DROP TABLE IF EXISTS common_invoices");
        setup.execute("DROP TABLE IF EXISTS payment_links");
        setup.execute("DROP TABLE IF EXISTS next_order_requests");
        setup.execute("DROP TABLE IF EXISTS bad_review_tasks");
        setup.execute("DROP TABLE IF EXISTS archive_reviews");
        setup.execute("DROP TABLE IF EXISTS review_external_checks");
        setup.execute("DROP TABLE IF EXISTS workload_transfer_emergency_assignments");
        setup.execute("DROP TABLE IF EXISTS reviews");
        setup.execute("DROP TABLE IF EXISTS archive_candidate_orders");
        setup.execute("DROP TABLE IF EXISTS order_details");
        setup.execute("DROP TABLE IF EXISTS order_payment_reconciliations");
        setup.execute("DROP TABLE IF EXISTS review_performer_assignments");
        setup.execute("DROP TABLE IF EXISTS review_recovery_tasks");
        setup.execute("DROP TABLE IF EXISTS review_recovery_batches");
        setup.execute("DROP TABLE IF EXISTS orders");
        setup.execute("DROP TABLE IF EXISTS order_statuses");
        setup.execute("DROP TABLE IF EXISTS filial");

        setup.execute("""
                CREATE TABLE order_statuses (
                    order_status_id BIGINT NOT NULL,
                    order_status_title VARCHAR(64) NOT NULL,
                    PRIMARY KEY (order_status_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE filial (
                    filial_id BIGINT NOT NULL,
                    filial_title VARCHAR(255) NULL,
                    PRIMARY KEY (filial_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE orders (
                    order_id BIGINT NOT NULL,
                    order_status BIGINT NOT NULL,
                    order_filial BIGINT NULL,
                    order_pay_day DATE NULL,
                    order_changed DATE NULL,
                    order_created DATE NULL,
                    order_status_changed_at DATETIME(6) NULL,
                    PRIMARY KEY (order_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE order_payment_reconciliations (
                    id BIGINT PRIMARY KEY,
                    order_id BIGINT NOT NULL,
                    active BOOLEAN NOT NULL,
                    FOREIGN KEY (order_id) REFERENCES orders(order_id)
                ) ENGINE=InnoDB
                """);
        for (String table : java.util.List.of("review_performer_assignments", "review_recovery_batches", "review_recovery_tasks")) {
            setup.execute("CREATE TABLE " + table + " (id BIGINT PRIMARY KEY," + retainedOrderColumn(table)
                    + " BIGINT NOT NULL, FOREIGN KEY (" + retainedOrderColumn(table) + ") REFERENCES orders(order_id)) ENGINE=InnoDB");
        }
        setup.execute("""
                CREATE TABLE order_details (
                    order_detail_id BINARY(16) NOT NULL,
                    order_detail_order BIGINT NOT NULL,
                    PRIMARY KEY (order_detail_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE archive_candidate_orders (
                    order_id BIGINT NOT NULL,
                    PRIMARY KEY (order_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE reviews (
                    review_id BIGINT NOT NULL,
                    review_order_details BINARY(16) NOT NULL,
                    review_filial BIGINT NULL,
                    review_bot BIGINT NULL,
                    PRIMARY KEY (review_id)
                ) ENGINE=InnoDB
                """);
        // Review evidence with RESTRICT foreign keys: orders referenced here are never archive candidates.
        setup.execute("""
                CREATE TABLE review_external_checks (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    review_id BIGINT NOT NULL,
                    FOREIGN KEY (review_id) REFERENCES reviews(review_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE workload_transfer_emergency_assignments (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    review_id BIGINT NOT NULL,
                    FOREIGN KEY (review_id) REFERENCES reviews(review_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE archive_reviews (
                    review_id BIGINT NOT NULL,
                    review_order_details BINARY(16) NOT NULL,
                    review_filial BIGINT NULL,
                    review_bot BIGINT NULL,
                    archived_at DATETIME(6) NOT NULL,
                    archive_reason VARCHAR(255) NOT NULL,
                    archive_batch_id BIGINT NOT NULL,
                    review_filial_title_snapshot VARCHAR(255) NULL,
                    PRIMARY KEY (review_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE bad_review_tasks (
                    bad_review_task_order BIGINT NOT NULL,
                    bad_review_task_status VARCHAR(32) NOT NULL
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE next_order_requests (
                    source_order_id BIGINT NOT NULL,
                    request_status VARCHAR(32) NOT NULL
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE payment_links (
                    id BIGINT NOT NULL,
                    order_id BIGINT NOT NULL,
                    status VARCHAR(32) NULL,
                    bank_init_nonce VARCHAR(64) NULL,
                    bank_cancel_nonce VARCHAR(64) NULL,
                    bank_cancel_origin_status VARCHAR(32) NULL,
                    return_recovery_processed_at DATETIME(6) NULL,
                    return_recovery_payment_check_id BIGINT NULL,
                    return_recovery_outcome VARCHAR(32) NULL,
                    return_recovery_resolved_at DATETIME(6) NULL,
                    return_recovery_resolved_by VARCHAR(150) NULL,
                    return_recovery_resolution_reason VARCHAR(512) NULL,
                    last_error VARCHAR(1024) NULL,
                    receipt_status VARCHAR(32) NULL,
                    payment_success_notified_at DATETIME(6) NULL,
                    payment_success_notification_retry_eligible TINYINT(1) NOT NULL DEFAULT 0,
                    PRIMARY KEY (id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE payment_link_return_reconciliation_outbox (
                    outbox_id BIGINT NOT NULL AUTO_INCREMENT,
                    payment_link_id BIGINT NOT NULL,
                    status VARCHAR(16) NOT NULL,
                    PRIMARY KEY (outbox_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE payment_success_notification_retry_claims (
                    payment_link_id BIGINT NOT NULL,
                    processing_lease_until DATETIME(6) NOT NULL,
                    PRIMARY KEY (payment_link_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE common_invoices (
                    invoice_id BIGINT NOT NULL,
                    status VARCHAR(32) NOT NULL,
                    closed_at DATETIME(6) NULL,
                    supersedes_invoice_id BIGINT NULL,
                    PRIMARY KEY (invoice_id),
                    CONSTRAINT fk_test_common_invoice_supersedes
                      FOREIGN KEY (supersedes_invoice_id) REFERENCES common_invoices (invoice_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE common_invoice_orders (
                    invoice_order_id BIGINT NOT NULL,
                    invoice_id BIGINT NOT NULL,
                    order_id BIGINT NOT NULL,
                    active_membership BOOLEAN NOT NULL DEFAULT TRUE,
                    PRIMARY KEY (invoice_order_id)
                ) ENGINE=InnoDB
                """);
        setup.execute("""
                CREATE TABLE common_invoice_payment_refs (
                    invoice_id BIGINT NOT NULL,
                    status VARCHAR(32) NOT NULL
                ) ENGINE=InnoDB
                """);
    }
}
