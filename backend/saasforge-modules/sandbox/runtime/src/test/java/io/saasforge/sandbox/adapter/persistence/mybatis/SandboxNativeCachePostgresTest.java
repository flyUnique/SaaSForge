package io.saasforge.sandbox.adapter.persistence.mybatis;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.MybatisSqlSessionFactoryBuilder;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxTemplateRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxProfileRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.MybatisSandboxProviderRouteRepository;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxTemplateEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteEntityConverter;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxTemplateMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProfileMapper;
import io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxProviderRouteMapper;
import io.saasforge.sandbox.core.metadata.SandboxTemplate;
import io.saasforge.sandbox.core.metadata.SandboxProfile;
import io.saasforge.sandbox.core.metadata.SandboxProviderRoute;
import io.saasforge.sandbox.core.scope.SandboxMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxAppMetadataScope;
import io.saasforge.sandbox.core.scope.SandboxGlobalMetadataScope;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.time.Instant;
import java.time.Duration;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.session.LocalCacheScope;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class SandboxNativeCachePostgresTest {
    enum Type { TEMPLATE, PROFILE, PROVIDER_ROUTE }
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static UnpooledDataSource source;
    static SqlSessionTemplate sql;
    static org.apache.ibatis.session.SqlSessionFactory externalFactory;
    static final SqlCounter counter = new SqlCounter();
    private final NativeCacheFixture cacheFixture = new NativeCacheFixture();
    private MybatisSandboxTemplateRepository templates;
    private MybatisSandboxProfileRepository profiles;
    private MybatisSandboxProviderRouteRepository routes;
    private JdbcTemplate jdbc;
    private static final String DIGEST = "sha256:" + "a".repeat(64);
    @BeforeAll static void schema() throws Exception {
        source = new UnpooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        PlatformSchemaFixture.initialize(source);
        PlatformSchemaFixture.seedScope(source, 90001L, 90101L);
        PlatformSchemaFixture.seedScope(source, 90002L, 90102L);
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), source));
        config.addInterceptor(counter);
        config.addMapper(SandboxTemplateMapper.class); config.addMapper(SandboxProfileMapper.class); config.addMapper(SandboxProviderRouteMapper.class);
        assertThat(config.getLocalCacheScope()).isEqualTo(LocalCacheScope.SESSION);
        sql = new SqlSessionTemplate(new MybatisSqlSessionFactoryBuilder().build(config));
        var external = new MybatisConfiguration(); external.setMapUnderscoreToCamelCase(true);
        external.setEnvironment(new Environment("external", new org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory(), source));
        external.addMapper(SandboxTemplateMapper.class); external.addMapper(SandboxProfileMapper.class); external.addMapper(SandboxProviderRouteMapper.class);
        externalFactory = new MybatisSqlSessionFactoryBuilder().build(external);
    }
    @BeforeEach void reset() {
        jdbc = new JdbcTemplate(source);
        jdbc.execute("truncate sandbox_provider_route, sandbox_profile, sandbox_template cascade");
        templates = new MybatisSandboxTemplateRepository(sql.getMapper(SandboxTemplateMapper.class), new SandboxTemplateEntityConverter(), cacheFixture.cache);
        profiles = new MybatisSandboxProfileRepository(sql.getMapper(SandboxProfileMapper.class), new SandboxProfileEntityConverter(), cacheFixture.cache);
        routes = new MybatisSandboxProviderRouteRepository(sql.getMapper(SandboxProviderRouteMapper.class), new SandboxProviderRouteEntityConverter(), cacheFixture.cache);
        counter.reset();
    }
    @AfterEach void closeCache() { cacheFixture.close(); }
    @ParameterizedTest @EnumSource(Type.class)
    void exactBodyReusedWithActualGlobalAppAndRetainedVersionOwners(Type type) {
        seed(type, 1, new SandboxGlobalMetadataScope(), 1, true);
        seed(type, 2, new SandboxAppMetadataScope(90001L), 1, true);
        seed(type, 3, new SandboxAppMetadataScope(90002L), 1, true);
        seed(type, 4, new SandboxAppMetadataScope(90001L), 2, true);
        for (int repeat = 0; repeat < 2; repeat++) {
            assertThat(id(read(type, null, 1))).isEqualTo(1);
            assertThat(id(read(type, 90001L, 1))).isEqualTo(2);
            assertThat(id(read(type, 90002L, 1))).isEqualTo(3);
            assertThat(id(read(type, 90001L, 2))).isEqualTo(4);
            assertThat(read(type, 90002L, 2)).isNull();
        }
        assertThat(counter.exact(type)).isEqualTo(4);
        assertThat(counter.descriptor(type)).isEqualTo(10);
    }
    @org.junit.jupiter.api.Test void explicitGlobalPolicyScopeAndAppDisableNeverFallbackToWarmGlobal() {
        var global = new SandboxGlobalMetadataScope(); var app = new SandboxAppMetadataScope(90001L);
        for (Type type : Type.values()) { seed(type, 1L, global, 1, true); seed(type, 2L, app, 1, true); }
        // Route's binding must reference the chosen template code; content is immutable, so fixture uses matching code from creation.
        var resolver = new io.saasforge.sandbox.application.SandboxRouteResolver(templates, profiles, routes);
        var runtime = new io.saasforge.sandbox.core.scope.SandboxRuntimeScope(90101L, 90001L);
        var selections = new io.saasforge.sandbox.core.scope.SandboxResourceScopes(
                io.saasforge.metadata.MetadataScope.GLOBAL, io.saasforge.metadata.MetadataScope.GLOBAL,
                io.saasforge.metadata.MetadataScope.GLOBAL);
        assertThat(resolver.resolveScoped(runtime, "standard", 1, "standard", 1, "standard", 1, selections).templateId()).isEqualTo(1);
        assertThat(resolver.resolveScoped(runtime, "standard", 1, "standard", 1, "standard", 1, selections).templateId()).isEqualTo(1);
        assertThat(cacheFixture.observedScopes).allMatch(scope -> scope.kind()==io.saasforge.cache.core.CacheDataScope.Kind.GLOBAL && scope.appId()==null);
        assertThat(resolver.resolve(runtime, "standard", 1, "standard", 1, "standard", 1).templateId()).isEqualTo(2);
        jdbc.update("update sandbox_template set enabled=false, version_no=version_no+1 where id=2");
        assertThatThrownBy(() -> resolver.resolve(runtime, "standard", 1, "standard", 1, "standard", 1)).hasMessageContaining("template is disabled");
    }
    @ParameterizedTest @EnumSource(Type.class)
    void currentEnabledAndRealRowRevisionStayLiveAfterWarmHit(Type type) {
        seed(type, 1, new SandboxAppMetadataScope(90001L), 1, true);
        assertThat(enabled(read(type, 90001L, 1))).isTrue();
        assertThat(enabled(read(type, 90001L, 1))).isTrue();
        assertThat(counter.exact(type)).isEqualTo(1);
        setEnabled(type, false);
        assertThat(enabled(read(type, 90001L, 1))).isFalse();
        assertThat(counter.exact(type)).isEqualTo(2);
    }
    @ParameterizedTest @EnumSource(Type.class)
    void offAndWritableTransactionAlwaysReadAuthoritativeFullSource(Type type) {
        seed(type, 1, new SandboxAppMetadataScope(90001L), 1, true);
        read(type, 90001L, 1); cacheFixture.off.set(true); counter.reset();
        read(type, 90001L, 1); read(type, 90001L, 1);
        assertThat(counter.full(type)).isEqualTo(2); assertThat(counter.exact(type)).isZero();
        cacheFixture.off.set(false); counter.reset();
        tx(false, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(status -> {
            assertThat(enabled(read(type, 90001L, 1))).isTrue();
            assertThat(enabled(read(type, 90001L, 1))).isTrue();
            setEnabled(type, false);
            assertThat(enabled(read(type, 90001L, 1))).isFalse();
        });
        assertThat(counter.full(type)).isEqualTo(3); assertThat(counter.exact(type)).isZero();
    }
    @ParameterizedTest @EnumSource(Type.class)
    void readonlyReadCommittedWarmHitHonorsExternalCommitWithoutChangingThread(Type type) {
        seed(type, 1, new SandboxAppMetadataScope(90001L), 1, true);
        tx(true, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(status -> {
            long thread = Thread.currentThread().threadId();
            assertThat(enabled(read(type, 90001L, 1))).isTrue(); read(type, 90001L, 1);
            externalEnabled(type, false);
            assertThat(enabled(read(type, 90001L, 1))).isFalse();
            assertThat(counter.lastThread).isEqualTo(thread);
        });
        assertThat(counter.descriptor(type)).isEqualTo(3); assertThat(counter.exact(type)).isEqualTo(2);
    }
    @ParameterizedTest @EnumSource(Type.class)
    void readonlyRepeatableReadPreservesOriginalSnapshotOnWarmHit(Type type) {
        seed(type, 1, new SandboxAppMetadataScope(90001L), 1, true);
        tx(true, TransactionDefinition.ISOLATION_REPEATABLE_READ).executeWithoutResult(status -> {
            assertThat(enabled(read(type, 90001L, 1))).isTrue(); read(type, 90001L, 1);
            externalEnabled(type, false);
            assertThat(enabled(read(type, 90001L, 1))).isTrue();
        });
        assertThat(counter.descriptor(type)).isEqualTo(3); assertThat(counter.exact(type)).isEqualTo(1);
        assertThat(enabled(read(type, 90001L, 1))).isFalse();
    }
    @ParameterizedTest @EnumSource(Type.class)
    void emptyNativeSelectionBecomesVisibleInReadCommitted(Type type) {
        tx(true, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(status -> {
            assertThat(read(type, 90001L, 1)).isNull();
            // Separate connection and mapper; no operation participates in the caller read-only snapshot.
            externalSeed(type);
            assertThat(id(read(type, 90001L, 1))).isEqualTo(1);
        });
        assertThat(counter.descriptor(type)).isEqualTo(2);
    }
    @ParameterizedTest @EnumSource(Type.class)
    void bulkColdReadLoadsOneExactBodyBatchWithoutPerVersionQueries(Type type) {
        seed(type, 1, new SandboxAppMetadataScope(90001L), 1, true);
        seed(type, 2, new SandboxAppMetadataScope(90001L), 2, true);
        assertThat(list(type)).hasSize(2); assertThat(list(type)).hasSize(2);
        assertThat(counter.exact(type)).isEqualTo(1); assertThat(counter.descriptor(type)).isEqualTo(2);
    }
    @ParameterizedTest @EnumSource(Type.class)
    void sourceFailurePropagatesAndNeverBecomesCachedBody(Type type) {
        seed(type, 1L, new SandboxAppMetadataScope(90001L), 1, true); counter.reset(); counter.failExact = true;
        assertThatThrownBy(() -> read(type, 90001L, 1)).hasStackTraceContaining("fixture source failure");
        counter.failExact = false;
        assertThat(read(type, 90001L, 1)).isNotNull(); assertThat(read(type, 90001L, 1)).isNotNull();
        assertThat(counter.exact(type)).isEqualTo(2);
    }
    @ParameterizedTest @EnumSource(Type.class)
    void autoConfigurationUsesGlobalPolicyAndAppOverrideByDefault(Type type) {
        seed(type, 1L, new SandboxGlobalMetadataScope(), 1, true);
        seed(type, 2L, new SandboxAppMetadataScope(90001L), 1, true);
        {
            new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                    .withConfiguration(org.springframework.boot.autoconfigure.AutoConfigurations.of(
                            io.saasforge.cache.autoconfigure.CacheCoreAutoConfiguration.class,
                            io.saasforge.sandbox.autoconfigure.SandboxMetadataCacheAutoConfiguration.class,
                            io.saasforge.sandbox.autoconfigure.SandboxPersistenceAutoConfiguration.class,
                            io.saasforge.usage.autoconfigure.UsageAutoConfiguration.class))
                    .withPropertyValues("saasforge.sandbox.enabled=false")
                    .withBean(tools.jackson.databind.ObjectMapper.class, tools.jackson.databind.ObjectMapper::new)
                    .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                    .withBean(javax.sql.DataSource.class, () -> source)
                    .withBean(JdbcTemplate.class, () -> new JdbcTemplate(source))
                    .withBean(org.apache.ibatis.session.SqlSessionFactory.class, sql::getSqlSessionFactory)
                    .withBean(org.springframework.transaction.PlatformTransactionManager.class,
                            () -> new DataSourceTransactionManager(source))
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        {
                            var store = context.getBean(io.saasforge.cache.core.AtomicCachePolicySnapshotStore.class);
                            var app = io.saasforge.cache.core.CachePolicyScope.app(90001L);
                            var scene = switch (type) {
                                case TEMPLATE -> io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxNativeMetadataDefinitions.TEMPLATE.scene();
                                case PROFILE -> io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxNativeMetadataDefinitions.PROFILE.scene();
                                case PROVIDER_ROUTE -> io.saasforge.sandbox.adapter.persistence.mybatis.metadata.SandboxNativeMetadataDefinitions.PROVIDER_ROUTE.scene();
                            };
                            var clock = context.getBean(java.time.Clock.class);
                            var off = new io.saasforge.cache.core.CachePolicyRecord(99L, app, scene.code(),
                                    io.saasforge.cache.core.CachePolicy.off(), 1, 9001L, clock.instant(), 9001L, clock.instant());
                            store.install(new io.saasforge.cache.core.CachePolicySnapshot(java.util.Map.of(app, 1L),
                                    java.util.Map.of(new io.saasforge.cache.core.CachePolicyKey(app, scene.code()), off), clock.instant(), true));
                        }
                        templates = (MybatisSandboxTemplateRepository) context.getBean(io.saasforge.sandbox.port.SandboxTemplateRepository.class);
                        profiles = (MybatisSandboxProfileRepository) context.getBean(io.saasforge.sandbox.port.SandboxProfileRepository.class);
                        routes = (MybatisSandboxProviderRouteRepository) context.getBean(io.saasforge.sandbox.port.SandboxProviderRouteRepository.class);
                        counter.reset();
                        assertThat(id(read(type, null, 1))).isEqualTo(1); assertThat(id(read(type, null, 1))).isEqualTo(1);
                        assertThat(counter.exact(type)).isEqualTo(1);
                        assertThat(counter.descriptor(type)).isEqualTo(2);
                        assertThat(counter.full(type)).isEqualTo(0);
                        counter.reset();
                        assertThat(id(read(type, 90001L, 1))).isEqualTo(2); assertThat(id(read(type, 90001L, 1))).isEqualTo(2);
                        assertThat(counter.exact(type)).isZero(); assertThat(counter.full(type)).isEqualTo(2);
                    });
        }
    }

    @ParameterizedTest @EnumSource(Type.class)
    void offReadonlyDefaultSessionUsesFreshFullSourceAfterExternalCommit(Type type) {
        seed(type, 1L, new SandboxAppMetadataScope(90001L), 1, true); read(type, 90001L, 1);
        cacheFixture.off.set(true); counter.reset();
        tx(true, TransactionDefinition.ISOLATION_READ_COMMITTED).executeWithoutResult(state -> {
            assertThat(enabled(read(type, 90001L, 1))).isTrue(); read(type, 90001L, 1);
            externalEnabled(type, false); assertThat(enabled(read(type, 90001L, 1))).isFalse();
        });
        assertThat(counter.full(type)).isEqualTo(3); assertThat(counter.exact(type)).isZero();
    }

    @ParameterizedTest @EnumSource(Type.class)
    void emptySelectionRepeatableReadPreservesSnapshotAfterExternalInsert(Type type) {
        tx(true, TransactionDefinition.ISOLATION_REPEATABLE_READ).executeWithoutResult(state -> {
            assertThat(read(type, 90001L, 1)).isNull(); externalSeed(type);
            assertThat(read(type, 90001L, 1)).isNull();
        });
        assertThat(read(type, 90001L, 1)).isNotNull();
    }

    private void externalSeed(Type type) {
        // Run the native inserts on an independently owned mapper/session connection.
        try (var session = externalFactory.openSession(true)) {
            var scope = new SandboxAppMetadataScope(90001L);
            switch (type) {
                case TEMPLATE -> session.getMapper(SandboxTemplateMapper.class).insert(new SandboxTemplateEntityConverter().toEntity(template(1, scope, 1, true)));
                case PROFILE -> session.getMapper(SandboxProfileMapper.class).insert(new SandboxProfileEntityConverter().toEntity(profile(1, scope, 1, true)));
                case PROVIDER_ROUTE -> session.getMapper(SandboxProviderRouteMapper.class).insert(new SandboxProviderRouteEntityConverter().toEntity(route(1, scope, 1, true)));
            }
        }
    }
    private void seed(Type type, long id, SandboxMetadataScope scope, int version, boolean enabled) {
        switch (type) {
            case TEMPLATE -> templates.insert(template(id, scope, version, enabled));
            case PROFILE -> profiles.insert(profile(id, scope, version, enabled));
            case PROVIDER_ROUTE -> routes.insert(route(id, scope, version, enabled));
        }
    }
    private static SandboxTemplate template(long id, SandboxMetadataScope scope, int version, boolean enabled) {
        return new SandboxTemplate(id, scope, "standard", version, DIGEST, "{\"runtimeContract\":\"saasforge-sandbox-runtime-v1\",\"runtimeFamily\":\"GENERIC\"}", enabled, Instant.EPOCH);
    }
    private static SandboxProfile profile(long id, SandboxMetadataScope scope, int version, boolean enabled) {
        return new SandboxProfile(id, scope, "standard", version, DIGEST, Duration.ofSeconds(60L * version), true, false, enabled, Instant.EPOCH);
    }
    private static SandboxProviderRoute route(long id, SandboxMetadataScope scope, int version, boolean enabled) {
        return new SandboxProviderRoute(id, scope, "standard", version, scope, "standard", 1, DIGEST, "fake", "v1", DIGEST,
                "{\"apiKeyReference\":\"vault-fixture-reference\",\"version\":" + version + "}", enabled, Instant.EPOCH);
    }
    private Object read(Type type, Long app, int version) {
        if (app == null) return switch (type) {
            case TEMPLATE -> templates.findGlobalTemplateByCodeVersion("standard", version).orElse(null);
            case PROFILE -> profiles.findGlobalProfileByCodeVersion("standard", version).orElse(null);
            case PROVIDER_ROUTE -> routes.findGlobalRouteByCodeVersion("standard", version).orElse(null);
        };
        var scope = new SandboxAppMetadataScope(app);
        return switch (type) {
            case TEMPLATE -> templates.findAppTemplateByCodeVersion(scope, "standard", version).orElse(null);
            case PROFILE -> profiles.findAppProfileByCodeVersion(scope, "standard", version).orElse(null);
            case PROVIDER_ROUTE -> routes.findAppRouteByCodeVersion(scope, "standard", version).orElse(null);
        };
    }
    private List<?> list(Type type) {
        var scope = new SandboxAppMetadataScope(90001L);
        return switch (type) {
            case TEMPLATE -> templates.listEnabledAppTemplates(scope);
            case PROFILE -> profiles.listAppProfiles(scope);
            case PROVIDER_ROUTE -> routes.listEnabledAppRoutes(scope);
        };
    }
    private static long id(Object row) { return switch (row) { case SandboxTemplate r -> r.id(); case SandboxProfile r -> r.id(); case SandboxProviderRoute r -> r.id(); default -> throw new IllegalArgumentException(); }; }
    private static boolean enabled(Object row) { return switch (row) { case SandboxTemplate r -> r.enabled(); case SandboxProfile r -> r.enabled(); case SandboxProviderRoute r -> r.enabled(); default -> throw new IllegalArgumentException(); }; }
    private static String table(Type type) { return "sandbox_" + type.name().toLowerCase(java.util.Locale.ROOT); }
    private void setEnabled(Type type, boolean value) { jdbc.update("update " + table(type) + " set enabled=?, version_no=version_no+1 where id=1", value); }
    private static void externalEnabled(Type type, boolean value) {
        try (var connection = source.getConnection(); var statement = connection.prepareStatement("update " + table(type) + " set enabled=?, version_no=version_no+1 where id=1")) {
            statement.setBoolean(1, value); statement.executeUpdate();
        } catch (java.sql.SQLException exception) { throw new IllegalStateException(exception); }
    }
    private static TransactionTemplate tx(boolean readOnly, int isolation) {
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source)); tx.setReadOnly(readOnly); tx.setIsolationLevel(isolation); return tx;
    }
    @Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
    static class SqlCounter implements Interceptor {
        final ConcurrentHashMap<String, Integer> statements = new ConcurrentHashMap<>();
        volatile long lastThread;
        volatile boolean failExact;
        @Override public Object intercept(Invocation invocation) throws Throwable {
            var handler = (StatementHandler) invocation.getTarget(); var query = handler.getBoundSql().getSql().toLowerCase(java.util.Locale.ROOT);
            lastThread = Thread.currentThread().threadId();
            for (Type type : Type.values()) {
                if (!query.startsWith("select") || !query.contains(" from " + table(type))) continue;
                String kind = query.contains("version_no=") ? "exact" : query.contains(switch(type) { case TEMPLATE -> "template_snapshot"; case PROFILE -> "ttl_seconds"; case PROVIDER_ROUTE -> "route_snapshot"; }) ? "full" : "descriptor";
                statements.merge(type + ":" + kind, 1, Integer::sum);
                if (failExact && kind.equals("exact")) throw new IllegalStateException("fixture source failure");
            }
            return invocation.proceed();
        }
        int exact(Type type) { return statements.getOrDefault(type+":exact", 0); }
        int full(Type type) { return statements.getOrDefault(type+":full", 0); }
        int descriptor(Type type) { return statements.getOrDefault(type+":descriptor", 0); }
        void reset() { statements.clear(); failExact = false; }
    }
}
