package io.saasforge.app.iam.directory;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncItemMapper;
import io.saasforge.iam.adapter.persistence.mybatis.directory.DirectorySyncRunMapper;
import io.saasforge.iam.adapter.persistence.mybatis.directory.IamExternalIdentityMapper;
import io.saasforge.iam.adapter.persistence.mybatis.directory.MybatisDirectorySyncRunRepository;
import io.saasforge.iam.adapter.persistence.mybatis.directory.MybatisExternalIdentityRepository;
import io.saasforge.iam.adapter.persistence.mybatis.user.IamUserMapper;
import io.saasforge.iam.adapter.persistence.mybatis.user.MybatisPlusIamUserRepository;
import io.saasforge.iam.application.directory.DirectoryManagementAuthorization;
import io.saasforge.iam.application.directory.DirectorySyncApplicationService;
import io.saasforge.iam.application.directory.DirectoryUserProvisioningService;
import io.saasforge.iam.core.directory.ConfiguredDirectorySourceRegistry;
import io.saasforge.iam.core.directory.DirectoryPage;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectorySyncExecution;
import io.saasforge.iam.core.directory.DirectorySyncRun;
import io.saasforge.iam.core.directory.DirectorySyncRunStatus;
import io.saasforge.iam.core.directory.DirectoryUserSnapshot;
import io.saasforge.iam.core.user.IamUserStatus;
import io.saasforge.iam.port.directory.DirectorySyncRunRepository;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PermissionDecision;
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

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class DirectorySyncFlowPostgresTest {
    @Test
    void persistsCompleteAndPartialAttemptsWithoutGrantingTenantsAndFencesStaleWorkers() throws Exception {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            var source = new DriverManagerDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword());
            PlatformSchemaFixture.initialize(source);
            var jdbc = new JdbcTemplate(source);
            jdbc.update("INSERT INTO sys_app(id,app_code,app_name,app_type,status,config_payload,created_at,updated_at,version_no) VALUES (2,'admin-b','Admin B','BUSINESS','ACTIVE','{}',now(),now(),0)");
            jdbc.update("INSERT INTO sys_tenant(id,tenant_code,tenant_name,tenant_type,status,isolation_mode,created_at,updated_at) VALUES (2,'admin-b','Admin B','ADMIN','ACTIVE','SHARED_SCHEMA',now(),now())");
            var configuration = new MybatisConfiguration();
            configuration.addMapper(IamUserMapper.class); configuration.addMapper(IamExternalIdentityMapper.class);
            configuration.addMapper(DirectorySyncRunMapper.class); configuration.addMapper(DirectorySyncItemMapper.class);
            var factory = new MybatisSqlSessionFactoryBean(); factory.setDataSource(source); factory.setConfiguration(configuration);
            var session = new SqlSessionTemplate(factory.getObject());
            var users = new MybatisPlusIamUserRepository(session.getMapper(IamUserMapper.class));
            var identities = new MybatisExternalIdentityRepository(session.getMapper(IamExternalIdentityMapper.class));
            var runs = new MybatisDirectorySyncRunRepository(session.getMapper(DirectorySyncRunMapper.class), session.getMapper(DirectorySyncItemMapper.class));
            var ids = new AtomicLong(10_000); var jobs = new AtomicLong(20_000); var mode = new AtomicInteger();
            var failEvents = new AtomicBoolean(); var clock = new MutableClock();
            var manager = new DataSourceTransactionManager(source); var transactions = new TransactionTemplate(manager);
            var key = new DirectorySourceKey("employees", "company-a");
            var registry = new ConfiguredDirectorySourceRegistry(List.of(new DirectorySourceDefinition(key, "员工", Set.of("platform", "admin-b"), 2)),
                    Map.of(key, (coordinate, page, size) -> new DirectoryPage(page, size, mode.get() == 1 && page == 2 ? 4 : 3,
                            page == 1 ? List.of(snapshot("-101", mode.get() == 2), snapshot("-102", false)) : List.of(snapshot(mode.get() == 3 ? "-101" : "-103", false)))));
            var authorization = new DirectoryManagementAuthorization(registry, (context, request) -> context.hasPermission(request.permissionCode())
                    ? PermissionDecision.allowed() : PermissionDecision.denied("FORBIDDEN", "Permission denied"));
            var provisioning = proxy(new DirectoryUserProvisioningService(users, identities,
                    (event, context) -> { if (failEvents.get()) { throw new IllegalStateException("test:publisher-unavailable"); } },
                    ids::incrementAndGet, clock), manager);
            var sync = proxy(new DirectorySyncApplicationService(registry, runs, provisioning, run -> jobs.incrementAndGet(),
                    authorization, execution -> { }, ids::incrementAndGet, clock, manager), manager);
            var firstContext = context(1L, 1L, "platform"); var secondContext = context(2L, 2L, "admin-b");
            long memberships = count(jdbc, "sys_user_tenant"), roles = count(jdbc, "sys_user_role"), organizations = count(jdbc, "sys_org_member");
            var submitted = sync.start(firstContext, "employees", "manual-1");
            assertThat(sync.start(firstContext, "employees", "manual-1").runId()).isEqualTo(submitted.runId());
            var completed = sync.execute(execution(submitted, firstContext, 1, 1L));
            assertThat(completed.status()).isEqualTo(DirectorySyncRunStatus.COMPLETED);
            assertThat(completed.scanComplete()).isTrue();
            assertThat(completed.counts().created()).isEqualTo(3);
            assertThat(sync.items(firstContext, submitted.runId(), 0, 20).total()).isEqualTo(3);
            assertThat(count(jdbc, "sys_user_tenant")).isEqualTo(memberships);
            assertThat(count(jdbc, "sys_user_role")).isEqualTo(roles);
            assertThat(count(jdbc, "sys_org_member")).isEqualTo(organizations);
            assertThat(runs.findScoped(2L, 2L, submitted.runId())).isEmpty();
            assertThatThrownBy(() -> sync.get(secondContext, submitted.runId())).isInstanceOf(IllegalArgumentException.class);
            assertThat(sync.page(secondContext, 0, 20).items()).isEmpty();

            mode.set(1);
            var partial = sync.start(firstContext, "employees", "manual-2");
            assertThatThrownBy(() -> sync.execute(execution(partial, firstContext, 1, 1L))).isInstanceOf(IllegalStateException.class);
            var persisted = sync.get(firstContext, partial.runId());
            assertThat(persisted.status()).isEqualTo(DirectorySyncRunStatus.RUNNING);
            assertThat(persisted.scanComplete()).isFalse();
            assertThat(persisted.counts().processed()).isEqualTo(2);
            assertThat(persisted.lastErrorCode()).isEqualTo("DIRECTORY_INCOMPLETE_SCAN");
            assertThat(identities.findGlobalByKey(key, "-103").orElseThrow().status().name()).isEqualTo("ACTIVE");
            mode.set(0);
            var retry = sync.execute(execution(persisted, firstContext, 2, persisted.fenceNo()));
            assertThat(retry.status()).isEqualTo(DirectorySyncRunStatus.COMPLETED);
            assertThat(sync.items(firstContext, retry.runId(), 0, 20).total()).isEqualTo(5);
            assertThat(sync.items(firstContext, retry.runId(), 0, 20).items().stream().map(item -> item.attempt())).contains(1, 2);

            mode.set(2); failEvents.set(true);
            var issueRun = sync.start(firstContext, "employees", "manual-3");
            var issues = sync.execute(execution(issueRun, firstContext, 1, 1L));
            assertThat(issues.status()).isEqualTo(DirectorySyncRunStatus.COMPLETED_WITH_ISSUES);
            assertThat(issues.counts().failed()).isEqualTo(1);
            assertThat(issues.counts().processed()).isEqualTo(3);
            assertThat(users.findById(identities.findGlobalByKey(key, "-101").orElseThrow().userId()).orElseThrow().status()).isEqualTo(IamUserStatus.ACTIVE);
            failEvents.set(false); mode.set(0);

            mode.set(3);
            var duplicateRun = sync.start(firstContext, "employees", "manual-duplicate");
            assertThatThrownBy(() -> sync.execute(execution(duplicateRun, firstContext, 1, 1L))).isInstanceOf(IllegalStateException.class);
            assertThat(sync.get(firstContext, duplicateRun.runId()).lastErrorCode()).isEqualTo("DIRECTORY_DUPLICATE_UUID");
            sync.reconcileTerminalJob(duplicateRun, duplicateRun.jobId(), "DIRECTORY_JOB_FAILED");
            mode.set(0);
            var staleRun = sync.start(firstContext, "employees", "manual-4");
            var claimed = transactions.execute(status -> {
                var locked = runs.lockScoped(1L, 1L, staleRun.runId()).orElseThrow();
                var next = locked.claim(staleRun.jobId(), 1, clock.instant(), clock.instant().plusSeconds(90));
                assertThat(runs.update(next, locked.versionNo())).isTrue(); return next;
            });
            var competing = sync.start(secondContext, "employees", "manual-other-app");
            assertThatThrownBy(() -> sync.execute(execution(competing, secondContext, 1, 1L))).isInstanceOf(IllegalStateException.class);
            assertThat(sync.get(secondContext, competing.runId()).status()).isEqualTo(DirectorySyncRunStatus.QUEUED);
            clock.now.set(clock.instant().plusSeconds(91));
            var takeover = transactions.execute(status -> {
                var locked = runs.lockScoped(1L, 1L, staleRun.runId()).orElseThrow();
                var next = locked.claim(staleRun.jobId(), 2, clock.instant(), clock.instant().plusSeconds(90));
                assertThat(runs.update(next, locked.versionNo())).isTrue(); return next;
            });
            long itemCountBefore = count(jdbc, "iam_user_directory_sync_item");
            boolean staleWriteAccepted = transactions.execute(status -> {
                var current = runs.lockScoped(1L, 1L, staleRun.runId()).orElseThrow();
                try { current.requireFence(execution(claimed, firstContext, 1, claimed.fenceNo()), clock.instant()); return true; }
                catch (IllegalStateException rejected) { return false; }
            });
            assertThat(staleWriteAccepted).isFalse();
            assertThat(count(jdbc, "iam_user_directory_sync_item")).isEqualTo(itemCountBefore);
            assertThat(runs.update(claimed.incomplete("DIRECTORY_SCAN_FAILED", clock.instant()), claimed.versionNo())).isFalse();
            sync.reconcileTerminalJob(takeover, takeover.jobId(), "DIRECTORY_JOB_TIMEOUT");
            assertThat(sync.get(firstContext, staleRun.runId()).status()).isEqualTo(DirectorySyncRunStatus.FAILED);
            assertThat(sync.execute(execution(takeover, firstContext, 3, takeover.fenceNo())).status()).isEqualTo(DirectorySyncRunStatus.FAILED);
            reconcilesTerminalJobsBehindActiveBacklog(jdbc, runs, sync, clock.instant());
        }
    }

    private static void reconcilesTerminalJobsBehindActiveBacklog(JdbcTemplate jdbc,
            DirectorySyncRunRepository runs, DirectorySyncApplicationService sync, Instant now) {
        var key = new DirectorySourceKey("employees", "company-a");
        var actor = MetadataMaintenanceActor.system("test:directory-reconciliation");
        jdbc.update("""
                insert into iam_user_directory_sync_run (id, source_code, enterprise_namespace, source_app_id, tenant_id,
                    request_key, job_id, requested_by_type, requested_execution_reference, requested_at, status, attempt,
                    scan_complete, processed_count, created_count, updated_count, unchanged_count, departed_count,
                    conflict_count, failed_count, fence_no, version_no)
                select i, 'employees', 'company-a', 1, 1, 'backlog-' || i, i + 1000, 'SYSTEM', 'test:directory-backlog',
                    now() - interval '10 years', 'QUEUED', 0, false, 0, 0, 0, 0, 0, 0, 0, 0, 0
                from generate_series(100, 350) i
                """);
        jdbc.update("""
                insert into async_job (job_id, tenant_id, job_type, biz_type, biz_id, trigger_mode, status, max_attempts,
                    next_run_at, created_at, updated_at, requested_by_type, source_app_id, execution_scope)
                select i + 1000, 1, ?, ?, i::text, 'SCHEDULED', 'PENDING', 3, now(), now(), now(), 'SYSTEM', 1, 'APP'
                from generate_series(100, 350) i
                """, DirectorySyncAsyncSubmitter.JOB_TYPE, DirectorySyncAsyncSubmitter.JOB_TYPE);
        var wrongApp = DirectorySyncRun.queued(351L, key, 1L, 1L, "wrong-scope", actor, now);
        var terminal = DirectorySyncRun.queued(352L, key, 2L, 2L, "terminal", actor, now);
        runs.insert(wrongApp);
        runs.insert(terminal);
        assertThat(runs.update(wrongApp.attachJob(1351L), wrongApp.versionNo())).isTrue();
        assertThat(runs.update(terminal.attachJob(1352L), terminal.versionNo())).isTrue();
        jdbc.update("""
                insert into async_job (job_id, tenant_id, job_type, biz_type, biz_id, trigger_mode, status, max_attempts,
                    next_run_at, created_at, updated_at, requested_by_type, source_app_id, execution_scope)
                values (1351, 1, ?, ?, '351', 'SCHEDULED', 'FAILED', 3, now(), now(), now(), 'SYSTEM', 2, 'APP'),
                       (1352, 2, ?, ?, '352', 'SCHEDULED', 'FAILED', 3, now(), now(), now(), 'SYSTEM', 2, 'APP')
                """, DirectorySyncAsyncSubmitter.JOB_TYPE, DirectorySyncAsyncSubmitter.JOB_TYPE,
                DirectorySyncAsyncSubmitter.JOB_TYPE, DirectorySyncAsyncSubmitter.JOB_TYPE);

        var jobs = mock(AsyncJobRepository.class);
        var job = mock(AsyncJob.class);
        when(jobs.findById(2L, 2L, 1352L)).thenReturn(Optional.of(job));
        when(job.jobId()).thenReturn(1352L);
        when(job.jobType()).thenReturn(DirectorySyncAsyncSubmitter.JOB_TYPE);
        when(job.bizType()).thenReturn(DirectorySyncAsyncSubmitter.JOB_TYPE);
        when(job.bizId()).thenReturn("352");
        when(job.status()).thenReturn(AsyncJobStatus.FAILED);
        new DirectorySyncJobReconciler(jdbc, runs, jobs, sync).reconcile(1);

        assertThat(runs.findScoped(2L, 2L, 352L).orElseThrow().status()).isEqualTo(DirectorySyncRunStatus.FAILED);
        assertThat(runs.findScoped(1L, 1L, 351L).orElseThrow().status()).isEqualTo(DirectorySyncRunStatus.QUEUED);
        verify(jobs).findById(2L, 2L, 1352L);
        verifyNoMoreInteractions(jobs);
    }
    private static long count(JdbcTemplate jdbc, String table) { return jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class); }
    private static DirectoryUserSnapshot snapshot(String uuid, boolean departed) {
        return new DirectoryUserSnapshot(uuid, "ding" + uuid, "union" + uuid, "Fixture " + uuid, null, null, null, departed);
    }
    private static DirectorySyncExecution execution(DirectorySyncRun run, SecurityContext context, int attempt, long fence) {
        return new DirectorySyncExecution(run.runId(), run.jobId(), attempt, context.appContext(), context.tenantId(), fence);
    }
    private static SecurityContext context(Long app, Long tenant, String code) {
        return new SecurityContext(new TenantContext(tenant, "admin-" + tenant, "ADMIN", "Admin", 0L),
                new AppContext(app, code, code, 0L), new SecurityActor(PrincipalType.SYS_USER, 1L, "Operator", "INTERNAL"),
                Set.of(), Set.of("iam:identity-sync:*"), List.of(), "test:directory-flow").withSessionId(31L);
    }
    @SuppressWarnings("unchecked")
    private static <T> T proxy(T target, DataSourceTransactionManager manager) {
        var proxy = new ProxyFactory(target); proxy.setProxyTargetClass(true);
        proxy.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource())); return (T) proxy.getProxy();
    }
    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-10-14T00:00:00Z"));
        public ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(ZoneId zone) { return this; }
        public Instant instant() { return now.get(); }
    }
}
