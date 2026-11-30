package com.hunt.otziv.payments.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * V1_10_412 clears the leftover frozen recipient marks of links 7410 and 7619 after the owner's decision of
 * 01.12.2026, and nothing else: every guard that no longer holds leaves its link untouched.
 */
@Testcontainers
class SettledOwnerRecipientLeftoversMigrationMySqlIntegrationTest {

    private static final String MIGRATION = "db/migration/V1_10_412__release_settled_owner_recipient_leftovers.sql";
    private static final List<String> INTENT_COLUMNS = List.of(
            "manual_actual_accounting_mode VARCHAR(16)", "manual_actual_original_cash_destination_kind VARCHAR(32)",
            "manual_actual_original_allocation_id BIGINT", "manual_actual_client_facing_allocation_id BIGINT",
            "manual_actual_original_recipient_type VARCHAR(24)", "manual_actual_original_recipient_profile_id BIGINT",
            "manual_actual_original_recipient_user_id BIGINT", "manual_actual_original_recipient_name_snapshot TEXT",
            "manual_actual_original_task_id BIGINT", "manual_actual_original_task_generation BIGINT",
            "manual_actual_original_task_target_kind VARCHAR(32)", "manual_actual_cash_destination_kind VARCHAR(32)",
            "manual_actual_recipient_type VARCHAR(24)", "manual_actual_recipient_profile_id BIGINT",
            "manual_actual_recipient_user_id BIGINT", "manual_actual_recipient_name_snapshot TEXT",
            "manual_actual_task_id BIGINT", "manual_actual_task_generation BIGINT",
            "manual_actual_task_target_kind VARCHAR(32)", "manual_actual_current_worker_id BIGINT",
            "manual_actual_current_manager_id BIGINT", "manual_actual_reason VARCHAR(500)",
            "manual_actual_receipt_url TEXT", "manual_actual_actor VARCHAR(150)",
            "manual_actual_recipient_frozen_at DATETIME(6)"
    );

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql@sha256:8b879a3959bc59adcb7281a41950d39cf8c9b3fb23b87b9b62318ce884a7c383")
            .withDatabaseName("settled_owner_recipient_leftovers")
            .withUsername("root")
            .withPassword("root");

