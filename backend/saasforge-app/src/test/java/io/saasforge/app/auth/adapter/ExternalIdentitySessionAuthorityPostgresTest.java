package io.saasforge.app.auth.adapter;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicy;
import io.saasforge.app.auth.dingtalk.DingtalkSsoPolicyRegistry;
import io.saasforge.app.auth.external.ExternalLoginPolicyResolver;
import io.saasforge.app.iam.directory.ExternalIdentitySessionListener;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshSessionMapper;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshTokenMapper;
import io.saasforge.authsession.adapter.persistence.mybatis.MybatisPlusRefreshSessionRepository;
import io.saasforge.authsession.application.CreateRefreshSessionCommand;
import io.saasforge.authsession.application.RefreshAccessTokenCommand;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.application.RefreshSessionTtlPolicy;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSessionStatus;
import io.saasforge.authsession.domain.SessionAuthenticationOrigin;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamAppClientMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.IamTenantAppMapper;
import io.saasforge.iam.adapter.persistence.mybatis.app.MybatisPlusIamAppClientRepository;
import io.saasforge.iam.adapter.persistence.mybatis.directory.IamExternalIdentityMapper;
import io.saasforge.iam.adapter.persistence.mybatis.directory.MybatisExternalIdentityRepository;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.MybatisPlusIamUserRepository;
import io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.core.directory.ExternalIdentityStateChanged;
import io.saasforge.iam.core.directory.IamExternalIdentity;
import io.saasforge.iam.core.user.IamUser;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.core.user.IamUserType;
import io.saasforge.iam.port.directory.UserDirectoryGateway;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class ExternalIdentitySessionAuthorityPostgresTest {
    @Test void revokesOnlyPriorExternalGenerationsAndNeverResurrectsThemAfterRebinding() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start(); var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source); var jdbc = new JdbcTemplate(source);
            var configuration = new MybatisConfiguration();
            for (var mapper : List.of(IamUserMapper.class, IamExternalIdentityMapper.class, IamAppClientMapper.class, IamTenantAppMapper.class,
                    AuthRefreshSessionMapper.class, AuthRefreshTokenMapper.class)) { configuration.addMapper(mapper); }
            var factory = new MybatisSqlSessionFactoryBean(); factory.setDataSource(source); factory.setConfiguration(configuration);
            var sql = new SqlSessionTemplate(factory.getObject()); var manager = new DataSourceTransactionManager(source);
            var tx = new TransactionTemplate(manager); var now = Instant.parse("2026-10-14T00:00:00Z"); var clock = Clock.fixed(now, ZoneOffset.UTC);
            var users = new MybatisPlusIamUserRepository(sql.getMapper(IamUserMapper.class));
            var identities = new MybatisExternalIdentityRepository(sql.getMapper(IamExternalIdentityMapper.class));
            var clients = new MybatisPlusIamAppClientRepository(sql.getMapper(IamAppClientMapper.class), sql.getMapper(IamTenantAppMapper.class));
            var repository = new MybatisPlusRefreshSessionRepository(sql.getMapper(AuthRefreshSessionMapper.class), sql.getMapper(AuthRefreshTokenMapper.class));
            var actor = MetadataMaintenanceActor.system("test:external-session-fixture");
            users.insert(new IamUser(5001L, IamUserType.INTERNAL, "existing-account", null, null, "synthetic-native-hash", "Local user",
                    IamUserStatus.ACTIVE, false, null, now, now, actor, actor, 0L));
            var key = new DirectorySourceKey("employees", "company-a");
            var candidate = IamExternalIdentity.observed(6001L, 1L, key, new DirectoryUserSnapshot("-101", "ding-a", null, "Employee", null, null, null, false),
                    null, null, actor, now); identities.insert(candidate);
            var bound = candidate.bind(5001L, new MetadataMaintenanceActor(PrincipalType.SYS_USER, 1L, null), now);
            assertThat(identities.update(bound, candidate.versionNo())).isTrue();
            var sources = new ConfiguredDirectorySourceRegistry(List.of(new DirectorySourceDefinition(key, "员工", Set.of("platform"), 100)), Map.of(key, mock(UserDirectoryGateway.class)));
            var policy = new DingtalkSsoPolicy(1L, 1L, "tenant-a", "tenant-a-dingtalk", "platform-admin-web", key,
                    URI.create("https://sso.example.test/login-ding.html#/login"), URI.create("https://api.example.test/"),
                    URI.create("https://web.example.test/login/external/dingtalk/callback"), "saasforge", "synthetic-app");
            var authority = new IamExternalSessionAuthority(identities, users,
                    new ExternalLoginPolicyResolver(List.of(new DingtalkSsoPolicyRegistry(List.of(policy)))), sources, clients);
            var sequence = new AtomicInteger(); var target = new RefreshSessionService(repository, () -> "synthetic-refresh-" + sequence.incrementAndGet(),
                    token -> "hash:" + token, clock, new RefreshSessionTtlPolicy(Duration.ofDays(7), Duration.ofDays(30), Duration.ofDays(90)), authority);
            var proxy = new ProxyFactory(target); proxy.setProxyTargetClass(true); proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
            var sessions = (RefreshSessionService) proxy.getProxy();
            var app = new AppContext(1L, "platform", "Platform Console", 0L);
            // The fixture explicitly represents a manually authorized member; provisioning did not create this association.
            jdbc.update("INSERT INTO sys_user_tenant(id,user_id,tenant_id,status,created_at,updated_at) VALUES (7001,5001,1,'ACTIVE',now(),now())");
            var context = new SecurityContext(new TenantContext(1L, "admin", "ADMIN", "Admin", 0L), app,
                    new SecurityActor(PrincipalType.SYS_USER, 5001L, "Local user", "INTERNAL"), Set.of(), Set.of(), List.of(), "test:external-login");
            var origin = SessionAuthenticationOrigin.externalIdentity("employees", 6001L, bound.authenticationVersion());
            var external = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB, "platform-admin-web", origin));
            var nativeSession = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB, "platform-admin-web", SessionAuthenticationOrigin.nativeAuthentication()));
            assertThat(repository.findSession(external.sessionId()).orElseThrow().origin()).isEqualTo(origin);
            var listener = new ExternalIdentitySessionListener(sessions, identities, id -> app);
            var event = new EventEnvelope("test:external-unbound", ExternalIdentityStateChanged.EVENT_TYPE, 1, "sys_user_external_identity", "6001", now,
                    new io.saasforge.iam.core.directory.ExternalIdentityStateChanged(6001L, "employees").payload(), context.actorEventAttributes());
            var unbound = bound.unbind(1L, new MetadataMaintenanceActor(PrincipalType.SYS_USER, 1L, null), now);
            tx.executeWithoutResult(status -> { assertThat(identities.update(unbound, bound.versionNo())).isTrue(); listener.onEvent(event); });
            assertThat(repository.findSession(external.sessionId()).orElseThrow().status()).isEqualTo(RefreshSessionStatus.REVOKED);
            assertThat(repository.findSession(nativeSession.sessionId()).orElseThrow().status()).isEqualTo(RefreshSessionStatus.ACTIVE);
            assertThat(users.findById(5001L).orElseThrow().passwordHash()).isEqualTo("synthetic-native-hash");
            assertThat(sessions.refresh(new RefreshAccessTokenCommand(nativeSession.refreshToken(), RefreshClientType.ADMIN_WEB, "platform-admin-web", principal -> context)).sessionId())
                    .isEqualTo(nativeSession.sessionId());
            var rebound = unbound.bind(5001L, new MetadataMaintenanceActor(PrincipalType.SYS_USER, 1L, null), now);
            assertThat(identities.update(rebound, unbound.versionNo())).isTrue();
            assertThatThrownBy(() -> authority.requireIdentityCurrent(origin, 5001L, app, "platform-admin-web", 1L)).isInstanceOf(RuntimeException.class);
            var current = sessions.create(new CreateRefreshSessionCommand(context, RefreshClientType.ADMIN_WEB, "platform-admin-web",
                    SessionAuthenticationOrigin.externalIdentity("employees", 6001L, rebound.authenticationVersion())));
            tx.executeWithoutResult(status -> listener.onEvent(event));
            assertThat(repository.findSession(current.sessionId()).orElseThrow().status()).isEqualTo(RefreshSessionStatus.ACTIVE);
            assertThat(repository.findSession(external.sessionId()).orElseThrow().status()).isEqualTo(RefreshSessionStatus.REVOKED);
        }
    }
}
