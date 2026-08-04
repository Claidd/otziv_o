package com.hunt.otziv.manager_control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hunt.otziv.manager_control.dto.ManagerControlManagerResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
class ManagerControlReadModelStoreMySqlIntegrationTest {

    private static final String MYSQL_IMAGE =
            "mysql@sha256:8b879a3959bc59adcb7281a41950d39cf8c9b3fb23b87b9b62318ce884a7c383";

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer(MYSQL_IMAGE)
            .withDatabaseName("manager_control_read_model_contract")
            .withUsername("root")
            .withPassword("root");

    private JdbcTemplate jdbc;
    private ManagerControlReadModelStore firstReplica;
    private ManagerControlReadModelStore secondReplica;
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(),
                MYSQL.getUsername(),
                MYSQL.getPassword()
        );
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS manager_control_read_models");
        jdbc.execute("DROP TABLE IF EXISTS command_idempotency");
        jdbc.execute("DROP TABLE IF EXISTS app_settings");
        jdbc.execute("DROP TABLE IF EXISTS managers");
        jdbc.execute("CREATE TABLE managers (manager_id BIGINT NOT NULL PRIMARY KEY) ENGINE=InnoDB");
        jdbc.execute("""
                CREATE TABLE app_settings (
                    setting_key VARCHAR(160) NOT NULL PRIMARY KEY,
                    setting_value VARCHAR(2000) NULL,
                    updated_at DATETIME(6) NOT NULL
                ) ENGINE=InnoDB
                """);
        populate(dataSource, "db/migration/V1_10_174__r2_command_idempotency.sql");
        populate(dataSource, "db/migration/V1_10_215__manager_control_performance_rollout.sql");
        // The migration must remain restart-safe after MySQL's auto-committed DDL.
        populate(dataSource, "db/migration/V1_10_215__manager_control_performance_rollout.sql");

        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
        firstReplica = new ManagerControlReadModelStore(namedJdbc, objectMapper);
        secondReplica = new ManagerControlReadModelStore(namedJdbc, objectMapper);
        transactionTemplate = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @Test
    void newerMutationRejectsDelayedWriterAndDirtyRevisionRollsBackWithBusinessTransaction() {
        long managerId = 41L;
        LocalDate date = LocalDate.of(2026, 8, 4);
        jdbc.update("INSERT INTO managers (manager_id) VALUES (?)", managerId);

        Map<Long, Long> initialRevision = buildTicket(firstReplica, date, managerId);
        assertThat(firstReplica.saveIfUnchanged(
                date,
                List.of(readModel(managerId, "initial")),
                initialRevision
        ).written()).isEqualTo(1);

        Map<Long, Long> delayedWriterRevision = buildTicket(firstReplica, date, managerId);
        transactionTemplate.executeWithoutResult(status -> secondReplica.markDirty(date, managerId));

        ManagerControlReadModelStore.SaveResult staleWrite = firstReplica.saveIfUnchanged(
                date,
                List.of(readModel(managerId, "must-not-resurrect")),
                delayedWriterRevision
        );
        assertThat(staleWrite.written()).isZero();
        assertThat(staleWrite.rejectedAsStale()).isEqualTo(1);
        assertThat(firstReplica.findFresh(date, List.of(managerId), Duration.ofHours(1))).isEmpty();
        assertThat(readModelState(managerId, date)).containsExactly(1L, 0L);

        Map<Long, Long> freshRevision = buildTicket(firstReplica, date, managerId);
        assertThat(firstReplica.saveIfUnchanged(
                date,
                List.of(readModel(managerId, "fresh")),
                freshRevision
        ).written()).isEqualTo(1);

        Map<Long, Long> ownTransactionRevision = transactionTemplate.execute(status -> {
            Map<Long, Long> baseline = firstReplica.captureSourceRevisions(date, List.of(managerId));
            firstReplica.markDirty(date, managerId);
            return Map.of(managerId, baseline.get(managerId) + 1L);
        });
        assertThat(firstReplica.saveIfUnchanged(
                date,
                List.of(readModel(managerId, "fresh-after-own-mutation")),
                ownTransactionRevision
        ).written()).isEqualTo(1);

        assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
            secondReplica.markDirty(date, managerId);
            throw new IllegalStateException("roll back business mutation");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(readModelState(managerId, date)).containsExactly(2L, 1L);
        assertThat(firstReplica.findFresh(date, List.of(managerId), Duration.ofHours(1)))
                .containsKey(managerId);
    }

    @Test
    void concurrentDelayedWriterAndMutationCannotFinishWithAResurrectedSnapshot() throws Exception {
        long managerId = 42L;
        LocalDate date = LocalDate.of(2026, 8, 4);
        jdbc.update("INSERT INTO managers (manager_id) VALUES (?)", managerId);
        Map<Long, Long> expectedRevision = buildTicket(firstReplica, date, managerId);

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> writer = executor.submit(() -> {
                ready.countDown();
                await(start);
                firstReplica.saveIfUnchanged(
                        date,
                        List.of(readModel(managerId, "racing-writer")),
                        expectedRevision
                );
            });
            Future<?> mutation = executor.submit(() -> {
                ready.countDown();
                await(start);
                transactionTemplate.executeWithoutResult(status -> secondReplica.markDirty(date, managerId));
            });
            ready.await();
            start.countDown();
            writer.get();
            mutation.get();
        } finally {
            executor.shutdownNow();
        }

        assertThat(readModelState(managerId, date)).containsExactly(1L, 0L);
        assertThat(firstReplica.findFresh(date, List.of(managerId), Duration.ofHours(1))).isEmpty();
    }

    @Test
    void retentionTombstoneAdvancesRevisionAndRejectsAnOlderWriter() {
        long managerId = 43L;
        LocalDate date = LocalDate.of(2026, 7, 1);
        jdbc.update("INSERT INTO managers (manager_id) VALUES (?)", managerId);
        Map<Long, Long> initialRevision = buildTicket(firstReplica, date, managerId);
        assertThat(firstReplica.saveIfUnchanged(
                date,
                List.of(readModel(managerId, "old-payload")),
                initialRevision
        ).written()).isEqualTo(1);
        Map<Long, Long> delayedWriterRevision = buildTicket(firstReplica, date, managerId);

        assertThat(firstReplica.purgeOlderThan(date.plusDays(1))).isEqualTo(1);
        assertThat(firstReplica.saveIfUnchanged(
                date,
                List.of(readModel(managerId, "must-not-return-after-retention")),
                delayedWriterRevision
        ).written()).isZero();

        assertThat(readModelState(managerId, date)).containsExactly(1L, 0L);
        assertThat(jdbc.queryForObject("""
                SELECT JSON_LENGTH(payload)
                FROM manager_control_read_models
                WHERE manager_id = ? AND control_date = ?
                """, Integer.class, managerId, date)).isZero();
    }

    private Map<Long, Long> buildTicket(
            ManagerControlReadModelStore store,
            LocalDate date,
            long managerId
    ) {
        return transactionTemplate.execute(status -> {
            return store.captureSourceRevisions(date, List.of(managerId));
        });
    }

    private List<Long> readModelState(long managerId, LocalDate date) {
        return jdbc.queryForObject("""
                SELECT source_revision, schema_version
                FROM manager_control_read_models
                WHERE manager_id = ? AND control_date = ?
                """, (rs, rowNum) -> List.of(
                rs.getLong("source_revision"),
                rs.getLong("schema_version")
        ), managerId, date);
    }

    private ManagerControlManagerResponse readModel(long managerId, String name) {
        return new ManagerControlManagerResponse(
                managerId, null, "manager-" + managerId, name, true,
                null, "OPEN", null, null, null, null, null, null,
                0, "A", 0, false, false,
                0, 0, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                "GREEN", 0, 0, 0, 0, 0, 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(),
                0, 0, 0, 0, null
        );
    }

    private void await(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while coordinating replicas", exception);
        }
    }

    private void populate(DataSource dataSource, String classpathResource) {
        new ResourceDatabasePopulator(new ClassPathResource(classpathResource)).execute(dataSource);
    }
}
