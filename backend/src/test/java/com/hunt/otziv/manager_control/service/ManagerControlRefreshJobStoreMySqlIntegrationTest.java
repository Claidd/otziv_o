package com.hunt.otziv.manager_control.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.ActiveRefreshConflictException;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.ClaimedRefreshJob;
import com.hunt.otziv.manager_control.service.ManagerControlRefreshJobStore.RefreshJob;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
class ManagerControlRefreshJobStoreMySqlIntegrationTest {

    private static final String MYSQL_IMAGE =
            "mysql@sha256:8b879a3959bc59adcb7281a41950d39cf8c9b3fb23b87b9b62318ce884a7c383";

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer(MYSQL_IMAGE)
            .withDatabaseName("manager_control_refresh_contract")
            .withUsername("root")
            .withPassword("root");

    private JdbcTemplate jdbc;
    private ManagerControlRefreshJobStore firstReplica;
    private ManagerControlRefreshJobStore secondReplica;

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
        // MySQL DDL auto-commits. Prove that a repaired/retried migration does
        // not fail on indexes left behind by an interrupted first attempt.
        populate(dataSource, "db/migration/V1_10_215__manager_control_performance_rollout.sql");

        NamedParameterJdbcTemplate namedJdbc = new NamedParameterJdbcTemplate(dataSource);
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        firstReplica = transactionalStore(namedJdbc, transactionManager);
        secondReplica = transactionalStore(namedJdbc, transactionManager);
    }

    @Test
    void duplicateSubmissionIsDurableAndOnlyTheFirstCallerOwnsScheduling() {
        RefreshJob first = firstReplica.createOrFind(7L, 4L, 55L);
        jdbc.update(
                "UPDATE command_idempotency SET created_at = TIMESTAMPADD(MINUTE, -10, created_at) "
                        + "WHERE command_idempotency_id = ?",
                first.rowId()
        );
        RefreshJob duplicate = secondReplica.createOrFind(7L, 4L, 55L);

        assertThat(first.newlyCreated()).isTrue();
        assertThat(duplicate.newlyCreated()).isFalse();
        assertThat(duplicate.rowId()).isEqualTo(first.rowId());
        assertThat(duplicate.jobId()).isEqualTo(first.jobId());
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM command_idempotency WHERE resource_type = 'manager_control_refresh'",
                Integer.class
        )).isEqualTo(1);
    }

    @Test
    void concurrentReplicasCoalesceOnOneActiveJob() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<RefreshJob> first = executor.submit(() -> {
                start.await();
                return firstReplica.createOrFind(7L, 4L, 55L);
            });
            Future<RefreshJob> second = executor.submit(() -> {
                start.await();
                return secondReplica.createOrFind(7L, 4L, 55L);
            });
            start.countDown();

            List<RefreshJob> jobs = List.of(first.get(), second.get());
            assertThat(jobs).extracting(RefreshJob::rowId).containsOnly(jobs.getFirst().rowId());
            assertThat(jobs).extracting(RefreshJob::jobId).containsOnly(jobs.getFirst().jobId());
            assertThat(jobs).filteredOn(RefreshJob::newlyCreated).hasSize(1);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void summaryCoversDetailButActiveDetailConflictsWithSummary() {
        RefreshJob summary = firstReplica.createOrFind(7L, 4L, null);
        RefreshJob coveredDetail = secondReplica.createOrFind(7L, 4L, 55L);

        assertThat(coveredDetail.rowId()).isEqualTo(summary.rowId());
        assertThat(coveredDetail.managerId()).isNull();

        RefreshJob detail = firstReplica.createOrFind(8L, 4L, 55L);
        assertThatThrownBy(() -> secondReplica.createOrFind(8L, 4L, null))
                .isInstanceOf(ActiveRefreshConflictException.class);
        assertThat(detail.managerId()).isEqualTo(55L);
    }

    @Test
    void terminalJobAllowsFreshSubmission() {
        RefreshJob first = firstReplica.createOrFind(7L, 4L, 55L);
        ClaimedRefreshJob claim = firstReplica.claim(first.rowId(), "replica-a", Duration.ofMinutes(15))
                .orElseThrow();
        assertThat(firstReplica.markSucceeded(claim)).isTrue();

        RefreshJob next = secondReplica.createOrFind(7L, 4L, 55L);

        assertThat(next.newlyCreated()).isTrue();
        assertThat(next.rowId()).isNotEqualTo(first.rowId());
        assertThat(next.jobId()).isNotEqualTo(first.jobId());
    }

    @Test
    void claimIsSingleOwnerAndQueueRejectionCanReleaseForAnotherReplica() {
        RefreshJob queued = firstReplica.createOrFind(7L, 4L, null);
        ClaimedRefreshJob firstClaim = firstReplica.claim(
                queued.rowId(),
                "replica-a",
                Duration.ofMinutes(15)
        ).orElseThrow();

        assertThat(secondReplica.claim(queued.rowId(), "replica-b", Duration.ofMinutes(15))).isEmpty();
        assertThat(firstReplica.releaseClaim(firstClaim)).isTrue();

        ClaimedRefreshJob recovered = secondReplica.claim(
                queued.rowId(),
                "replica-b",
                Duration.ofMinutes(15)
        ).orElseThrow();
        assertThat(secondReplica.markSucceeded(recovered)).isTrue();
        assertThat(firstReplica.markFailed(firstClaim, "STALE_OWNER")).isFalse();
        assertThat(firstReplica.findVisible(queued.jobId(), 7L, false))
                .get()
                .extracting(RefreshJob::status)
                .isEqualTo("SUCCEEDED");
    }

    @Test
    void jobStatusIsObjectScopedAndNoUsernameOrTokenIsPersisted() {
        RefreshJob job = firstReplica.createOrFind(7L, 4L, 55L);

        assertThat(firstReplica.findVisible(job.jobId(), 7L, false)).isPresent();
        assertThat(firstReplica.findVisible(job.jobId(), 8L, false)).isEmpty();
        assertThat(firstReplica.findVisible(job.jobId(), 8L, true)).isPresent();

        String scope = jdbc.queryForObject(
                "SELECT command_scope FROM command_idempotency WHERE command_idempotency_id = ?",
                String.class,
                job.rowId()
        );
        assertThat(scope).isEqualTo("manager-control-refresh:v1:user:7:epoch:4");
        assertThat(scope).doesNotContain("Bearer", "token", "@", "private-user");
    }

    @Test
    void queueHealthTracksPendingInProgressAndCompletedJobsWithoutIdentifiers() {
        assertThat(firstReplica.queueHealth())
                .satisfies(health -> {
                    assertThat(health.pending()).isZero();
                    assertThat(health.inProgress()).isZero();
                    assertThat(health.oldestActiveAgeSeconds()).isZero();
                    assertThat(health.lastSuccessAgeSeconds()).isEqualTo(-1L);
                });

        RefreshJob pending = firstReplica.createOrFind(7L, 4L, 55L);
        assertThat(secondReplica.queueHealth())
                .satisfies(health -> {
                    assertThat(health.pending()).isEqualTo(1L);
                    assertThat(health.inProgress()).isZero();
                    assertThat(health.oldestActiveAgeSeconds()).isGreaterThanOrEqualTo(0L);
                });

        ClaimedRefreshJob claimed = secondReplica.claim(
                pending.rowId(),
                "replica-b",
                Duration.ofMinutes(15)
        ).orElseThrow();
        assertThat(firstReplica.queueHealth())
                .satisfies(health -> {
                    assertThat(health.pending()).isZero();
                    assertThat(health.inProgress()).isEqualTo(1L);
                });

        assertThat(secondReplica.markSucceeded(claimed)).isTrue();
        assertThat(firstReplica.queueHealth())
                .satisfies(health -> {
                    assertThat(health.pending()).isZero();
                    assertThat(health.inProgress()).isZero();
                    assertThat(health.oldestActiveAgeSeconds()).isZero();
                    assertThat(health.lastSuccessAgeSeconds()).isGreaterThanOrEqualTo(0L);
                });
    }

    private void populate(DataSource dataSource, String classpathResource) {
        new ResourceDatabasePopulator(new ClassPathResource(classpathResource)).execute(dataSource);
    }

    private ManagerControlRefreshJobStore transactionalStore(
            NamedParameterJdbcTemplate namedJdbc,
            DataSourceTransactionManager transactionManager
    ) {
        ManagerControlRefreshJobStore target = new ManagerControlRefreshJobStore(namedJdbc);
        TransactionInterceptor interceptor = new TransactionInterceptor(
                transactionManager,
                new AnnotationTransactionAttributeSource()
        );
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(interceptor);
        return (ManagerControlRefreshJobStore) proxyFactory.getProxy();
    }
}
