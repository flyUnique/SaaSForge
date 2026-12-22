package io.saasforge.app.bootstrap;

import io.saasforge.iam.adapter.security.password.BCryptPasswordHasher;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class PlatformAdminInitializationIntegrationTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private final BCryptPasswordHasher passwords = new BCryptPasswordHasher();
    private JdbcTemplate jdbc;
    private PlatformAdminInitializer initializer;

    @BeforeEach
    void initialize() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        PlatformSchemaFixture.initialize(source);
        var clock = Clock.fixed(jdbc.queryForObject("select updated_at from sys_user where username='admin'", java.sql.Timestamp.class).toInstant().plusSeconds(1), ZoneOffset.UTC);
        initializer = new PlatformAdminInitializer(jdbc,
                new TransactionTemplate(new DataSourceTransactionManager(source)), passwords, clock);
    }

    @Test
    void commitsActivationWithRealExecutionSourceAndNeverResetsTheCredential() {
        assertThat(initializer.initialize("admin", "first-password-value", "integration-run")).isTrue();
        var hash = jdbc.queryForObject("select password_hash from sys_user where username='admin'", String.class);
        assertThat(passwords.matches("first-password-value", hash)).isTrue();
        assertThat(jdbc.queryForMap("select updated_by_type,updated_by_id,updated_execution_reference from sys_user where username='admin'"))
                .containsEntry("updated_by_type", "SYSTEM").containsEntry("updated_by_id", null)
                .containsEntry("updated_execution_reference", "bootstrap:integration-run");
        assertThat(initializer.initialize("admin", "another-password-value", "second-run")).isFalse();
        assertThat(jdbc.queryForObject("select password_hash from sys_user where username='admin'", String.class)).isEqualTo(hash);
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
    }

    @Test
    void activationWorksWhenCentralAuditWritesAreUnavailable() {
        jdbc.execute("""
                create function reject_bootstrap_audit() returns trigger language plpgsql as $$
                begin raise exception 'bootstrap audit unavailable'; end $$
                """);
        jdbc.execute("create trigger reject_bootstrap_audit before insert on audit_log for each row execute function reject_bootstrap_audit()");
        assertThat(initializer.initialize("admin", "first-password-value", "integration-run")).isTrue();
        assertThat(jdbc.queryForObject("select status from sys_user where username='admin'", String.class)).isEqualTo("ACTIVE");
        assertThat(passwords.matches("first-password-value", jdbc.queryForObject("select password_hash from sys_user where username='admin'", String.class))).isTrue();
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
    }

    @Test
    void concurrentStartupActivatesOnceAndRecordsOnlyTheWinningCredential() throws Exception {
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> {
                start.await();
                return initializer.initialize("admin", "first-password-value", "first-process");
            });
            var second = workers.submit(() -> {
                start.await();
                return initializer.initialize("admin", "second-password-value", "second-process");
            });
            start.countDown();
            boolean firstActivated = first.get(10, TimeUnit.SECONDS);
            boolean secondActivated = second.get(10, TimeUnit.SECONDS);
            assertThat(firstActivated).isNotEqualTo(secondActivated);
            String winnerPassword = firstActivated ? "first-password-value" : "second-password-value";
            String winnerReference = firstActivated ? "bootstrap:first-process" : "bootstrap:second-process";
            var hash = jdbc.queryForObject("select password_hash from sys_user where username='admin'", String.class);
            assertThat(passwords.matches(winnerPassword, hash)).isTrue();
            assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select updated_execution_reference from sys_user where username='admin'", String.class)).isEqualTo(winnerReference);
        }
    }
}
