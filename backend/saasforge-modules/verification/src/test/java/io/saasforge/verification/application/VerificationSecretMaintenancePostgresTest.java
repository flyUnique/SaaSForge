package io.saasforge.verification.application;

import io.saasforge.verification.adapter.persistence.mybatis.VerificationChallengeMapper;
import io.saasforge.verification.adapter.persistence.mybatis.VerificationGrantMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Timestamp;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class VerificationSecretMaintenancePostgresTest {
    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void drainsUnvisitedSecretsAcrossTwoAppsAndTenantsWithoutDeletingRowsOrExtendingDeadlines() {
        var ds = new PGSimpleDataSource();
        ds.setURL(POSTGRES.getJdbcUrl()); ds.setUser(POSTGRES.getUsername()); ds.setPassword(POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("create table verification_challenge(id bigint primary key, tenant_id bigint, source_app_id bigint, status text, code_hash text, recipient_address text, expires_at timestamptz, updated_at timestamptz, consumed_at timestamptz, locked_at timestamptz, version_no bigint default 0)");
        jdbc.execute("create table verification_grant(id bigint primary key, tenant_id bigint, source_app_id bigint, status text, grant_code_hash text, expires_at timestamptz, updated_at timestamptz, used_at timestamptz, revoked_at timestamptz, version_no bigint default 0)");
        Instant now = Instant.parse("2026-10-16T08:00:00Z");
        for (long id = 1; id <= 5; id++) {
            jdbc.update("insert into verification_challenge(id,tenant_id,source_app_id,status,code_hash,recipient_address,expires_at,updated_at) values (?,?,?,'PENDING','hash','address',?,?)",
                    id, id <= 2 || id == 5 ? 7L : 8L, id % 2 == 0 ? 12L : 11L,
                    Timestamp.from(id == 5 ? now.plusSeconds(1) : now), Timestamp.from(now.minusSeconds(60)));
        }
        jdbc.update("insert into verification_grant(id,tenant_id,source_app_id,status,grant_code_hash,expires_at,updated_at) values (10,8,12,'ACTIVE','grant-hash',?,?)", Timestamp.from(now), Timestamp.from(now));
        var configuration = new Configuration(new Environment("test", new SpringManagedTransactionFactory(), ds));
        configuration.addMapper(VerificationChallengeMapper.class); configuration.addMapper(VerificationGrantMapper.class);
        var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(configuration));
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(TransactionConfiguration.class);
            context.registerBean(PlatformTransactionManager.class, () -> new DataSourceTransactionManager(ds));
            context.registerBean(VerificationSecretCleanupService.class, () -> new VerificationSecretCleanupService(
                    session.getMapper(VerificationGrantMapper.class), session.getMapper(VerificationChallengeMapper.class)));
            context.refresh();
            var service = context.getBean(VerificationSecretCleanupService.class);
            assertThatThrownBy(() -> service.expireAndClearBatch(now, 0)).isInstanceOf(IllegalArgumentException.class);
            assertThat(service.expireAndClearBatch(now, 2)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from verification_challenge where code_hash is null", Integer.class)).isEqualTo(2);
            assertThat(service.expireAndClearBatch(now, 2)).isEqualTo(2);
            assertThat(service.expireAndClearBatch(now, 2)).isEqualTo(1);
            assertThat(service.expireAndClearBatch(now, 2)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from verification_challenge", Integer.class)).isEqualTo(5);
            assertThat(jdbc.queryForObject("select count(*) from verification_challenge where status='EXPIRED' and code_hash is null and recipient_address is null and version_no=1", Integer.class)).isEqualTo(4);
            assertThat(jdbc.queryForObject("select status from verification_challenge where id=5", String.class)).isEqualTo("PENDING");
            assertThat(jdbc.queryForObject("select status from verification_grant where id=10 and grant_code_hash is null", String.class)).isEqualTo("EXPIRED");
            jdbc.update("insert into verification_challenge(id,tenant_id,source_app_id,status,code_hash,expires_at,updated_at) values (6,7,null,'PENDING','missing-app-hash',?,?)", Timestamp.from(now), Timestamp.from(now));
            assertThatThrownBy(() -> service.expireAndClearBatch(now, 2))
                    .isInstanceOf(RuntimeException.class).hasStackTraceContaining("requires explicit resource, tenant and App IDs");
            assertThat(jdbc.queryForObject("select source_app_id is null and code_hash is not null from verification_challenge where id=6", Boolean.class)).isTrue();
        }
    }

    @org.springframework.context.annotation.Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class TransactionConfiguration { }
}
