package io.saasforge.verification.adapter.retention;

import io.saasforge.verification.adapter.persistence.mybatis.VerificationChallengeMapper;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.time.Instant;
import java.sql.Timestamp;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class VerificationSecretExpiryPostgresTest {
    @Container private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    @Test void expiresUnvisitedChallengesWithoutCrossingScopeOrDeadline() {
        var ds = new PGSimpleDataSource(); ds.setURL(POSTGRES.getJdbcUrl()); ds.setUser(POSTGRES.getUsername()); ds.setPassword(POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("create table verification_challenge(id bigint primary key, tenant_id bigint, source_app_id bigint, status text, code_hash text, recipient_address text, expires_at timestamptz, updated_at timestamptz, consumed_at timestamptz, locked_at timestamptz, version_no bigint default 0)");
        jdbc.execute("create table verification_grant(id bigint primary key, tenant_id bigint, source_app_id bigint, status text, grant_code_hash text, expires_at timestamptz, updated_at timestamptz, used_at timestamptz, revoked_at timestamptz)");
        Instant now = Instant.parse("2026-10-16T08:00:00Z");
        for (long id = 1; id <= 5; id++) {
            jdbc.update("insert into verification_challenge(id,tenant_id,source_app_id,status,code_hash,recipient_address,expires_at,updated_at) values (?,?,?,?,?,?,?,?)", id, id == 4 ? 8L : 7L, id == 3 ? 12L : 11L,
                    id == 2 ? "VERIFIED" : "PENDING", "hash", "address", Timestamp.from(id == 5 ? now.plusSeconds(1) : now), Timestamp.from(now.minusSeconds(300)));
        }
        var config = new Configuration(new Environment("test", new JdbcTransactionFactory(), ds)); config.addMapper(VerificationChallengeMapper.class);
        try (var session = new SqlSessionFactoryBuilder().build(config).openSession(true)) {
            var mapper = session.getMapper(VerificationChallengeMapper.class);
            assertThat(mapper.findPlatformDueSecrets(now, 20))
                    .extracting(row -> org.assertj.core.api.Assertions.tuple(row.resourceId(), row.tenantId(), row.sourceAppId()))
                    .containsExactly(org.assertj.core.api.Assertions.tuple(1L, 7L, 11L),
                            org.assertj.core.api.Assertions.tuple(2L, 7L, 11L),
                            org.assertj.core.api.Assertions.tuple(3L, 7L, 12L),
                            org.assertj.core.api.Assertions.tuple(4L, 8L, 11L));
            assertThat(mapper.clearTerminalSecrets(7L, 11L, io.saasforge.verification.application.VerificationSecretCleanupService.CHALLENGE_STATUSES, now, List.of(1L,2L,3L,4L,5L))).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from verification_challenge where status='EXPIRED' and code_hash is null and recipient_address is null", Integer.class)).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from verification_challenge where code_hash is not null", Integer.class)).isEqualTo(3);
            assertThat(mapper.clearTerminalSecrets(7L, 11L, io.saasforge.verification.application.VerificationSecretCleanupService.CHALLENGE_STATUSES, now, List.of(1L,2L))).isZero();
        }
    }
}
