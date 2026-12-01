package com.hunt.otziv.p_products.status.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

/**
 * V1_10_413 gives a new operation id to an unconfirmed invoice or review-check occurrence whose operation WhatsApp
 * refused before the release (the group hold records it), and to nothing else.
 */
@Testcontainers
class RefusedOrderMessageReleaseMigrationMySqlIntegrationTest {

    private static final String MIGRATION = "db/migration/V1_10_413__release_refused_order_message_operations.sql";
    private static final String REFUSED = "d08e5d44-b335-4046-802f-ecc839dd9631";
    private static final String CHECK = "action:В проверку:На проверке";

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer("mysql@sha256:8b879a3959bc59adcb7281a41950d39cf8c9b3fb23b87b9b62318ce884a7c383")
            .withDatabaseName("refused_order_message_release")
            .withUsername("root")
            .withPassword("root");

    private DataSource dataSource;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        for (String table : List.of("business_audit_events", "whatsapp_group_delivery_blocks",
                "order_client_message_occurrences", "payment_route_change_notification_outbox", "orders")) {
            jdbc.execute("DROP TABLE IF EXISTS " + table);
        }
        // Production collations: these two tables were created as utf8mb4_0900_ai_ci, while the schema default (and
        // so every temporary table of the migration) is utf8mb4_unicode_ci. Comparing text across them fails there.
        jdbc.execute("ALTER DATABASE refused_order_message_release CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
        jdbc.execute("CREATE TABLE orders (order_id BIGINT PRIMARY KEY)");
        run("db/migration/V1_10_279__payment_route_change_notification_outbox.sql");
        run("db/migration/V1_10_305__order_notification_occurrences.sql");
        run("db/migration/V1_10_384__whatsapp_group_delivery_blocks.sql");
        jdbc.execute("ALTER DATABASE refused_order_message_release CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        run("db/migration/V1_10_28__business_audit_events.sql");
        assertThat(jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema = DATABASE() "
                + "AND table_name = 'order_client_message_occurrences' AND column_name = 'logical_kind'", String.class))
                .isEqualTo("utf8mb4_0900_ai_ci");
        occurrence(28966, CHECK, REFUSED, false);
        // Refused too, but the invoice was confirmed afterwards (manual receipt): never reopened.
        occurrence(28100, "action:Опубликовано:Выставлен счет", "11111111-1111-4111-8111-111111111111", true);
        // Unknown outcome without a recorded refusal keeps its id.
        occurrence(28200, CHECK, "22222222-2222-4222-8222-222222222222", false);
        hold("whatsapp_vika", "120363416308128204@g.us", REFUSED);
        hold("whatsapp_anna", "120363000000000001@g.us", "11111111-1111-4111-8111-111111111111");
        // A refused ordinary reminder has no order occurrence.
        hold("whatsapp_anna", "120363000000000002@g.us", "reminder-operation-without-occurrence");
    }

    @Test
    void releasesOnlyTheUnconfirmedRefusedOccurrenceAndRecordsIt() throws Exception {
        run(MIGRATION);

        String released = operation(28966);
        assertThat(released).isNotEqualTo(REFUSED).matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
        assertThat(jdbc.queryForObject("SELECT CONCAT(generation, '|', business_generation, '|', confirmed) "
                + "FROM order_client_message_occurrences WHERE order_id = 28966", String.class)).isEqualTo("2|11|0");
        assertThat(operation(28100)).isEqualTo("11111111-1111-4111-8111-111111111111");
        assertThat(operation(28200)).isEqualTo("22222222-2222-4222-8222-222222222222");
        // The hold stays: the refusing group still stops new sends until the chat is fixed.
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM whatsapp_group_delivery_blocks", Long.class)).isEqualTo(3);
        assertThat(jdbc.queryForList("""
                SELECT CONCAT(entity_id, '|', order_id, '|', source, '|', action, '|', old_value, '|', new_value)
                FROM business_audit_events
                """, String.class)).containsExactly(
                "28966|28966|migration:1.10.413|refused_order_message_released|" + REFUSED + "|" + released);
        assertThat(jdbc.queryForObject("SELECT details FROM business_audit_events", String.class))
                .contains(CHECK).contains("2026-12-01 10:50:57");
    }

    @Test
    void aSecondRunChangesNothing() throws Exception {
        run(MIGRATION);
        String released = operation(28966);
        run(MIGRATION);
        assertThat(operation(28966)).isEqualTo(released);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM business_audit_events", Long.class)).isEqualTo(1);
    }

    private void occurrence(long orderId, String kind, String operation, boolean confirmed) {
        jdbc.update("INSERT INTO order_client_message_occurrences(order_id, logical_kind, operation_id, generation, "
                + "business_generation, confirmed) VALUES (?, ?, ?, 1, 11, ?)", orderId, kind, operation, confirmed);
    }

    private void hold(String client, String group, String operation) {
        jdbc.update("INSERT INTO whatsapp_group_delivery_blocks(client_id, group_id, operation_id, rejected_at) "
                + "VALUES (?, ?, ?, '2026-12-01 10:50:57.675116')", client, group, operation);
    }

    private String operation(long orderId) {
        return jdbc.queryForObject("SELECT operation_id FROM order_client_message_occurrences WHERE order_id = ?",
                String.class, orderId);
    }

    private void run(String script) throws Exception {
        try (var connection = dataSource.getConnection()) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource(script));
        }
    }
}
