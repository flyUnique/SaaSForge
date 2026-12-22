package io.saasforge.cache.adapter.persistence.mybatis;

import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.metadatarelease.adapter.publication.mybatis.MetadataPublicationHeadMapper;
import io.saasforge.metadatarelease.adapter.publication.mybatis.MybatisMetadataPublicationHeadRepository;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyMutation;
import io.saasforge.cache.core.CacheSceneDefinition;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.cache.core.ValueCodec;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAdapter;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataSchema;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAccessPolicy;
import io.saasforge.metadatachange.application.MetadataChangeService;
import io.saasforge.metadatachange.application.MetadataRevisionQueryService;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataResourceHeadMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataRevisionMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MybatisMetadataRevisionRepository;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.security.AppContext;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class CachePolicyTransactionPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static MybatisCachePolicyRepository repository;
    static CachePolicyManagementService service;
    static final Clock CLOCK = Clock.systemUTC();
    static final CachePolicy POLICY = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ZERO, 100, 1048576, 1024, true);
    static final CacheSceneDefinition<String, String> SCENE = new CacheSceneDefinition<>("test-content", Set.of(CacheMode.values()), 1, k -> k, new ValueCodec<>() {
        public byte[] encode(String v) { return v.getBytes(StandardCharsets.UTF_8); }
        public String decode(byte[] b) { return new String(b, StandardCharsets.UTF_8); }
    }, false, Duration.ofMinutes(5), 1000, 1048576, 1024, CachePolicy.off(), false);
    static io.saasforge.metadatachange.port.MetadataRevisionReader revisionReader;
    static io.saasforge.cache.port.CachePolicyVersionPort versions;
    static io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository heads;
    @BeforeAll static void setup() throws Exception {
        var ds = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(ds);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds,2L,1L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds,3L,1L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds,2L,9L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds,3L,9L);
        var config = new Configuration(); config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), ds));
        for (Class<?> type : List.of(MetadataResourceHeadMapper.class, MetadataRevisionMapper.class, CachePolicyMapper.class, CachePolicyScopeRevisionMapper.class, MetadataPublicationHeadMapper.class)) config.addMapper(type);
        var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config));
        heads = new MybatisMetadataPublicationHeadRepository(session.getMapper(MetadataPublicationHeadMapper.class));
        repository = new MybatisCachePolicyRepository(session.getMapper(CachePolicyMapper.class), session.getMapper(CachePolicyScopeRevisionMapper.class), heads);
        var metadata = new MybatisMetadataRevisionRepository(session.getMapper(MetadataResourceHeadMapper.class), session.getMapper(MetadataRevisionMapper.class), io.saasforge.metadatachange.port.MetadataSnapshotCache.direct());
        var schema = new CachePolicyMetadataSchema(new MetadataSnapshotCodec());
        var access = new CachePolicyMetadataAccessPolicy((context, request) -> context.hasPermission(request.permissionCode()) ? PermissionDecision.allowed() : PermissionDecision.denied("DENIED", "Denied"));
        var registry = new MetadataResourceRegistry(List.of(schema), List.of(access));
        revisionReader = new MetadataRevisionQueryService(metadata, registry, new MetadataSnapshotCodec(),
                List.of(new io.saasforge.cache.adapter.metadata.CachePolicyRevisionLifecycleProvider(repository, access)));
        versions = new CachePolicyMetadataAdapter(new MetadataChangeService(metadata, registry, CLOCK), revisionReader, metadata, schema);
        service = new CachePolicyManagementService(repository, versions, new CacheSceneRegistry(List.of(SCENE)), access, CLOCK, false, new io.saasforge.cache.application.CachePolicyChangeNotifier(() -> { }, () -> { }));
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    }
    @BeforeEach void reset() { jdbc.execute("truncate message_rule_installation_status, metadata_installation_selection_action, metadata_publication_action, metadata_publication_head, cache_policy, cache_policy_scope_revision, metadata_resource_revision, metadata_resource_head cascade"); }
    @Test void savingDraftDoesNotChangeRuntimePoliciesOrRefreshGeneration() {
        var staged = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, 0)));
        assertThat(staged.metadataRevisionId()).isPositive();
        assertThat(repository.findApp(2L, "test-content")).isEmpty();
        assertThat(repository.scanPlatformRevisions(10).values()).allMatch(value -> value == 0L);
        assertThat(service.list(context(2L, "PLATFORM"), MetadataScope.APP))
                .singleElement().satisfies(draft -> assertThat(draft.policy()).isEqualTo(POLICY));
    }
    @Test void publicationActivatesExactDraftAndRecordsRealActorWithoutDuplicatingContent() {
        var staged = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, 0)));
        var published = publish(2L, staged);
        assertThat(published.policyVersion()).isEqualTo(2);
        assertThat(published.savedRevision()).isEqualTo(1);
        assertThat(repository.findApp(2L, "test-content").orElseThrow().policy()).isEqualTo(POLICY);
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select published_by from metadata_publication_action", Long.class)).isEqualTo(42L);
        var next = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, published.policyVersion())));
        assertThat(repository.findPublication(io.saasforge.cache.core.CachePolicyScope.app(2L), "test-content").orElseThrow().publishedRevisionId()).isEqualTo(staged.metadataRevisionId());
        assertThat(next.savedRevision()).isEqualTo(1L);
        assertThatThrownBy(() -> publish(2L, staged)).isInstanceOf(io.saasforge.error.ApplicationException.class);
    }
    @Test void historyKeepsPublishedContentEffectiveWhileLatestDraftIsEdited() {
        var context = context(2L, "PLATFORM");
        var draft = tx.execute(s -> service.save(context, mutation(MetadataScope.APP, 0)));
        var active = publish(2L, draft);
        var next = tx.execute(s -> service.save(context, mutation(MetadataScope.APP, active.policyVersion())));
        var history = revisionReader.list(context, draft.scope().identity(draft.sceneCode()), 1, 20);
        assertThat(history.currentRevisionId()).isEqualTo(next.metadataRevisionId());
        assertThat(history.items()).hasSize(2);
        assertThat(history.items().getFirst().lifecycle()).isEqualTo("DRAFT");
        assertThat(history.items().getFirst().effective()).isFalse();
        assertThat(history.items().getLast().id()).isEqualTo(draft.metadataRevisionId());
        assertThat(history.items().getLast().lifecycle()).isEqualTo("PUBLISHED");
        assertThat(history.items().getLast().effective()).isTrue();
        assertThat(history.items().getLast().contentRevision()).isEqualTo(draft.metadataRevisionId().toString());
    }
    @Test void draftAndPublicationAreIsolatedAcrossAppsAndGlobalScope() {
        var a = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, 0)));
        var b = tx.execute(s -> service.save(context(3L, "PLATFORM"), mutation(MetadataScope.APP, 0)));
        var global = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.GLOBAL, 0)));
        assertThatThrownBy(() -> publish(3L, a)).isInstanceOf(io.saasforge.error.ApplicationException.class);
        publish(2L, a);
        assertThat(repository.findApp(3L, "test-content")).isEmpty();
        assertThat(repository.findGlobal("test-content")).isEmpty();
        publish(3L, b);
        publish(2L, global);
        assertThat(repository.findApp(2L, "test-content").orElseThrow().id()).isNotEqualTo(repository.findApp(3L, "test-content").orElseThrow().id());
    }
    @Test void metadataAppendFailureRollsBackDraftAndTechnicalRevision() {
        jdbc.execute("alter table metadata_resource_revision add constraint test_reject_revision check (resource_type <> 'CACHE_POLICY')");
        try {
            assertThatThrownBy(() -> tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, 0))))
                    .isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("select count(*) from metadata_publication_head", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from cache_policy_scope_revision", Long.class)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from metadata_resource_head", Long.class)).isZero();
        } finally { jdbc.execute("alter table metadata_resource_revision drop constraint test_reject_revision"); }
    }
    @Test void deletionIsStagedUntilPublishedAndHistoricalContentRestoresAsANewDraft() {
        var first = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, 0)));
        var active = publish(2L, first);
        var removal = tx.execute(s -> service.removeOverride(context(2L, "PLATFORM"), "test-content", active.policyVersion()));
        assertThat(repository.findApp(2L, "test-content")).isPresent();
        var removed = publish(2L, removal);
        assertThat(repository.findApp(2L, "test-content")).isEmpty();
        var restored = tx.execute(s -> service.restore(context(2L, "PLATFORM"), MetadataScope.APP,
                "test-content", first.metadataRevisionId(), removed.policyVersion()));
        assertThat(repository.findApp(2L, "test-content")).isEmpty();
        assertThat(jdbc.queryForObject("select restored_from_revision_id from metadata_resource_revision where version_no=3", Long.class)).isEqualTo(first.metadataRevisionId());
        publish(2L, restored);
        assertThat(repository.findApp(2L, "test-content").orElseThrow().policy()).isEqualTo(POLICY);
    }
    @Test void savingAfterStagedOrPublishedDeletionCreatesANewDraftInTheSameHistory() {
        var first = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, 0)));
        var active = publish(2L, first);
        var deletion = tx.execute(s -> service.removeOverride(context(2L, "PLATFORM"), "test-content", active.policyVersion()));
        var replacement = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, deletion.policyVersion())));
        assertThat(revisionReader.get(context(2L, "PLATFORM"), replacement.scope().identity(replacement.sceneCode()), replacement.metadataRevisionId()).operation())
                .isEqualTo(io.saasforge.metadatachange.core.MetadataOperation.CREATE);
        var deleted = publish(2L, tx.execute(s -> service.removeOverride(context(2L, "PLATFORM"), "test-content", replacement.policyVersion())));
        assertThat(service.list(context(2L, "PLATFORM"), MetadataScope.APP)).isEmpty();
        assertThat(service.publications(context(2L, "PLATFORM"), MetadataScope.APP)).singleElement()
                .satisfies(head -> assertThat(head.versionNo()).isEqualTo(deleted.policyVersion()));
        var recreated = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, deleted.policyVersion())));
        assertThat(repository.findApp(2L, "test-content")).isEmpty();
        publish(2L, recreated);
        assertThat(repository.findApp(2L, "test-content")).isPresent();
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_head", Long.class)).isEqualTo(1L);
    }
    @Test void publicationFailureRollsBackRuntimeAndPublicationPointers() {
        var draft = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, 0)));
        jdbc.execute("alter table metadata_publication_action add constraint test_reject_publish check (published_by <> 42)");
        try {
            assertThatThrownBy(() -> publish(2L, draft)).isInstanceOf(RuntimeException.class);
            assertThat(repository.findApp(2L, "test-content")).isEmpty();
            assertThat(repository.findPublication(draft.scope(), "test-content").orElseThrow().draftRevisionId()).isEqualTo(draft.metadataRevisionId());
            assertThat(repository.scanPlatformRevisions(10).values()).allMatch(value -> value == 0);
        } finally { jdbc.execute("alter table metadata_publication_action drop constraint test_reject_publish"); }
    }
    @Test void currentVersionRestoreAndStaleDraftEditsAreRejected() {
        var first = tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, 0)));
        assertThatThrownBy(() -> tx.execute(s -> service.restore(context(2L, "PLATFORM"), MetadataScope.APP,
                "test-content", first.metadataRevisionId(), first.policyVersion())))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> tx.execute(s -> service.save(context(2L, "PLATFORM"), mutation(MetadataScope.APP, 0))))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> tx.execute(s -> service.publish(context(2L, "PLATFORM"), MetadataScope.APP,
                "test-content", first.metadataRevisionId(), "stale")))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
    }
    @Test void globalRequiresPlatformAndUnsupportedRedisIsRejected() {
        assertThatThrownBy(() -> tx.execute(s -> service.save(context(2L, "INTERNAL"), mutation(MetadataScope.GLOBAL, 0))))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        var redis = new CachePolicy(CacheMode.REDIS, POLICY.localTtl(), POLICY.redisTtl(), POLICY.negativeTtl(), 100, 1048576, 1024, true);
        assertThatThrownBy(() -> tx.execute(s -> service.save(context(2L, "PLATFORM"), new CachePolicyMutation(MetadataScope.APP, "test-content", redis, 0))))
                .isInstanceOf(IllegalArgumentException.class);
    }
    private io.saasforge.cache.core.CachePolicySaveResult publish(Long app, io.saasforge.cache.core.CachePolicySaveResult staged) {
        return tx.execute(s -> service.publish(context(app, "PLATFORM"), staged.scope().scope(), staged.sceneCode(),
                staged.metadataRevisionId(), staged.metadataRevisionId().toString()));
    }
    private CachePolicyMutation mutation(MetadataScope scope, long expected) { return new CachePolicyMutation(scope, "test-content", POLICY, expected); }
    private static SecurityContext context(Long app, String tenantType) { return new SecurityContext(new TenantContext(9L, "t", tenantType, "Tenant", 1), new AppContext(app, "app-" + app, "App", 1), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), tenantType.equals("PLATFORM") ? Set.of("SUPER_ADMIN") : Set.of(), Set.of("cache:policy:read", "cache:policy:write", "cache:policy:restore"), List.of(), "test"); }
}
