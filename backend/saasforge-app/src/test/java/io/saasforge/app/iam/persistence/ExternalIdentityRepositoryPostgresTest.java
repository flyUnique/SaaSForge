package io.saasforge.app.iam.persistence;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.iam.adapter.persistence.mybatis.directory.IamExternalIdentityMapper;
import io.saasforge.iam.adapter.persistence.mybatis.directory.MybatisExternalIdentityRepository;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.MybatisPlusIamUserRepository;
import io.saasforge.iam.application.directory.DirectoryUserProvisioningService;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.security.AppContext;
import io.saasforge.testsupport.PlatformSchemaFixture;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExternalIdentityRepositoryPostgresTest {
    @Test
    void persistsTenantScopedUsersAndPreservesInactiveBindingFacts() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source);
            var jdbc = new JdbcTemplate(source);
            jdbc.update("""
                    insert into iam_user_directory_sync_run
                        (id,source_code,enterprise_namespace,source_app_id,tenant_id,request_key,
                         requested_by_type,requested_by_id,requested_at,status,attempt,scan_complete,
                         processed_count,created_count,updated_count,unchanged_count,departed_count,conflict_count,
                         failed_count,fence_no,version_no)
                    values (101,'employees','company-a',1,1,'fixture','SYS_USER',1,now(),'QUEUED',0,false,0,0,0,0,0,0,0,0,0)
                    """);
            var config = new MybatisConfiguration();
            config.addMapper(IamUserMapper.class);
            config.addMapper(IamExternalIdentityMapper.class);
            var factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(source);
            factory.setConfiguration(config);
            var session = new SqlSessionTemplate(factory.getObject());
            {
                var users = new MybatisPlusIamUserRepository(session.getMapper(IamUserMapper.class));
                var identities = new MybatisExternalIdentityRepository(session.getMapper(IamExternalIdentityMapper.class));
                var events = new ArrayList<Long>();
                var failEvents = new AtomicBoolean();
                var ids = new AtomicLong(1000);
                var now = Instant.parse("2026-10-14T00:00:00Z");
                var target = new DirectoryUserProvisioningService(users, identities,
                        (event, context) -> {
                            if (failEvents.get()) { throw new IllegalStateException("test:publisher-unavailable"); }
                            events.add(event.identityId());
                        }, ids::incrementAndGet, Clock.fixed(now, ZoneOffset.UTC));
                var proxy = new ProxyFactory(target);
                proxy.setProxyTargetClass(true);
                proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(source),
                        new AnnotationTransactionAttributeSource()));
                var service = (DirectoryUserProvisioningService) proxy.getProxy();
                var execution = new DirectorySyncExecution(101L, 201L, 1,
                        new AppContext(1L, "platform", "Platform Console", 0L), 1L, 1L);
                var key = new DirectorySourceKey("employees", "company-a");
                var snapshot = new DirectoryUserSnapshot("-101", "ding-a", "union-a", "Employee", null, null, null, false);
                var collision = new DirectoryUserSnapshot("-102", "ding-b", "union-b", "Candidate", null, null, null, false);
                identities.insert(io.saasforge.iam.core.directory.IamExternalIdentity.observed(
                        1002L, 1L, key, collision, null, 101L, execution.actor(), now));
                assertThatThrownBy(() -> service.importUser(key, snapshot, execution)).isInstanceOf(RuntimeException.class);
                assertThat(users.findById(1001L)).isEmpty();
                assertThat(jdbc.queryForObject("select count(*) from sys_user", Integer.class)).isEqualTo(1);
                jdbc.update("delete from sys_user_external_identity where id=1002");
                ids.set(1000);
                var first = service.importUser(key, snapshot, execution);
                assertThat(first.identity().userId()).isPositive();
                assertThat(identities.findByKey(1L, key, "-101")).contains(first.identity());
                identities.insert(io.saasforge.iam.core.directory.IamExternalIdentity.observed(
                        1003L, 2L, key, snapshot, null, 101L, execution.actor(), now));
                assertThat(identities.findByKey(2L, key, "-101"))
                        .hasValueSatisfying(identity -> assertThat(identity.tenantId()).isEqualTo(2L));
                assertThat(users.findById(first.identity().userId()).orElseThrow().passwordHash()).isNull();
                assertThat(jdbc.queryForObject("select count(*) from sys_user_tenant", Integer.class)).isEqualTo(1);
                assertThat(jdbc.queryForObject("select count(*) from sys_user_role", Integer.class)).isEqualTo(1);
                assertThat(jdbc.queryForObject("select count(*) from sys_org_member", Integer.class)).isEqualTo(1);
                assertThat(service.importUser(key, snapshot, execution).outcome().name()).isEqualTo("UNCHANGED");
                var departed = new DirectoryUserSnapshot("-101", "ding-a", "union-a", "Employee", null, null, null, true);
                failEvents.set(true);
                assertThatThrownBy(() -> service.importUser(key, departed, execution)).isInstanceOf(IllegalStateException.class);
                assertThat(users.findById(first.identity().userId()).orElseThrow().status()).isEqualTo(IamUserStatus.ACTIVE);
                assertThat(identities.findById(1L, first.identity().identityId()).orElseThrow().versionNo()).isZero();
                failEvents.set(false);
                var stopped = service.importUser(key, departed, execution);
                assertThat(stopped.outcome().name()).isEqualTo("DEPARTED");
                assertThat(users.findById(first.identity().userId()).orElseThrow().status()).isEqualTo(IamUserStatus.DISABLED);
                assertThat(events).containsExactly(first.identity().identityId());
                assertThat(identities.update(first.identity().synchronize(departed, 101L, execution.actor(), now), 0L)).isFalse();
                service.importUser(key, snapshot, execution);
                assertThat(users.findById(first.identity().userId()).orElseThrow().status()).isEqualTo(IamUserStatus.DISABLED);
                assertThat(jdbc.queryForObject("select count(*) from sys_user_tenant", Integer.class)).isEqualTo(1);
            }
        }
    }
}
