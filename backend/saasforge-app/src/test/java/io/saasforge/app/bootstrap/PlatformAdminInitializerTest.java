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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class PlatformAdminInitializerTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private final BCryptPasswordHasher passwords = new BCryptPasswordHasher();
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private PlatformAdminInitializer initializer;

    @BeforeEach
    void initialize() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        PlatformSchemaFixture.initialize(source);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        initializer = new PlatformAdminInitializer(jdbc, transactions, passwords, Clock.systemUTC());
    }

    @Test
    void activatesOnlyTheUninitializedAccountAndDoesNotResetPasswordsOnRestart() {
        assertThat(initializer.initialize("admin", "first-password-value", "test-run")).isTrue();
        var hash = jdbc.queryForObject("select password_hash from sys_user where username='admin'", String.class);
        assertThat(passwords.matches("first-password-value", hash)).isTrue();
        assertThat(initializer.initialize("admin", "another-password-value", "test-run")).isFalse();
        assertThat(jdbc.queryForObject("select password_hash from sys_user where username='admin'", String.class)).isEqualTo(hash);
        assertThat(jdbc.queryForMap("select created_by_type,created_by_id,updated_by_type,updated_by_id,updated_execution_reference,version_no from sys_user where username='admin'"))
                .containsEntry("created_by_type", "SYSTEM").containsEntry("created_by_id", null)
                .containsEntry("updated_by_type", "SYSTEM").containsEntry("updated_by_id", null)
                .containsEntry("updated_execution_reference", "bootstrap:test-run").containsEntry("version_no", 1L);
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
    }

    @Test
    void rejectsMissingOrWeakCredentialsWithoutActivatingTheAccount() {
        assertThatThrownBy(() -> initializer.initialize("admin", "short", "test-run"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> initializer.initialize("admin", "first-password-value", ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("select status from sys_user where username='admin'", String.class)).isEqualTo("DISABLED");
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
    }

    @Test
    void cannotReactivateOrResetAnAccountDisabledAfterInitialization() {
        initializer.initialize("admin", "first-password-value", "test-run");
        jdbc.update("update sys_user set status='DISABLED',updated_by_type='SYS_USER',updated_by_id=1,updated_execution_reference=null,updated_at=now(),version_no=version_no+1 where username='admin'");
        assertThat(initializer.initialize("admin", "another-password-value", "test-run")).isFalse();
        assertThat(jdbc.queryForObject("select status from sys_user where username='admin'", String.class)).isEqualTo("DISABLED");
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
    }

    @Test
    void rollsBackWhenPersistenceRejectsActivation() {
        jdbc.execute("""
                create function reject_admin_activation() returns trigger language plpgsql as $$
                begin raise exception 'activation persistence unavailable'; end $$
                """);
        jdbc.execute("create trigger reject_admin_activation after update on sys_user for each row execute function reject_admin_activation()");
        assertThatThrownBy(() -> initializer.initialize("admin", "first-password-value", "test-run"))
                .isInstanceOf(RuntimeException.class).hasStackTraceContaining("activation persistence unavailable");
        assertThat(jdbc.queryForObject("select status from sys_user where username='admin'", String.class))
                .isEqualTo("DISABLED");
        assertThat(jdbc.queryForObject("select password_hash from sys_user where username='admin'", String.class))
                .isEqualTo(PlatformAdminInitializer.UNINITIALIZED_PASSWORD);
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
    }
}
