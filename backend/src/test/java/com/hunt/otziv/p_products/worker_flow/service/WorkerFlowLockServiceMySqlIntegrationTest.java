package com.hunt.otziv.p_products.worker_flow.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.hunt.otziv.p_products.worker_flow.model.WorkerFlowLock;
import com.hunt.otziv.p_products.worker_flow.repository.WorkerFlowLockRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;

@Testcontainers
class WorkerFlowLockServiceMySqlIntegrationTest {

    private static final String MYSQL_IMAGE =
            "mysql@sha256:8b879a3959bc59adcb7281a41950d39cf8c9b3fb23b87b9b62318ce884a7c383";
    private static final String LOCK_KEY = "worker-flow:88";

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer(MYSQL_IMAGE)
            .withDatabaseName("worker_flow_lock_contract")
            .withUsername("root")
            .withPassword("root");

    private JdbcTemplate jdbc;
    private LocalContainerEntityManagerFactoryBean entityManagerFactoryBean;
    private WorkerFlowLockService firstReplica;
    private WorkerFlowLockService secondReplica;

    @BeforeEach
    void setUp() {
        DataSource dataSource = new DriverManagerDataSource(
                MYSQL.getJdbcUrl(),
                MYSQL.getUsername(),
                MYSQL.getPassword()
        );
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS worker_flow_lock_orders");
        jdbc.execute("DROP TABLE IF EXISTS worker_flow_locks");
        jdbc.execute("""
                CREATE TABLE worker_flow_locks (
                    lock_key VARCHAR(150) NOT NULL,
                    worker_id BIGINT NULL,
                    locked_at DATETIME(6) NOT NULL,
                    updated_at DATETIME(6) NOT NULL,
                    PRIMARY KEY (lock_key)
                ) ENGINE=InnoDB
                """);
        new ResourceDatabasePopulator(new ClassPathResource(
                "db/migration/V1_10_217__worker_flow_lock_generations.sql"
        )).execute(dataSource);

        entityManagerFactoryBean = entityManagerFactory(dataSource);
        EntityManagerFactory entityManagerFactory = Objects.requireNonNull(
                entityManagerFactoryBean.getObject()
        );
        JpaTransactionManager transactionManager = new JpaTransactionManager(entityManagerFactory);

        firstReplica = transactionalService(repository(entityManagerFactory), transactionManager);
        secondReplica = transactionalService(repository(entityManagerFactory), transactionManager);
    }

    @AfterEach
    void tearDown() {
        if (entityManagerFactoryBean != null) {
            entityManagerFactoryBean.destroy();
        }
    }

    @Test
    void concurrentAbsentRowCreatesOneLockAndKeepsManagedGenerationCollectionConsistent() throws Exception {
        Set<Long> initialGeneration = Set.of(101L, 102L);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Boolean> first = executor.submit(() -> syncAfterBarrier(
                    firstReplica,
                    initialGeneration,
                    ready,
                    start
            ));
            Future<Boolean> second = executor.submit(() -> syncAfterBarrier(
                    secondReplica,
                    initialGeneration,
                    ready,
                    start
            ));

            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(first.get(20, TimeUnit.SECONDS)).isTrue();
            assertThat(second.get(20, TimeUnit.SECONDS)).isTrue();
        } finally {
            start.countDown();
            executor.shutdownNow();
            executor.awaitTermination(5, TimeUnit.SECONDS);
        }

        assertThat(parentRowCount()).isEqualTo(1);
        assertThat(storedGeneration()).containsExactly(101L, 102L);

        assertThat(secondReplica.syncPublicationLock(
                LOCK_KEY,
                88L,
                true,
                true,
                Set.of(201L, 202L)
        )).isTrue();

        assertThat(parentRowCount()).isEqualTo(1);
        assertThat(storedGeneration()).containsExactly(201L, 202L);
    }

    private boolean syncAfterBarrier(
            WorkerFlowLockService replica,
            Set<Long> activeOrderIds,
            CountDownLatch ready,
            CountDownLatch start
    ) throws InterruptedException {
        ready.countDown();
        start.await();
        return replica.syncPublicationLock(LOCK_KEY, 88L, true, true, activeOrderIds);
    }

    private int parentRowCount() {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM worker_flow_locks WHERE lock_key = ?",
                Integer.class,
                LOCK_KEY
        );
    }

    private List<Long> storedGeneration() {
        return jdbc.queryForList(
                "SELECT order_id FROM worker_flow_lock_orders WHERE lock_key = ? ORDER BY order_id",
                Long.class,
                LOCK_KEY
        );
    }

    private LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
        HibernateJpaVendorAdapter vendorAdapter = new HibernateJpaVendorAdapter();
        vendorAdapter.setGenerateDdl(false);
        vendorAdapter.setShowSql(false);

        Properties properties = new Properties();
        properties.setProperty("hibernate.hbm2ddl.auto", "validate");
        properties.setProperty("hibernate.dialect", "org.hibernate.dialect.MySQLDialect");
        properties.setProperty("hibernate.jdbc.time_zone", "UTC");

        LocalContainerEntityManagerFactoryBean factory =
                new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(dataSource);
        factory.setJpaVendorAdapter(vendorAdapter);
        factory.setManagedTypes(PersistenceManagedTypes.of(WorkerFlowLock.class.getName()));
        factory.setJpaProperties(properties);
        factory.afterPropertiesSet();
        return factory;
    }

    private WorkerFlowLockRepository repository(EntityManagerFactory entityManagerFactory) {
        EntityManager sharedEntityManager = SharedEntityManagerCreator.createSharedEntityManager(
                entityManagerFactory
        );
        return new JpaRepositoryFactory(sharedEntityManager)
                .getRepository(WorkerFlowLockRepository.class);
    }

    private WorkerFlowLockService transactionalService(
            WorkerFlowLockRepository repository,
            JpaTransactionManager transactionManager
    ) {
        WorkerFlowLockService target = new WorkerFlowLockService(repository);
        TransactionInterceptor interceptor = new TransactionInterceptor(
                transactionManager,
                new AnnotationTransactionAttributeSource()
        );
        ProxyFactory proxyFactory = new ProxyFactory(target);
        proxyFactory.setProxyTargetClass(true);
        proxyFactory.addAdvice(interceptor);
        return (WorkerFlowLockService) proxyFactory.getProxy();
    }
}
