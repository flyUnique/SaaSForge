package io.saasforge.app.auth.adapter;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshSessionMapper;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshTokenMapper;
import io.saasforge.authsession.adapter.persistence.mybatis.MybatisPlusRefreshSessionRepository;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.authsession.domain.RefreshToken;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class AuthSessionLockOrderPostgresTest {
    @ParameterizedTest @ValueSource(booleans = {false, true})
    void refreshAndRotationDoNotDeadlockExternalRevocation(boolean rotation) throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start(); var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source); var jdbc = new JdbcTemplate(source);
            jdbc.update("INSERT INTO sys_user_external_identity(id,tenant_id,user_id,source_code,enterprise_namespace,external_user_uuid,status,binding_status,maintenance_mode,bound_by_type,bound_execution_reference,bound_at,created_by_type,created_execution_reference,updated_by_type,updated_execution_reference,created_at,updated_at,version_no,authentication_version) VALUES(6001,1,1,'employees','company-a','-1','ACTIVE','BOUND','AUTHENTICATION_ONLY','SYSTEM','test:lock-fixture',now(),'SYSTEM','test:lock-fixture','SYSTEM','test:lock-fixture',now(),now(),0,0)");
            var configuration = new MybatisConfiguration(); configuration.addMapper(AuthRefreshSessionMapper.class); configuration.addMapper(AuthRefreshTokenMapper.class);
            var factory = new MybatisSqlSessionFactoryBean(); factory.setConfiguration(configuration); factory.setDataSource(source);
            var sql = new SqlSessionTemplate(factory.getObject());
            var repository = new MybatisPlusRefreshSessionRepository(sql.getMapper(AuthRefreshSessionMapper.class), sql.getMapper(AuthRefreshTokenMapper.class));
            var transaction = new TransactionTemplate(new DataSourceTransactionManager(source)); var now = Instant.now();
            var context = new SecurityContext(new TenantContext(1L,"admin","ADMIN","Admin",0L), new AppContext(1L,"platform","Platform Console",0L),
                    new SecurityActor(PrincipalType.SYS_USER,1L,"Registered fixture","INTERNAL"), Set.of(),Set.of(),List.of(),"test:locks");
            var session = transaction.execute(status -> repository.saveSession(RefreshSession.create(context, RefreshClientType.ADMIN_WEB,"platform-admin-web",now,now.plusSeconds(3600),now.plusSeconds(7200),SessionAuthenticationOrigin.externalIdentity("employees",6001L,0L))));
            transaction.executeWithoutResult(status -> repository.saveToken(RefreshToken.issue(session.id(),"a".repeat(64),1L,now,now.plusSeconds(3600))));
            var sessionLocked = new CountDownLatch(1); var allowRevocation = new CountDownLatch(1); var refreshPid = new AtomicInteger();
            try (var workers = Executors.newFixedThreadPool(2)) {
                var revoke = workers.submit(() -> transaction.execute(status -> {
                    jdbc.queryForObject("SELECT id FROM auth_refresh_session WHERE id=? FOR UPDATE", Long.class,session.id()); sessionLocked.countDown();
                    try { if (!allowRevocation.await(15,TimeUnit.SECONDS)) throw new AssertionError("revocation interleave not released"); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
                    return repository.revokeExternalIdentityGlobally("employees",6001L,1L,Instant.now(),"event:controlled-revocation");
                }));
                assertThat(sessionLocked.await(10,TimeUnit.SECONDS)).isTrue();
                var refresh = workers.submit(() -> transaction.execute(status -> {
                    refreshPid.set(jdbc.queryForObject("SELECT pg_backend_pid()",Integer.class));
                    return rotation ? repository.findActiveTokenBySessionIdForUpdate(session.id()) : repository.findByTokenHashForUpdate("a".repeat(64));
                }));
                try {
                    await().atMost(Duration.ofSeconds(10)).until(() -> refreshPid.get()>0 && "Lock".equals(jdbc.queryForObject("SELECT wait_event_type FROM pg_stat_activity WHERE pid=?",String.class,refreshPid.get())));
                } finally { allowRevocation.countDown(); }
                var failures = new ArrayList<Throwable>();
                try { assertThat(revoke.get(15,TimeUnit.SECONDS)).isEqualTo(1); } catch (java.util.concurrent.ExecutionException failed) { failures.add(failed.getCause()); }
                try {
                    var bundle = refresh.get(15,TimeUnit.SECONDS);
                    if (rotation) assertThat(bundle).isEmpty(); else assertThat(bundle.orElseThrow().session().status()).isEqualTo(RefreshSessionStatus.REVOKED);
                } catch (java.util.concurrent.ExecutionException failed) { failures.add(failed.getCause()); }
                assertThat(failures).as("both transactions must complete without a PostgreSQL deadlock victim").isEmpty();
                assertThat(repository.findSession(session.id()).orElseThrow().status()).isEqualTo(RefreshSessionStatus.REVOKED);
            }
        }
    }
}