    private DataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        dataSource = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        createSchema();
        seedProductionState();
    }

    @Test
    void clearsExactlyTheTwoSettledMarksWithAFullSnapshot() throws Exception {
        migrate();

        assertThat(frozen(7410L)).isFalse();
        assertThat(frozen(7619L)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM payment_links WHERE id IN (7410, 7619) "
                + "AND manual_actual_recipient_type IS NULL AND manual_actual_reason IS NULL "
                + "AND manual_actual_original_allocation_id IS NULL AND manual_actual_actor IS NULL", Long.class))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT row_version FROM payment_links WHERE id = 7410", Long.class)).isEqualTo(4);
        // The confirmed replacement and an unpaid order's open request keep their marks.
        assertThat(frozen(7438L)).isTrue();
        assertThat(frozen(8752L)).isTrue();
        // Nothing but the marks changes.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM contractor_actual_payment_attributions", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForList("SELECT status FROM owner_manual_card_payment_approvals ORDER BY id", String.class))
                .containsExactly("SUPERSEDED", "CONFIRMED", "SUPERSEDED", "PENDING");
        assertThat(jdbc.queryForObject("SELECT CONCAT(status, '|', confirmed_kopecks) FROM contractor_payment_allocations "
                + "WHERE source_id = 7619", String.class)).isEqualTo("CONFIRMED|100000");

        List<String> audit = jdbc.queryForList("""
                SELECT CONCAT(entity_id, '|', order_id, '|', source, '|', action, '|',
                              JSON_UNQUOTE(JSON_EXTRACT(old_value, '$.manual_actual_reason')), '|',
                              JSON_UNQUOTE(JSON_EXTRACT(old_value, '$.manual_actual_original_allocation_id')), '|',
                              JSON_UNQUOTE(JSON_EXTRACT(old_value, '$.manual_actual_recipient_frozen_at')))
                FROM business_audit_events ORDER BY entity_id
                """, String.class);
        assertThat(audit).containsExactly(
                "7410|26061|migration:1.10.412|frozen_recipient_leftover_cleared|Фирма владельца|1149|2026-09-01 20:20:02.282357",
                "7619|25326|migration:1.10.412|frozen_recipient_leftover_cleared|По реквизитам|1358|2026-09-11 14:07:34.181139"
        );
        assertThat(jdbc.queryForList("SELECT details FROM business_audit_events ORDER BY entity_id", String.class))
                .allSatisfy(details -> assertThat(details).contains("Owner decision 01.12.2026").contains("SUPERSEDED"));
    }

    @Test
    void aSecondRunChangesNothing() throws Exception {
        migrate();
        migrate();

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM business_audit_events", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT row_version FROM payment_links WHERE id = 7619", Long.class)).isEqualTo(8);
    }

    /** Any change since the owner's decision keeps the mark: the migration never clears a state nobody verified. */
    @ParameterizedTest
    @ValueSource(strings = {
            "INSERT INTO contractor_actual_payment_attributions (source_kind, source_id, evidence_id, actual_recipient_type, amount_kopecks) VALUES ('PAYMENT_LINK', 7410, 7410, 'OWNER', 60000)",
            "UPDATE owner_manual_card_payment_approvals SET status = 'PENDING' WHERE id = 2",
            "UPDATE payment_links SET paid_at = '2026-09-01 21:00:00' WHERE id = 7410",
            "UPDATE payment_links SET manual_reported_at = '2026-09-01 21:00:00' WHERE id = 7410",
            "UPDATE payment_links SET status = 'CONFIRMED' WHERE id = 7410",
            "UPDATE payment_links SET manual_actual_recipient_type = 'MANAGER' WHERE id = 7410",
            "UPDATE contractor_actual_payment_attributions SET amount_kopecks = 50000 WHERE source_id = 7438",
            "UPDATE payment_links SET status = 'REFUNDED' WHERE id = 7438",
            "UPDATE orders SET order_status = 2 WHERE order_id = 26061",
            "INSERT INTO payment_links (id, order_id, status, payment_method, amount_kopecks, contractor_evidence_original_link_id, row_version) VALUES (7500, 26061, 'CONFIRMED', 'MANUAL_MOBILE_BANK', 60000, 7410, 0)"
    })
    void driftOnLink7410KeepsItsMarkAndStillClears7619(String drift) throws Exception {
        jdbc.update(drift);

        migrate();

        assertThat(frozen(7410L)).isTrue();
        assertThat(frozen(7619L)).isFalse();
        assertThat(jdbc.queryForList("SELECT entity_id FROM business_audit_events", String.class)).containsExactly("7619");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "INSERT INTO contractor_actual_payment_attributions (source_kind, source_id, evidence_id, actual_recipient_type, amount_kopecks) VALUES ('PAYMENT_LINK', 7619, 7619, 'OWNER', 100000)",
            "UPDATE owner_manual_card_payment_approvals SET status = 'PENDING' WHERE id = 10",
            "UPDATE payment_links SET manual_confirmed_at = '2026-09-11 14:10:00' WHERE id = 7619",
            "UPDATE payment_links SET tbank_payment_id = NULL WHERE id = 7619",
            "UPDATE payment_links SET confirmed_amount_kopecks = 50000 WHERE id = 7619",
            "UPDATE payment_links SET status = 'PARTIAL_REFUNDED' WHERE id = 7619",
            "UPDATE payment_links SET payment_method = 'MANUAL_MOBILE_BANK' WHERE id = 7619",
            "UPDATE contractor_payment_allocations SET status = 'RETURNED' WHERE source_id = 7619",
            "UPDATE contractor_payment_allocations SET recipient_type = 'MANAGER' WHERE source_id = 7619",
            "UPDATE orders SET order_status = 2 WHERE order_id = 25326"
    })
    void driftOnLink7619KeepsItsMarkAndStillClears7410(String drift) throws Exception {
        jdbc.update(drift);

        migrate();

        assertThat(frozen(7619L)).isTrue();
        assertThat(frozen(7410L)).isFalse();
        assertThat(jdbc.queryForList("SELECT entity_id FROM business_audit_events", String.class)).containsExactly("7410");
    }

    private boolean frozen(Long linkId) {
        return jdbc.queryForObject(
                "SELECT manual_actual_recipient_frozen_at IS NOT NULL FROM payment_links WHERE id = ?", Long.class, linkId) == 1L;
    }

    private void migrate() throws Exception {
        try (var connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(MIGRATION));
        }
    }

    private void seedProductionState() {
        jdbc.update("INSERT INTO order_statuses VALUES (1, 'Оплачено'), (2, 'Напоминание')");
        jdbc.update("INSERT INTO orders VALUES (26061, 1), (25326, 1), (27083, 2)");
        // Order 26061: 7410 cancelled and replaced by 7438, which the owner confirmed (attribution 225).
        insertLink(7410L, 26061L, "CANCELED", "MANUAL_MOBILE_BANK", 60000L, null, null, null, 3L);
        insertLink(7438L, 26061L, "CONFIRMED", "MANUAL_MOBILE_BANK", 60000L, 60000L, "2026-09-02 20:55:32", null, 2L);
        jdbc.update("UPDATE payment_links SET manual_confirmed_at = paid_at WHERE id = 7438");
        freeze(7410L, "MANAGER", 1149L, "Фирма владельца", "2026-09-01 20:20:02.282357");
        freeze(7438L, "MANAGER", 1178L, "Фирма владельца", "2026-09-01 23:26:34.374763");
        jdbc.update("""
                INSERT INTO contractor_actual_payment_attributions
                    (id, source_kind, source_id, evidence_id, actual_recipient_type, amount_kopecks)
                VALUES (225, 'PAYMENT_LINK', 7438, 7438, 'OWNER', 60000)
                """);
        // Order 25326: 7619 paid by the bank through SBP to its route recipient, the owner.
        insertLink(7619L, 25326L, "CONFIRMED", "SBP_QR", 100000L, 100000L, "2026-09-11 14:08:23", "bank-payment-1", 7L);
        freeze(7619L, "OWNER", 1358L, "По реквизитам", "2026-09-11 14:07:34.181139");
        jdbc.update("""
                INSERT INTO contractor_payment_allocations
                    (id, source_type, source_id, mode, status, recipient_type, confirmed_kopecks)
                VALUES (1358, 'PAYMENT_LINK', 7619, 'LIVE', 'CONFIRMED', 'OWNER', 100000)
                """);
        // An unpaid order whose owner request is still open keeps its mark.
        insertLink(8752L, 27083L, "WAITING_MANUAL_PAYMENT", "MANUAL_MOBILE_BANK", 50000L, null, null, null, 1L);
        freeze(8752L, "MANAGER", 2001L, "Фирма владельца", "2026-11-20 10:00:00");
        jdbc.update("""
                INSERT INTO owner_manual_card_payment_approvals (id, payment_link_id, order_id, status)
                VALUES (2, 7410, 26061, 'SUPERSEDED'), (3, 7438, 26061, 'CONFIRMED'),
                       (10, 7619, 25326, 'SUPERSEDED'), (45, 8752, 27083, 'PENDING')
                """);
    }

    private void insertLink(Long id, Long orderId, String status, String method, Long amount, Long confirmed,
                            String paidAt, String bankPaymentId, Long rowVersion) {
        jdbc.update("""
                INSERT INTO payment_links (id, order_id, status, payment_method, amount_kopecks,
                    confirmed_amount_kopecks, paid_at, tbank_payment_id, row_version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, orderId, status, method, amount, confirmed, paidAt, bankPaymentId, rowVersion);
    }

    private void freeze(Long linkId, String originalType, Long originalAllocation, String reason, String frozenAt) {
        jdbc.update("""
                UPDATE payment_links SET manual_actual_accounting_mode = 'LIVE',
                    manual_actual_original_recipient_type = ?, manual_actual_original_allocation_id = ?,
                    manual_actual_client_facing_allocation_id = ?, manual_actual_recipient_type = 'OWNER',
                    manual_actual_cash_destination_kind = 'OWNER', manual_actual_reason = ?,
                    manual_actual_actor = 'manager', manual_actual_recipient_frozen_at = ?
                WHERE id = ?
                """, originalType, originalAllocation, originalAllocation, reason, frozenAt, linkId);
    }

    private void createSchema() {
        for (String table : List.of("business_audit_events", "owner_manual_card_payment_approvals",
                "contractor_payment_allocations", "contractor_actual_payment_attributions", "payment_links", "orders",
                "order_statuses")) {
            jdbc.execute("DROP TABLE IF EXISTS " + table);
        }
        jdbc.execute("CREATE TABLE order_statuses (order_status_id BIGINT PRIMARY KEY, order_status_title VARCHAR(64) NOT NULL)");
        jdbc.execute("CREATE TABLE orders (order_id BIGINT PRIMARY KEY, order_status BIGINT NOT NULL)");
        jdbc.execute("""
                CREATE TABLE payment_links (
                    id BIGINT PRIMARY KEY,
                    order_id BIGINT NOT NULL,
                    status VARCHAR(32) NOT NULL,
                    payment_method VARCHAR(32) NULL,
                    amount_kopecks BIGINT NOT NULL,
                    confirmed_amount_kopecks BIGINT NULL,
                    paid_at DATETIME(6) NULL,
                    manual_reported_at DATETIME(6) NULL,
                    manual_confirmed_at DATETIME(6) NULL,
                    tbank_payment_id VARCHAR(64) NULL,
                    contractor_evidence_original_link_id BIGINT NULL,
                    row_version BIGINT NOT NULL,
                    updated_at DATETIME(6) NULL
                ) ENGINE=InnoDB
                """);
        for (String column : INTENT_COLUMNS) {
            jdbc.execute("ALTER TABLE payment_links ADD COLUMN " + column + " NULL");
        }
        jdbc.execute("""
                CREATE TABLE contractor_actual_payment_attributions (
                    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    source_kind VARCHAR(32) NOT NULL,
                    source_id BIGINT NOT NULL,
                    evidence_id BIGINT NULL,
                    actual_recipient_type VARCHAR(24) NULL,
                    actual_recipient_profile_id BIGINT NULL,
                    amount_kopecks BIGINT NOT NULL
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE contractor_payment_allocations (
                    id BIGINT PRIMARY KEY,
                    source_type VARCHAR(24) NOT NULL,
                    source_id BIGINT NOT NULL,
                    mode VARCHAR(16) NOT NULL,
                    status VARCHAR(32) NOT NULL,
                    recipient_type VARCHAR(24) NULL,
                    confirmed_kopecks BIGINT NOT NULL DEFAULT 0
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE owner_manual_card_payment_approvals (
                    id BIGINT PRIMARY KEY,
                    payment_link_id BIGINT NOT NULL,
                    order_id BIGINT NOT NULL,
                    status VARCHAR(32) NOT NULL
                ) ENGINE=InnoDB
                """);
        jdbc.execute("""
                CREATE TABLE business_audit_events (
                    event_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
                    created_at DATETIME(6) NOT NULL,
                    actor VARCHAR(150) NOT NULL,
                    source VARCHAR(80) NOT NULL,
                    action VARCHAR(80) NOT NULL,
                    entity_type VARCHAR(40) NOT NULL,
                    entity_id VARCHAR(80) NULL,
                    order_id BIGINT NULL,
                    review_id BIGINT NULL,
                    old_value TEXT NULL,
                    new_value TEXT NULL,
                    details TEXT NULL
                ) ENGINE=InnoDB
                """);
    }
}
