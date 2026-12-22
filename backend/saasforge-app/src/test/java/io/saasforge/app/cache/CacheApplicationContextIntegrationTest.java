package io.saasforge.app.cache;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.cache.adapter.metadata.NativeMetadataContentCache;
import io.saasforge.ai.autoconfigure.AiCacheAutoConfiguration;
import io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration;
import io.saasforge.cache.autoconfigure.CachePersistenceAutoConfiguration;
import io.saasforge.cache.autoconfigure.CacheRuntimeAutoConfiguration;
import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.cache.application.CachePolicyRefreshService;
import io.saasforge.cache.application.CachePolicySnapshotLoader;
import io.saasforge.cache.core.AtomicCachePolicySnapshotStore;
import io.saasforge.cache.core.CacheDataScope;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyMutation;
import io.saasforge.cache.core.CachePolicyResolver;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.metadatachange.autoconfigure.MetadataChangePersistenceAutoConfiguration;
import io.saasforge.metadatachange.autoconfigure.MetadataChangeRuntimeAutoConfiguration;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.autoconfigure.MetadataPublicationPersistenceAutoConfiguration;
import io.saasforge.notification.autoconfigure.NotificationCacheAutoConfiguration;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class CacheApplicationContextIntegrationTest {
    @Test void defaultMetadataCacheWorksInRealReadOnlyTransactionsAcrossTwoAppsWithoutRedis() {
        var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        runner()
                .withBean(io.micrometer.core.instrument.MeterRegistry.class, () -> meters).run(c -> {
            assertThat(c).hasNotFailed();
            var service = c.getBean(CachePolicyManagementService.class);
            var reader = c.getBean(io.saasforge.metadatachange.port.MetadataRevisionReader.class);
            assertThat(AopUtils.isAopProxy(reader)).isTrue();
            assertThat(c.getBean(CachePolicyRefreshService.class).refresh().successful()).isTrue();
            var transactions = new org.springframework.transaction.support.TransactionTemplate(c.getBean(org.springframework.transaction.PlatformTransactionManager.class));
            for (long app : List.of(2L, 3L)) {
                var context = new SecurityContext(new TenantContext(9L, "platform", "PLATFORM", "Platform", 1),
                        new AppContext(app, "test", "Test", 1), context().actor(), Set.of(), context().permissionCodes(), List.of(), "test");
                var saved = service.save(context, new CachePolicyMutation(MetadataScope.APP, "ai-prompt-content", CachePolicy.off(), 0));
                var identity = new io.saasforge.metadatachange.core.MetadataIdentity(MetadataScope.APP, app, "CACHE_POLICY", "ai-prompt-content");
                var first = reader.get(context, identity, saved.metadataRevisionId());
                assertThat(first.snapshot()).isNotNull();
                assertThat(reader.get(context, identity, saved.metadataRevisionId()).snapshot()).isEqualTo(first.snapshot());
                var source = meters.get("saasforge.cache.operations").tags("scene", "metadata-version-content", "mode", "LOCAL", "operation", "source", "result", "found").counter();
                assertThat(source.count()).isEqualTo(app == 2L ? 1 : 4);
                transactions.executeWithoutResult(status -> {
                    reader.get(context, identity, saved.metadataRevisionId());
                    reader.get(context, identity, saved.metadataRevisionId());
                });
                assertThat(source.count()).isEqualTo(app == 2L ? 3 : 6);
                var wrong = new io.saasforge.metadatachange.core.MetadataIdentity(MetadataScope.APP, app == 2L ? 3L : 2L, "CACHE_POLICY", "ai-prompt-content");
                assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> reader.get(context, wrong, saved.metadataRevisionId())))
                        .isInstanceOf(io.saasforge.error.ApplicationException.class);
            }
        });
    }
    @Container static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final org.testcontainers.containers.GenericContainer<?> REDIS = new org.testcontainers.containers.GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    @org.springframework.boot.test.context.TestConfiguration(proxyBeanMethods = false)
    static class RedisFixture {
        @org.springframework.context.annotation.Bean(destroyMethod = "shutdown")
        org.redisson.api.RedissonClient redissonClient() {
            var config = new org.redisson.config.Config();
            config.setThreads(2).setNettyThreads(2);
            config.useSingleServer().setConnectionMinimumIdleSize(1).setConnectionPoolSize(4)
                    .setAddress("redis://" + REDIS.getHost() + ":" + REDIS.getMappedPort(6379));
            return org.redisson.Redisson.create(config);
        }
    }
    JdbcTemplate jdbc;
    @BeforeEach void setup() throws Exception {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword()));
        jdbc.execute("drop schema public cascade");
        jdbc.execute("create schema public");
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(jdbc.getDataSource());
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, 1L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 3L, 1L);
    }
    ApplicationContextRunner runner() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(
                DataSourceAutoConfiguration.class, DataSourceTransactionManagerAutoConfiguration.class,
                TransactionAutoConfiguration.class, MybatisPlusAutoConfiguration.class,
                MetadataChangePersistenceAutoConfiguration.class, MetadataChangeRuntimeAutoConfiguration.class, MetadataPublicationPersistenceAutoConfiguration.class,
                CacheCoreAutoConfiguration.class, CachePersistenceAutoConfiguration.class, CacheRuntimeAutoConfiguration.class,
                AiCacheAutoConfiguration.class, NotificationCacheAutoConfiguration.class))
                .withPropertyValues("spring.datasource.url=" + DATABASE.getJdbcUrl(), "spring.datasource.username=" + DATABASE.getUsername(),
                        "spring.datasource.password=" + DATABASE.getPassword())
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AuthorizationPort.class, () -> (c, r) -> c.hasPermission(r.permissionCode()) ? PermissionDecision.allowed() : PermissionDecision.denied("DENIED", "Denied"));
        return runner;
    }

    @Test void committedPolicyChangesKeepNativeRevisionsWithoutCentralAudit() throws Exception {
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(jdbc.getDataSource(), 2L, 9L);
        var failures = new CopyOnWriteArrayList<Exception>();
        runner().withConfiguration(AutoConfigurations.of(
                io.saasforge.audit.autoconfigure.AuditPersistenceAutoConfiguration.class,
                io.saasforge.audit.autoconfigure.AuditRuntimeAutoConfiguration.class,
                io.saasforge.event.autoconfigure.EventRuntimeAutoConfiguration.class))
                .withBean(tools.jackson.databind.ObjectMapper.class, tools.jackson.databind.ObjectMapper::new)
                .withBean(io.saasforge.event.port.EventDispatchFailureHandler.class,
                        () -> (listener, mode, envelope, failure) -> failures.add(failure))
                .run(c -> {
                    assertThat(c).hasNotFailed();
                    var service = c.getBean(CachePolicyManagementService.class);
                    var initial = service.save(context(), new CachePolicyMutation(MetadataScope.APP, "ai-prompt-content", CachePolicy.off(), 0));
                    var active = publish(service, initial);
                    var draft = service.save(context(), new CachePolicyMutation(MetadataScope.APP, "ai-prompt-content", CachePolicy.off(), active.policyVersion()));
                    var restored = service.restore(context(), MetadataScope.APP, "ai-prompt-content", initial.metadataRevisionId(), draft.policyVersion());
                    publish(service, service.removeOverride(context(), "ai-prompt-content", restored.policyVersion()));
                    assertThat(failures).isEmpty();
                    assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
                    assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision where resource_type='CACHE_POLICY'", Integer.class)).isEqualTo(4);
                });

    }

    @Test void twoIndependentContextsConvergeAndRestoreFromNativeRevisions() {
        runner().run(a -> {
            assertThat(a).hasNotFailed();
            runner().run(b -> {
                assertThat(b).hasNotFailed();
                assertThat(a.getBean(CacheSceneRegistry.class).scenes()).extracting(io.saasforge.cache.core.CacheSceneDefinition::code)
                        .containsExactlyInAnyOrder("metadata-version-content", "ai-prompt-content", "message-template-content", "metadata-message-event-rule-content");
                assertThat(a).hasSingleBean(NativeMetadataContentCache.class);
                assertThat(AopUtils.isAopProxy(a.getBean(CachePolicyManagementService.class))).isTrue();
                assertThat(AopUtils.isAopProxy(a.getBean(CachePolicySnapshotLoader.class))).isTrue();
                var service = a.getBean(CachePolicyManagementService.class);
                var refreshB = b.getBean(CachePolicyRefreshService.class);
                var policy = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO, 100, 1048576, 1048576, true);
                var initial = service.save(globalContext(), new CachePolicyMutation(MetadataScope.GLOBAL, "ai-prompt-content", policy, 0));
                assertThat(refreshB.refresh().successful()).isTrue();
                assertThat(b.getBean(CachePolicyResolver.class).resolve("ai-prompt-content", CacheDataScope.app(3L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
                var activeGlobal = publish(service, initial);
                refreshB.refresh();
                assertThat(b.getBean(CachePolicyResolver.class).resolve("ai-prompt-content", CacheDataScope.app(3L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
                var activeOverride = publish(service, service.save(context(), new CachePolicyMutation(MetadataScope.APP, "ai-prompt-content", CachePolicy.off(), 0)));
                refreshB.refresh();
                assertThat(b.getBean(CachePolicyResolver.class).resolve("ai-prompt-content", CacheDataScope.app(2L)).policy().mode()).isEqualTo(CacheMode.OFF);
                assertThat(b.getBean(CachePolicyResolver.class).resolve("ai-prompt-content", CacheDataScope.app(3L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
                publish(service, service.removeOverride(context(), "ai-prompt-content", activeOverride.policyVersion()));
                refreshB.refresh();
                assertThat(b.getBean(CachePolicyResolver.class).resolve("ai-prompt-content", CacheDataScope.app(2L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
                assertThat(jdbc.queryForObject("select count(*) from audit_log", Integer.class)).isZero();
                var next = service.save(globalContext(), new CachePolicyMutation(MetadataScope.GLOBAL, "ai-prompt-content", CachePolicy.off(), activeGlobal.policyVersion()));
                var restored = service.restore(globalContext(), MetadataScope.GLOBAL, "ai-prompt-content", initial.metadataRevisionId(), next.policyVersion());
                publish(service, restored);
                assertThat(restored.metadataRevisionId()).isNotEqualTo(initial.metadataRevisionId());
                assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Integer.class)).isEqualTo(5);
                var before = b.getBean(AtomicCachePolicySnapshotStore.class).snapshot();
                jdbc.execute("ALTER TABLE cache_policy RENAME TO cache_policy_unavailable");
                try {
                    // Revision moved, so this refresh must actually attempt a content reload.
                    assertThat(refreshB.refresh().successful()).isFalse();
                    assertThat(b.getBean(AtomicCachePolicySnapshotStore.class).snapshot()).isSameAs(before);
                } finally { jdbc.execute("ALTER TABLE cache_policy_unavailable RENAME TO cache_policy"); }
                assertThat(refreshB.refresh().successful()).isTrue();
            });
        });
    }

    @Test void revisionAndContentScanStayInOneDatabaseSnapshotDuringConcurrentCommit() {
        runner().run(c -> {
            var service = c.getBean(CachePolicyManagementService.class);
            var policy = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO, 100, 1048576, 1048576, true);
            var first = publish(service, service.save(globalContext(), new CachePolicyMutation(MetadataScope.GLOBAL, "ai-prompt-content", policy, 0)));
            var repository = c.getBean(io.saasforge.cache.port.CachePolicyRepository.class);
            var observed = org.mockito.Mockito.mock(io.saasforge.cache.port.CachePolicyRepository.class, org.mockito.AdditionalAnswers.delegatesTo(repository));
            org.mockito.Mockito.doAnswer(call -> {
                var versions = repository.scanPlatformRevisions(call.getArgument(0));
                try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
                    executor.submit(() -> publish(service, service.save(globalContext(), new CachePolicyMutation(MetadataScope.GLOBAL, "ai-prompt-content", CachePolicy.off(), first.policyVersion()))))
                            .get(5, java.util.concurrent.TimeUnit.SECONDS);
                }
                return versions;
            }).when(observed).scanPlatformRevisions(org.mockito.ArgumentMatchers.anyInt());
            var loader = new CachePolicySnapshotLoader(observed, c.getBean(CacheSceneRegistry.class), Clock.systemUTC(), false, 100, 100);
            var transaction = new org.springframework.transaction.support.TransactionTemplate(c.getBean(org.springframework.transaction.PlatformTransactionManager.class));
            transaction.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
            transaction.setReadOnly(true);
            var snapshot = transaction.execute(status -> loader.load(io.saasforge.cache.core.CachePolicySnapshot.empty()));
            assertThat(snapshot.policies().values()).hasSize(1).allSatisfy(row -> assertThat(row.policy().mode()).isEqualTo(CacheMode.LOCAL));
            assertThat(repository.findGlobal("ai-prompt-content").orElseThrow().policy().mode()).isEqualTo(CacheMode.OFF);
        });
    }

    @Test void committedPolicyHintRefreshesTwoInstancesSharingPostgresAndRedis() {
        runner().withUserConfiguration(RedisFixture.class).run(a -> {
            runner().withUserConfiguration(RedisFixture.class).run(b -> {
                assertThat(a).hasNotFailed(); assertThat(b).hasNotFailed();
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).until(() ->
                        a.getBean(io.saasforge.cache.adapter.redis.CacheRedisCoordinator.class).observations().size() == 2);
                var policy = new CachePolicy(CacheMode.TIERED, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO, 100, 1048576, 1048576, true);
                var service = a.getBean(CachePolicyManagementService.class);
                var saved = publish(service, service.save(globalContext(), new CachePolicyMutation(MetadataScope.GLOBAL, "ai-prompt-content", policy, 0)));
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                        assertThat(b.getBean(CachePolicyResolver.class).resolve("ai-prompt-content", CacheDataScope.app(2L)).policy().mode()).isEqualTo(CacheMode.TIERED));
                assertThat(b.getBean(AtomicCachePolicySnapshotStore.class).snapshot().revisions().get(io.saasforge.cache.core.CachePolicyScope.global())).isEqualTo(saved.savedRevision());
            });
        });
    }

    @Test void blockedPolicyQueryTimesOutAndPollingRecovers() {
        runner().withPropertyValues("saasforge.cache.policy-load-timeout-seconds=1",
                "saasforge.cache.check-interval=100ms").run(c -> {
            assertThat(c).hasNotFailed();
            var store = c.getBean(AtomicCachePolicySnapshotStore.class);
            org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(3)).until(() -> store.snapshot().initialized());
            try (var connection = java.sql.DriverManager.getConnection(DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword())) {
                connection.setAutoCommit(false);
                try (var statement = connection.createStatement()) { statement.execute("LOCK TABLE cache_policy_scope_revision IN ACCESS EXCLUSIVE MODE"); }
                var before = store.snapshot();
                try {
                    org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(3)).until(() -> "REFRESH_FAILED".equals(store.state().failureCode()));
                    assertThat(store.snapshot().revisions()).isEqualTo(before.revisions());
                } finally { connection.rollback(); }
                org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(3)).until(() ->
                        store.state().failureCode() == null && store.snapshot().verifiedAt().isAfter(before.verifiedAt()));
            }
        });
    }

    @Test void everyNativeSceneUsesPublishedPolicyThroughTheOneRealGateway() {
        runner()
                .withConfiguration(AutoConfigurations.of(
                        io.saasforge.workflow.autoconfigure.WorkflowContentCacheAutoConfiguration.class,
                        io.saasforge.fileparsing.autoconfigure.FileParsingContentCacheAutoConfiguration.class,
                        io.saasforge.document.autoconfigure.DocumentContentCacheAutoConfiguration.class,
                        io.saasforge.contract.autoconfigure.ContractContentCacheAutoConfiguration.class,
                        io.saasforge.iam.autoconfigure.IamContentCacheAutoConfiguration.class,
                        io.saasforge.reporting.autoconfigure.ReportingMetadataCacheAutoConfiguration.class,
                        io.saasforge.bi.autoconfigure.BiMetadataCacheAutoConfiguration.class,
                        io.saasforge.dataexchange.autoconfigure.DataExchangeMetadataCacheAutoConfiguration.class,
                        io.saasforge.agent.autoconfigure.AgentMetadataCacheAutoConfiguration.class,
                        io.saasforge.sandbox.autoconfigure.SandboxMetadataCacheAutoConfiguration.class))
                .run(c -> {
                    assertThat(c).hasNotFailed();
                    var definitions = c.getBeansOfType(io.saasforge.cache.adapter.metadata.NativeMetadataContentDefinition.class).values();
                    assertThat(definitions).hasSize(24);
                    assertThat(c).hasSingleBean(io.saasforge.cache.core.CacheGateway.class)
                            .hasSingleBean(io.saasforge.cache.adapter.metadata.NativeMetadataContentCache.class);
                    var gateway = c.getBean(io.saasforge.cache.core.CacheGateway.class);
                    var service = c.getBean(CachePolicyManagementService.class);
                    var refresh = c.getBean(CachePolicyRefreshService.class);
                    assertThat(refresh.refresh().successful()).isTrue();
                    long id = 700L;
                    for (var definition : definitions) {
                        var scene = definition.scene();
                        var calls = new java.util.concurrent.atomic.AtomicInteger();
                        var reference = new io.saasforge.metadatachange.core.MetadataContentReference(
                                new io.saasforge.metadatachange.core.MetadataIdentity(MetadataScope.APP, 2L, definition.resourceType(), "native-proof"),
                                id++, "1", 1, null, null);
                        var bodyFields = new java.util.LinkedHashMap<String, String>();
                        for (Object value : definition.fields()) {
                            var field = (io.saasforge.cache.adapter.metadata.MetadataBodyField<?>) value;
                            bodyFields.put(field.column(), "{}");
                        }
                        var body = io.saasforge.cache.adapter.metadata.NativeMetadataBody.fromSource(reference.cacheKey(), bodyFields);
                        java.util.function.Supplier<io.saasforge.cache.core.CacheLoadResult<io.saasforge.cache.adapter.metadata.NativeMetadataBody>> loader = () -> {
                            calls.incrementAndGet(); return io.saasforge.cache.core.CacheLoadResult.found(body);
                        };
                        java.util.function.Supplier<io.saasforge.cache.core.CacheRead<io.saasforge.cache.adapter.metadata.NativeMetadataBody>> read =
                                () -> gateway.getOrLoad(scene, CacheDataScope.app(2L), reference, loader);
                        assertThat(read.get().value()).isEqualTo(body); assertThat(read.get().value()).isEqualTo(body);
                        assertThat(calls).as("default body reuse %s", definition.resourceType()).hasValue(1);
                        var draft = service.save(context(), new CachePolicyMutation(MetadataScope.APP, scene.code(), CachePolicy.off(), 0));
                        assertThat(read.get().value()).isEqualTo(body);
                        assertThat(calls).as("draft has no runtime effect %s", definition.resourceType()).hasValue(1);
                        var published = publish(service, draft);
                        assertThat(refresh.refresh().successful()).isTrue();
                        assertThat(read.get().value()).isEqualTo(body); assertThat(read.get().value()).isEqualTo(body);
                        assertThat(calls).as("published OFF is direct %s", definition.resourceType()).hasValue(3);
                        assertThat(c.getBean(CachePolicyResolver.class).resolve(scene.code(), CacheDataScope.app(3L)).policy().mode()).isEqualTo(CacheMode.LOCAL);
                        publish(service, service.removeOverride(context(), scene.code(), published.policyVersion()));
                        assertThat(refresh.refresh().successful()).isTrue();
                        assertThat(read.get().value()).isEqualTo(body); assertThat(read.get().value()).isEqualTo(body);
                        assertThat(calls).as("published removal resumes default %s", definition.resourceType()).hasValue(4);
                    }
                });
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = org.springframework.transaction.annotation.Isolation.class,
            names = {"READ_COMMITTED", "REPEATABLE_READ"})
    void offPolicyKeepsActualPersistenceBeanAndFreshSessionParentReads(org.springframework.transaction.annotation.Isolation isolation) {
        runner()
                .withConfiguration(AutoConfigurations.of(
                        io.saasforge.fileparsing.autoconfigure.FileParsingFoundationAutoConfiguration.class,
                        io.saasforge.fileparsing.autoconfigure.FileParsingContentCacheAutoConfiguration.class,
                        io.saasforge.fileparsing.autoconfigure.FileParsingPersistenceAutoConfiguration.class))
                .run(c -> {
                    assertThat(c).hasNotFailed().hasSingleBean(NativeMetadataContentCache.class);
                    String sceneCode = "metadata-file-parse-profile-content";
                    var scenes = c.getBean(CacheSceneRegistry.class).scenes();
                    var scene = scenes.stream().filter(value -> value.code().equals(sceneCode)).findFirst().orElseThrow();
                    var off = new CachePolicy(CacheMode.OFF, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO,
                            Math.min(100, scene.maximumEntries()), Math.min(1048576L, scene.maximumWeightBytes()),
                            Math.min(1048576, scene.maximumEntryBytes()), true);
                    var policies = c.getBean(CachePolicyManagementService.class);
                    publish(policies, policies.save(context(), new CachePolicyMutation(MetadataScope.APP, sceneCode, off, 0)));
                    c.getBean(CachePolicyRefreshService.class).refresh();
                    assertThat(c.getBean(CachePolicyResolver.class).resolve(sceneCode, CacheDataScope.app(2L)).policy().mode())
                            .isEqualTo(CacheMode.OFF);
                    assertThat(c).hasSingleBean(io.saasforge.fileparsing.port.FileParseProfileRepository.class);
                    assertThat(c.getBean(org.apache.ibatis.session.SqlSessionFactory.class).getConfiguration().getLocalCacheScope())
                            .isEqualTo(org.apache.ibatis.session.LocalCacheScope.SESSION);
                    var repository = c.getBean(io.saasforge.fileparsing.port.FileParseProfileRepository.class);
                    var transaction = new org.springframework.transaction.support.TransactionTemplate(c.getBean(org.springframework.transaction.PlatformTransactionManager.class));
                    transaction.setReadOnly(true); transaction.setIsolationLevel(isolation.value());
                    transaction.executeWithoutResult(status -> {
                        assertThat(repository.findProfile(2L, "fresh")).isEmpty();
                        assertThat(repository.findProfile(2L, "fresh")).isEmpty();
                        // Setup uses a distinct DataSource, so this is an externally committed transaction.
                        jdbc.update("""
                                insert into file_parse_profile(id,app_id,profile_code,display_name,business_handler_code,status,created_at,updated_at,
                                created_by_type,created_by_id,updated_by_type,updated_by_id,row_version_no)
                                values (2001,2,'fresh','Fresh','generic','ACTIVE',now(),now(),'SYS_USER',1001,'SYS_USER',1001,0)
                                """);
                        assertThat(repository.findProfile(2L, "fresh").isPresent())
                                .isEqualTo(isolation == org.springframework.transaction.annotation.Isolation.READ_COMMITTED);
                    });
                });
    }

    private static io.saasforge.cache.core.CachePolicySaveResult publish(CachePolicyManagementService service,
            io.saasforge.cache.core.CachePolicySaveResult draft) {
        return service.publish(draft.scope().scope() == MetadataScope.GLOBAL ? globalContext() : context(), draft.scope().scope(), draft.sceneCode(), draft.metadataRevisionId(), draft.metadataRevisionId().toString());
    }
    static SecurityContext globalContext() {
        var editor = context();
        return new SecurityContext(editor.tenantContext(), editor.appContext(), editor.actor(),
                Set.of("SUPER_ADMIN"), editor.permissionCodes(), editor.dataScopes(), "global-policy-test");
    }
    static SecurityContext context() {
        return new SecurityContext(new TenantContext(9L, "platform", "PLATFORM", "Platform", 1),
                new AppContext(2L, "demo", "Demo", 1), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"),
                Set.of(), Set.of("cache:policy:read", "cache:policy:write", "cache:policy:restore"), List.of(), "test");
    }
}
