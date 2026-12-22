package io.saasforge.app.db;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import io.saasforge.verification.adapter.persistence.mybatis.MybatisPlusVerificationRepository;
import io.saasforge.verification.adapter.persistence.mybatis.VerificationChallengeMapper;
import io.saasforge.verification.adapter.persistence.mybatis.VerificationGrantMapper;
import io.saasforge.verification.application.DefaultGrantAuthenticationService;
import io.saasforge.verification.application.GrantApplicationService;
import io.saasforge.verification.application.RegisteredVerificationPurposePolicyRegistry;
import io.saasforge.verification.application.VerificationException;
import io.saasforge.verification.application.VerificationPurposePolicy;
import io.saasforge.verification.application.command.DeriveGrantCommand;
import io.saasforge.verification.domain.VerificationGrant;
import io.saasforge.verification.domain.VerificationGrantType;
import io.saasforge.verification.domain.VerificationPurpose;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Technical credential lifecycle: issuance actor is supplied by the trusted application service. */
@Testcontainers
class VerificationGrantSchemaPostgresTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    private static final Instant NOW = Instant.parse("2026-10-02T00:00:00Z");
    private static final VerificationPurpose PURPOSE = VerificationPurpose.of("TEST_ACCESS");
    private JdbcTemplate jdbc;
    private MybatisPlusVerificationRepository repository;
    private DefaultGrantAuthenticationService authentication;
    private org.springframework.transaction.PlatformTransactionManager transactions;
    private SqlSessionTemplate sessions;

    @BeforeEach
    void initializeCurrentFlywaySchema() throws Exception {
        var source = new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        var flyway = Flyway.configure().dataSource(source).locations("classpath:db/migration").load();
        flyway.migrate();
        flyway.validate();
        PlatformSchemaFixture.seedScope(source, 2L, 9L);
        PlatformSchemaFixture.seedScope(source, 3L, 9L);
        PlatformSchemaFixture.seedScope(source, 2L, 10L);
        var configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(VerificationGrantMapper.class);
        configuration.addMapper(VerificationChallengeMapper.class);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        sessions = new SqlSessionTemplate(factory.getObject());
        transactions = new org.springframework.jdbc.datasource.DataSourceTransactionManager(source);
        repository = verificationRepository();
        authentication = new DefaultGrantAuthenticationService(repository, value -> "hash:" + value,
                id -> new AppContext(id, "app-" + id, "App " + id, 1), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void ordinaryBearerCanProceedPastGrantDetectionOnAnEmptyFreshSchema() {
        assertThat(authentication.supports("ordinary-login-bearer")).isFalse();
        assertThat(repository.findGrantByCodeHash("hash:ordinary-login-bearer")).isEmpty();
    }

    @Test
    void sharedFixtureAlsoInitializesTheCurrentGrantContract() throws Exception {
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        PlatformSchemaFixture.initialize(jdbc.getDataSource());
        assertThat(authentication.supports("ordinary-login-bearer")).isFalse();
        PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, 9L);
        repository.saveGrant(entry(101L, 2L));
        assertThat(authentication.authenticate("entry-101").appId()).isEqualTo(2L);
    }

    @Test
    void persistsAllGrantTypesAndAuthenticatesEachTokenUsingItsOwnSourceApp() {
        repository.saveGrant(entry(101L, 2L));
        repository.saveGrant(entry(201L, 3L));
        repository.saveGrant(VerificationGrant.session(102L, 9L, 2L, 101L, PURPOSE, "hash:session-a",
                Set.of("test:read"), NOW.plusSeconds(60), "GRANT", "101", NOW));
        repository.saveGrant(VerificationGrant.direct(202L, 9L, 3L, PURPOSE, "hash:direct-b",
                Set.of("test:read"), NOW.plusSeconds(60), "SYS_USER", "31", NOW));

        assertThat(authentication.authenticate("entry-101").appId()).isEqualTo(2L);
        assertThat(authentication.authenticate("entry-201").appId()).isEqualTo(3L);
        assertThat(authentication.authenticate("session-a").appId()).isEqualTo(2L);
        assertThat(authentication.authenticate("direct-b").appId()).isEqualTo(3L);
        assertThat(repository.findGrantById(10L, 101L)).isEmpty();
        var session = repository.findGrantById(9L, 102L).orElseThrow();
        assertThat(session.grantType()).isEqualTo(VerificationGrantType.SESSION);
        assertThat(session.parentGrantId()).isEqualTo(101L);
        assertThat(session.issuedByType()).isEqualTo("GRANT");
        assertThat(session.issuedById()).isEqualTo("101");
        repository.saveGrant(session.markUsed(NOW.plusSeconds(1)));
        var used = repository.findGrantById(9L, 102L).orElseThrow();
        assertThat(used.sourceAppId()).isEqualTo(2L);
        assertThat(used.issuedById()).isEqualTo("101");
        assertThat(used.createdAt()).isEqualTo(NOW);
        assertThat(used.usedAt()).isEqualTo(NOW.plusSeconds(1));
        assertThat(authentication.supports("session-a")).isFalse();
        assertThat(authentication.supports("entry-201")).isTrue();
    }

    @Test
    void rejectsUnknownGrantTypesAndIncompleteParentRelationshipsWithoutDefaults() {
        assertThatThrownBy(() -> insert(301L, 9L, 2L, null, null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert(302L, 9L, 2L, "UNKNOWN", null)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert(303L, 9L, 2L, "SESSION", null)).isInstanceOf(DataIntegrityViolationException.class);
        repository.saveGrant(entry(101L, 2L));
        assertThatThrownBy(() -> insert(304L, 9L, 2L, "ENTRY", 101L)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> insert(305L, 9L, 2L, "DIRECT", 101L)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void sessionDerivationChecksParentExistenceAppAndTenantWithoutPhysicalForeignKeys() {
        repository.saveGrant(entry(101L, 2L));
        repository.saveGrant(entry(201L, 3L));
        var ids = new AtomicLong(401L);
        var policies = new RegisteredVerificationPurposePolicyRegistry(List.of(new VerificationPurposePolicy() {
            @Override public Long sourceAppId() { return null; }
            @Override public VerificationPurpose purpose() { return PURPOSE; }
            @Override public VerificationGrantType initialGrantType() { return VerificationGrantType.ENTRY; }
            @Override public Set<String> sessionGrantScopes() { return Set.of("test:read"); }
            @Override public Duration sessionGrantTtl() { return Duration.ofMinutes(1); }
        }));
        var service = new GrantApplicationService(repository, policies, ids::getAndIncrement,
                () -> "session-" + ids.get(), value -> "hash:" + value, Clock.fixed(NOW, ZoneOffset.UTC));
        var transaction = new org.springframework.transaction.support.TransactionTemplate(transactions);
        for (SecurityContext context : List.of(grantContext(9L, 3L, 101L), grantContext(10L, 2L, 101L),
                grantContext(9L, 2L, 999L), grantContext(9L, 2L, 201L))) {
            assertThatThrownBy(() -> transaction.execute(status ->
                    service.deriveSessionGrant(new DeriveGrantCommand(context, PURPOSE))))
                    .isInstanceOf(VerificationException.class).hasMessage("verification grant is forbidden");
        }
        assertThat(jdbc.queryForObject("select count(*) from verification_grant", Integer.class)).isEqualTo(2);
        for (SecurityContext context : List.of(grantContext(9L, 2L, 101L), grantContext(9L, 3L, 201L))) {
            var derived = transaction.execute(status -> service.deriveSessionGrant(new DeriveGrantCommand(context, PURPOSE)));
            assertThat(repository.findGrantById(9L, derived.grantId())).hasValueSatisfying(grant -> {
                assertThat(grant.parentGrantId()).isEqualTo(context.actor().actorId());
                assertThat(grant.sourceAppId()).isEqualTo(context.appId());
                assertThat(grant.tenantId()).isEqualTo(context.tenantId());
            });
        }
    }

    private static SecurityContext grantContext(Long tenantId, Long appId, Long parentId) {
        return new SecurityContext(new TenantContext(tenantId, "grant", "GRANT", "Grant", 0L),
                new AppContext(appId, "app-" + appId, "App " + appId, 1L),
                new SecurityActor(PrincipalType.GRANT, parentId, "Grant", null),
                Set.of(), Set.of(GrantApplicationService.DERIVE_GRANT_SCOPE), List.of(), null,
                Set.of(), Set.of(), "derive-without-foreign-keys", AuthenticationMethod.BEARER);
    }

    private VerificationGrant entry(Long id, Long appId) {
        return VerificationGrant.entry(id, 9L, appId, PURPOSE, "hash:entry-" + id,
                Set.of("verification:grant:derive"), NOW.plusSeconds(60), "SYS_USER", "31", NOW);
    }

    private void insert(Long id, Long tenantId, Long appId, String type, Long parentId) {
        jdbc.update("""
                insert into verification_grant(id,tenant_id,source_app_id,grant_type,parent_grant_id,purpose,
                    grant_code_hash,scopes,status,expires_at,issued_by_type,issued_by_id,created_at,updated_at,version_no)
                values (?,?,?,?,?,'TEST_ACCESS',?,'["test:read"]','ACTIVE',?,'SYS_USER','31',?,?,0)
                """, id, tenantId, appId, type, parentId, "hash:raw-" + id,
                java.sql.Timestamp.from(NOW.plusSeconds(60)), java.sql.Timestamp.from(NOW), java.sql.Timestamp.from(NOW));
    }
    @Test
    void rejectedCodeCommitsItsNativeFailureCountWhileOuterVerificationRollsBack() {
        var outer = new org.springframework.transaction.support.TransactionTemplate(transactions);
        for (Long app : java.util.List.of(2L, 3L)) {
            Long challengeId = 800L + app;
            repository.saveChallenge(challenge(challengeId, app));
            var recorder = failureRecorder(repository);
            assertThatThrownBy(() -> outer.executeWithoutResult(status -> {
                assertThat(recorder.recordRejectedCode(actorContext(app), challengeId, 5, NOW.plusSeconds(1)))
                        .isEqualTo(io.saasforge.verification.application.VerificationFailureResult.CODE_INVALID);
                throw new IllegalStateException("outer verification rejects invalid code");
            })).hasMessage("outer verification rejects invalid code");
            var stored = repository.findChallengeById(9L, challengeId).orElseThrow();
            assertThat(stored.sourceAppId()).isEqualTo(app);
            assertThat(stored.attemptCount()).isEqualTo(1);
            assertThat(stored.status()).isEqualTo(io.saasforge.verification.domain.VerificationChallengeStatus.PENDING);
        }
        assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isZero();
    }

    @Test
    void challengeLocksAtTheLimitEvenWhenCentralStorageRejectsNewRecords() {
        jdbc.execute("alter table audit_log add constraint test_verification_audit_failure check (false) not valid");
        try {
            for (Long app : java.util.List.of(2L, 3L)) {
                Long challengeId = 900L + app;
                repository.saveChallenge(challenge(challengeId, app));
                var recorder = failureRecorder(repository);
                for (int attempt = 1; attempt <= 5; attempt++) {
                    assertThat(recorder.recordRejectedCode(actorContext(app), challengeId, 5, NOW.plusSeconds(attempt)))
                            .isEqualTo(attempt == 5
                                    ? io.saasforge.verification.application.VerificationFailureResult.LOCKED
                                    : io.saasforge.verification.application.VerificationFailureResult.CODE_INVALID);
                    assertThat(repository.findChallengeById(9L, challengeId).orElseThrow().attemptCount()).isEqualTo(attempt);
                }
                var locked = repository.findChallengeById(9L, challengeId).orElseThrow();
                assertThat(locked.status()).isEqualTo(io.saasforge.verification.domain.VerificationChallengeStatus.LOCKED);
                assertThat(recorder.recordRejectedCode(actorContext(app), challengeId, 5, NOW.plusSeconds(6)))
                        .isEqualTo(io.saasforge.verification.application.VerificationFailureResult.LOCKED);
                assertThat(repository.findChallengeById(9L, challengeId).orElseThrow().attemptCount()).isEqualTo(5);
            }
            assertThat(jdbc.queryForObject("select count(*) from audit_log", Long.class)).isZero();
        } finally {
            jdbc.execute("alter table audit_log drop constraint test_verification_audit_failure");
        }
    }

    private MybatisPlusVerificationRepository verificationRepository() {
        return new MybatisPlusVerificationRepository(sessions.getMapper(VerificationGrantMapper.class),
                sessions.getMapper(VerificationChallengeMapper.class));
    }

    private io.saasforge.verification.application.VerificationFailureRecorder failureRecorder(
            io.saasforge.verification.port.VerificationRepository attempts) {
        var factory = new org.springframework.aop.framework.ProxyFactory(new io.saasforge.verification.application.VerificationFailureRecorder(attempts));
        factory.setProxyTargetClass(true);
        factory.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(transactions,
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        return (io.saasforge.verification.application.VerificationFailureRecorder) factory.getProxy();
    }

    private io.saasforge.security.SecurityContext actorContext(Long app) {
        return io.saasforge.security.SecurityContext.systemExecution(
                new io.saasforge.security.TenantContext(9L, "tenant-9", "BUSINESS", "Tenant", 0),
                new AppContext(app, "app-" + app, "App", 0), "trace-verification-test", "verification-test:" + app);
    }

    private io.saasforge.verification.domain.VerificationChallenge challenge(Long id, Long app) {
        return io.saasforge.verification.domain.VerificationChallenge.pending(id, 9L, app, null,
                io.saasforge.verification.domain.VerificationChannel.SMS, PURPOSE,
                io.saasforge.verification.domain.VerificationSubjectType.SYSTEM, null, null, null,
                "test-recipient", "test-recipient", "recipient-hash", "masked***", "test-secret-code", NOW.plusSeconds(60), "trace-test", NOW);
    }

}
