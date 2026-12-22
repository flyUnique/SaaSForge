package io.saasforge.metadatachange.adapter.persistence.mybatis;

import io.saasforge.metadatachange.application.MetadataChangeService;
import io.saasforge.metadatachange.application.MetadataRevisionQueryService;
import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshot;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataResourceAccessPolicy;
import io.saasforge.metadatachange.port.MetadataResourceSchema;
import io.saasforge.security.AppContext;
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
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class MetadataRevisionPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static MetadataChangeService service;
    static MybatisMetadataRevisionRepository repository;
    static MetadataRevisionQueryService reader;
    static final MetadataSnapshot SNAPSHOT = new MetadataSnapshotCodec().encode(1, "{\"mode\":\"LOCAL\"}", Set.of("mode"));

    @BeforeAll static void setup() throws Exception {
        var ds = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(ds);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds,2L,1L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds,3L,1L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds,2L,9L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(ds,3L,10L);
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), ds));
        config.addMapper(MetadataResourceHeadMapper.class);
        config.addMapper(MetadataRevisionMapper.class);
        var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config));
        repository = new MybatisMetadataRevisionRepository(session.getMapper(MetadataResourceHeadMapper.class), session.getMapper(MetadataRevisionMapper.class), io.saasforge.metadatachange.port.MetadataSnapshotCache.direct());
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        MetadataResourceSchema schema = new MetadataResourceSchema() {
            public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() { return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE,java.util.Set.of(io.saasforge.metadata.MetadataScope.APP,io.saasforge.metadata.MetadataScope.TENANT,io.saasforge.metadata.MetadataScope.GLOBAL),"TEST_HISTORY",false,false,"TEST_HISTORY_HAS_NO_RUNTIME",null); }

            public String resourceType() { return "CONFIG"; }
            public boolean canRestore(int version) { return version == 1; }
            public MetadataSnapshot encode(int version, String json) { return new MetadataSnapshotCodec().encode(version, json, Set.of("mode")); }
        };
        MetadataResourceAccessPolicy policy = new MetadataResourceAccessPolicy() {
            public String resourceType() { return "CONFIG"; }
            public void requireRead(SecurityContext context, MetadataIdentity identity) { }
            public void requireWrite(SecurityContext context, MetadataIdentity identity) { }
        };
        var registry = new MetadataResourceRegistry(List.of(schema), List.of(policy));
        service = new MetadataChangeService(repository, registry, Clock.systemUTC());
        reader = new MetadataRevisionQueryService(repository, registry, new MetadataSnapshotCodec(), List.of());
    }
    @BeforeEach void reset() { jdbc.execute("truncate message_rule_installation_status, metadata_installation_selection_action, metadata_publication_action, metadata_publication_head, metadata_resource_revision, metadata_resource_head cascade"); }

    @Test void systemBaselineHasExplicitMigrationOriginWithoutInventedEntryActor() {
        baselineHead();
        baseline("SYSTEM", null, null, null, "migration:fixture_resource_baseline", 1);
        var imported = reader.get(context(2L), identity(2L), 702L);
        assertThat(imported.operation().name()).isEqualTo("BASELINE");
        assertThat(imported.changedBy()).isNull();
        assertThat(imported.entryAppId()).isNull();
        assertThat(imported.entryTenantId()).isNull();
        assertThat(jdbc.queryForObject("select execution_reference from metadata_resource_revision where id=702", String.class))
                .isEqualTo("migration:fixture_resource_baseline");
        jdbc.update("update metadata_resource_head set version_no=1,current_revision_id=702 where id=701");
        var next = tx.execute(status -> service.append(context(2L), command(identity(2L), 1, MetadataOperation.UPDATE)));
        assertThat(next.changedBy()).isEqualTo(context(2L).actor().actorId());
        assertThat(next.predecessorId()).isEqualTo(702L);
        assertThat(jdbc.queryForObject("select changed_by_type from metadata_resource_revision where id=?", String.class, next.id()))
                .isEqualTo("SYS_USER");
    }

    @Test void baselineCannotImpersonateAUserOrClaimAnEntryScopeOrLoseItsSource() {
        baselineHead();
        assertThatThrownBy(() -> baseline("SYS_USER", 42L, 2L, 1L, "migration:test", 1)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> baseline("SYSTEM", 42L, null, null, "migration:test", 1)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> baseline("SYSTEM", null, 2L, 1L, "migration:test", 1)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> baseline("SYSTEM", null, null, null, " ", 1)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThatThrownBy(() -> baseline("SYSTEM", null, null, null, "migration:test", 2)).isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Integer.class)).isZero();
    }

    @Test void ordinaryEditsStillRequireRegisteredUserAndRealEntryContext() {
        var first = create(identity(2L));
        assertThatThrownBy(() -> jdbc.update("""
                insert into metadata_resource_revision(id,head_id,metadata_scope,app_id,resource_type,resource_key,version_no,operation,
                    schema_version,snapshot_json,digest,changed_by_type,changed_by,entry_app_id,entry_tenant_id,changed_at)
                select 703,head_id,metadata_scope,app_id,resource_type,resource_key,2,'UPDATE',schema_version,snapshot_json,digest,
                    'SYS_USER',null,null,null,now() from metadata_resource_revision where id=?
                """, first.id())).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    @Test void normalApplicationCommandsCannotCreateTechnicalBaselines() {
        assertThatThrownBy(() -> new MetadataChangeCommand(identity(2L), 0,
                MetadataOperation.valueOf("BASELINE"), SNAPSHOT, null)).hasMessageContaining("migration");
    }

    private void baselineHead() {
        jdbc.update("insert into metadata_resource_head(id,metadata_scope,app_id,resource_type,resource_key,version_no) values(701,'APP',2,'CONFIG','one',0)");
    }
    private void baseline(String actorType, Long actor, Long entryApp, Long entryTenant, String source, long version) {
        jdbc.update("""
                insert into metadata_resource_revision(id,head_id,metadata_scope,app_id,resource_type,resource_key,version_no,operation,
                    schema_version,snapshot_json,digest,changed_by_type,changed_by,entry_app_id,entry_tenant_id,execution_reference,changed_at)
                values(702,701,'APP',2,'CONFIG','one',?,'BASELINE',1,?,?,?,?,?,?,?,now())
                """, version, SNAPSHOT.canonicalJson(), SNAPSHOT.digest(), actorType, actor, entryApp, entryTenant, source);
    }

    @Test void olderStoredPageAndItsHeadUseOneApplicationRepeatableReadSnapshot() throws Exception {
        var first = create(identity(2L));
        var current = tx.execute(status -> service.append(context(2L), command(identity(2L), 1, MetadataOperation.UPDATE)));
        var observed = org.mockito.Mockito.spy(repository);
        org.mockito.Mockito.doAnswer(invocation -> {
            requireDatabaseRepeatableRead();
            var page = invocation.callRealMethod();
            if ((int) invocation.getArgument(3) > 0) concurrentEdit(2);
            return page;
        }).when(observed).listApp(org.mockito.ArgumentMatchers.eq(2L), org.mockito.ArgumentMatchers.eq("CONFIG"),
                org.mockito.ArgumentMatchers.eq("one"), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        var query = transactionalReader(new MetadataRevisionQueryService(observed, readerRegistry(), new MetadataSnapshotCodec(), List.of()));
        var page = query.list(context(2L), identity(2L), 2, 1);
        assertThat(page.items()).containsExactly(first);
        assertThat(page.currentRevisionId()).isEqualTo(current.id());
        assertThat(repository.currentAppVersion(2L, "CONFIG", "one")).isEqualTo(3);
    }

    @Test void detailAndItsHeadUseOneApplicationRepeatableReadSnapshot() throws Exception {
        var first = create(identity(2L));
        var current = tx.execute(status -> service.append(context(2L), command(identity(2L), 1, MetadataOperation.UPDATE)));
        var observed = org.mockito.Mockito.spy(repository);
        org.mockito.Mockito.doAnswer(invocation -> {
            requireDatabaseRepeatableRead();
            var detail = invocation.callRealMethod();
            concurrentEdit(2);
            return detail;
        }).when(observed).findApp(2L, "CONFIG", "one", first.id());
        org.mockito.Mockito.doAnswer(invocation -> {
            requireDatabaseRepeatableRead();
            return invocation.callRealMethod();
        }).when(observed).listApp(org.mockito.ArgumentMatchers.eq(2L), org.mockito.ArgumentMatchers.eq("CONFIG"),
                org.mockito.ArgumentMatchers.eq("one"), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        var query = transactionalReader(new MetadataRevisionQueryService(observed, readerRegistry(), new MetadataSnapshotCodec(), List.of()));
        var detail = query.getDetail(context(2L), identity(2L), first.id());
        assertThat(detail.revision()).isEqualTo(first);
        assertThat(detail.currentRevisionId()).isEqualTo(current.id());
        assertThat(repository.currentAppVersion(2L, "CONFIG", "one")).isEqualTo(3);
    }

    @Test void olderNativePageAndItsHeadUseOneApplicationRepeatableReadSnapshot() throws Exception {
        var first = create(identity(2L));
        var current = tx.execute(status -> service.append(context(2L), command(identity(2L), 1, MetadataOperation.UPDATE)));
        var nativeIdentity = new MetadataIdentity(MetadataScope.APP, 2L, "NATIVE", "one");
        var provider = new io.saasforge.metadatachange.port.MetadataVersionProvider() {
public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport(){return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE,java.util.Set.of(io.saasforge.metadata.MetadataScope.APP),"TEST_HISTORY",false,false,"TEST_HISTORY_HAS_NO_RUNTIME",null);}

            public String resourceType() { return "NATIVE"; }
            public void requireRead(SecurityContext context, MetadataIdentity identity) { }
            public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long id) { throw new UnsupportedOperationException(); }
            public io.saasforge.metadatachange.core.MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
                requireDatabaseRepeatableRead();
                var raw = repository.listApp(2L, "CONFIG", "one", (pageNo - 1) * pageSize, pageSize);
                if (pageNo > 1) concurrentEdit(2);
                return new io.saasforge.metadatachange.core.MetadataRevisionPage(raw.items().stream().map(revision ->
                        new MetadataRevision(revision.id(), identity, revision.versionNo(), null, null, revision.snapshot(), null,
                                revision.changedBy(), null, null, revision.changedAt(), "DRAFT", false,
                                revision.contentRevision(), "NATIVE_APPLICATION_RESTORE_REQUIRED")).toList(), raw.total());
            }
        };
        var registry = new MetadataResourceRegistry(List.of(), List.of(), List.of(provider));
        var query = transactionalReader(new MetadataRevisionQueryService(repository, registry, new MetadataSnapshotCodec(), List.of()));
        var page = query.list(context(2L), nativeIdentity, 2, 1);
        assertThat(page.items()).extracting(MetadataRevision::id).containsExactly(first.id());
        assertThat(page.currentRevisionId()).isEqualTo(current.id());
        assertThat(repository.currentAppVersion(2L, "CONFIG", "one")).isEqualTo(3);
    }

    @Test void sameCodeAcrossAppsAndGlobalIsolated() {
        var a = create(identity(2L)); var b = create(identity(3L)); var g = create(identity(null));
        assertThat(a.id()).isNotIn(b.id(), g.id());
        assertThat(repository.findApp(3L, "CONFIG", "one", a.id())).isEmpty();
        assertThat(repository.findGlobal("CONFIG", "one", a.id())).isEmpty();
        assertThat(g.identity().appId()).isNull();
        assertThat(g.entryAppId()).isEqualTo(2L);
        assertThat(g.changedBy()).isEqualTo(42L);
    }
    @Test void tenantHistoriesAppendWithoutCollidingWithSharedOrOtherTenantHistories() {
        var app = create(identity(2L));
        var global = create(identity(null));
        assertThatCode(() -> {
            create(tenantIdentity(2L, 9L));
            create(tenantIdentity(2L, 10L));
            create(tenantIdentity(3L, 9L));
        }).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_head", Long.class)).isEqualTo(5L);
        assertThat(repository.listApp(2L, "CONFIG", "one", 0, 20).items()).containsExactly(app);
        assertThat(repository.listGlobal("CONFIG", "one", 0, 20).items()).containsExactly(global);
    }

    @Test void tenantReadRestoreAndVersionCountersNeverUseSharedOrOtherTenantHistory() {
        var a = tenantIdentity(2L, 9L);
        var aFirst = create(a);
        var b = create(tenantIdentity(2L, 10L));
        var otherApp = create(tenantIdentity(3L, 9L));
        var shared = create(identity(2L));
        tx.execute(status -> service.append(context(2L, 9L), command(a, 1, MetadataOperation.UPDATE)));
        assertThat(repository.currentTenantVersion(2L, 9L, "CONFIG", "one")).isEqualTo(2);
        assertThat(repository.currentTenantVersion(2L, 10L, "CONFIG", "one")).isEqualTo(1);
        assertThat(repository.currentAppVersion(2L, "CONFIG", "one")).isEqualTo(1);
        assertThat(repository.currentGlobalVersion("CONFIG", "one")).isZero();
        assertThat(reader.get(context(2L, 9L), a, aFirst.id()).identity()).isEqualTo(a);
        assertThat(reader.list(context(2L, 9L), a, 2, 1).items()).containsExactly(aFirst);
        assertThat(reader.list(context(2L, 9L), a, 1, 1).total()).isEqualTo(2);
        assertThat(repository.findTenant(2L, 10L, "CONFIG", "one", aFirst.id())).isEmpty();
        assertThat(repository.findTenant(3L, 9L, "CONFIG", "one", aFirst.id())).isEmpty();
        for (Long foreignId : List.of(b.id(), otherApp.id(), shared.id())) {
            assertThatThrownBy(() -> reader.get(context(2L, 9L), a, foreignId))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class);
            assertThatThrownBy(() -> tx.execute(status -> service.append(context(2L, 9L),
                    new MetadataChangeCommand(a, 2, MetadataOperation.RESTORE, SNAPSHOT, foreignId))))
                    .isInstanceOf(io.saasforge.error.ApplicationException.class);
        }
        var restored = tx.execute(status -> service.append(context(2L, 9L),
                new MetadataChangeCommand(a, 2, MetadataOperation.RESTORE, SNAPSHOT, aFirst.id())));
        assertThat(restored.identity().tenantId()).isEqualTo(9L);
        assertThat(restored.changedBy()).isEqualTo(42L);
        assertThat(restored.entryAppId()).isEqualTo(2L);
        assertThat(restored.entryTenantId()).isEqualTo(9L);
        assertThat(restored.restoredFromRevisionId()).isEqualTo(aFirst.id());
        assertThatThrownBy(() -> reader.list(context(2L, 10L), a, 1, 20))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(repository.listApp(2L, "CONFIG", "one", 0, 20).items()).containsExactly(shared);
    }

    @Test void privateHistoryRequiresTenantAndRejectsOtherTenantEntryContext() {
        var first = create(tenantIdentity(2L, 9L));
        assertThatThrownBy(() -> tx.execute(status -> service.append(context(2L, 10L),
                command(tenantIdentity(2L, 9L), 1, MetadataOperation.UPDATE))))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThatThrownBy(() -> copyRevision(first.id(), 2L, null, null, MetadataOperation.CREATE, null))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        var shared = create(identity(2L));
        assertThat(repository.findTenant(2L, 9L, "CONFIG", "one", shared.id())).isEmpty();
        assertThatThrownBy(() -> repository.currentTenantVersion(2L, null, "CONFIG", "one"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.listTenant(null, 9L, "CONFIG", "one", 0, 20))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void immutableRevisionCannotBeRewrittenWithOtherwiseValidContent() {
        var first = create(identity(2L));
        assertThatThrownBy(() -> jdbc.update("update metadata_resource_revision set snapshot_json='{\"mode\":\"CHANGED\"}' where id=?", first.id()))
                .hasRootCauseInstanceOf(java.sql.SQLException.class)
                .rootCause().hasMessageContaining("METADATA_REVISION_APPEND_ONLY");
        assertThat(repository.findApp(2L, "CONFIG", "one", first.id()).orElseThrow().snapshot()).isEqualTo(SNAPSHOT);
    }
    @Test void immutableRevisionCannotBeDeleted() {
        var first = create(identity(2L));
        assertThatThrownBy(() -> jdbc.update("delete from metadata_resource_revision where id=?", first.id()))
                .hasRootCauseInstanceOf(java.sql.SQLException.class)
                .rootCause().hasMessageContaining("METADATA_REVISION_APPEND_ONLY");
    }

    @Test void applicationRejectsRevisionWhoseNamespaceDisagreesWithItsEntry() {
        var first = create(identity(2L));
        assertThatThrownBy(() -> tx.execute(status -> service.append(context(3L),
                command(identity(2L), 1, MetadataOperation.UPDATE))))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(repository.listApp(2L, "CONFIG", "one", 0, 20).items()).containsExactly(first);
    }
    @Test void applicationDerivesPredecessorAndRejectsRestoreFromAnotherHistory() {
        var first = create(identity(2L));
        var other = create(identity(3L));
        assertThatThrownBy(() -> tx.execute(status -> service.append(context(2L),
                new MetadataChangeCommand(identity(2L), 1, MetadataOperation.RESTORE, SNAPSHOT, other.id()))))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(repository.findApp(2L, "CONFIG", "one", other.id())).isEmpty();
        assertThat(repository.findApp(3L, "CONFIG", "one", first.id())).isEmpty();
        assertThat(jdbc.queryForObject("select current_revision_id from metadata_resource_head where app_id=2", Long.class))
                .isEqualTo(first.id());
        var next = tx.execute(status -> service.append(context(2L), command(identity(2L), 1, MetadataOperation.UPDATE)));
        assertThat(next.predecessorId()).isEqualTo(first.id());
        assertThat(jdbc.queryForObject("select current_revision_id from metadata_resource_head where app_id=2", Long.class))
                .isEqualTo(next.id());
    }

    @Test void outerRollbackRemovesHeadAndRevision() {
        assertThatThrownBy(() -> tx.execute(s -> {
            service.append(context(2L), command(identity(2L), 0, MetadataOperation.CREATE));
            throw new IllegalStateException("rollback");
        })).hasMessage("rollback");
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_head", Long.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isZero();
    }
    @Test void concurrentExpectedVersionOnlyOneWins() throws Exception {
        var identity = identity(2L); create(identity);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Boolean> action = () -> {
                start.await(5, TimeUnit.SECONDS);
                try { tx.execute(s -> service.append(context(2L), command(identity, 1, MetadataOperation.UPDATE))); return true; }
                catch (io.saasforge.error.ApplicationException conflict) { return false; }
            };
            var first = pool.submit(action); var second = pool.submit(action); start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isEqualTo(2L);
    }
    @Test void deleteAndRecreateContinuesChainAndRestoreCreatesAnotherVersion() {
        var identity = identity(2L); var first = create(identity);
        var deleted = tx.execute(s -> service.append(context(2L), command(identity, 1, MetadataOperation.DELETE)));
        var recreated = tx.execute(s -> service.append(context(2L), command(identity, 2, MetadataOperation.CREATE)));
        assertThat(recreated.versionNo()).isEqualTo(3);
        assertThat(recreated.predecessorId()).isEqualTo(deleted.id());
        var restored = tx.execute(s -> service.append(context(2L), new MetadataChangeCommand(identity, 3, MetadataOperation.RESTORE, SNAPSHOT, first.id())));
        assertThat(restored.versionNo()).isEqualTo(4);
        assertThat(restored.restoredFromRevisionId()).isEqualTo(first.id());
    }
    @Test void missingWriteTransactionAndCrossAppRejectedEvenWithPermissiveProvider() {
        assertThatThrownBy(() -> service.append(context(2L), command(identity(2L), 0, MetadataOperation.CREATE)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> tx.execute(s -> service.append(context(2L), command(identity(3L), 0, MetadataOperation.CREATE))))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
    }
    @Test void restoreCannotUseAnotherIdentityOrDeletedSnapshot() {
        var other = create(identity(3L)); var identity = identity(2L); create(identity);
        assertThatThrownBy(() -> tx.execute(s -> service.append(context(2L), new MetadataChangeCommand(identity, 1, MetadataOperation.RESTORE, SNAPSHOT, other.id()))))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        var deleted = tx.execute(s -> service.append(context(2L), command(identity, 1, MetadataOperation.DELETE)));
        assertThatThrownBy(() -> tx.execute(s -> service.append(context(2L), new MetadataChangeCommand(identity, 2, MetadataOperation.RESTORE, SNAPSHOT, deleted.id()))))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
    }
    private static MetadataResourceRegistry readerRegistry() {
        MetadataResourceSchema schema = new MetadataResourceSchema() {
            public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() { return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NON_EXECUTABLE,java.util.Set.of(io.saasforge.metadata.MetadataScope.APP,io.saasforge.metadata.MetadataScope.TENANT,io.saasforge.metadata.MetadataScope.GLOBAL),"TEST_HISTORY",false,false,"TEST_HISTORY_HAS_NO_RUNTIME",null); }

            public String resourceType() { return "CONFIG"; }
            public boolean canRestore(int version) { return version == 1; }
            public MetadataSnapshot encode(int version, String json) { return new MetadataSnapshotCodec().encode(version, json, Set.of("mode")); }
        };
        MetadataResourceAccessPolicy policy = new MetadataResourceAccessPolicy() {
            public String resourceType() { return "CONFIG"; }
            public void requireRead(SecurityContext context, MetadataIdentity identity) { }
            public void requireWrite(SecurityContext context, MetadataIdentity identity) { }
        };
        return new MetadataResourceRegistry(List.of(schema), List.of(policy));
    }
    private static MetadataRevisionQueryService transactionalReader(MetadataRevisionQueryService reader) {
        var proxy = new org.springframework.aop.framework.ProxyFactory(reader);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(tx.getTransactionManager(),
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));
        return (MetadataRevisionQueryService) proxy.getProxy();
    }
    private static void requireDatabaseRepeatableRead() {
        assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
        assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isCurrentTransactionReadOnly()).isTrue();
        assertThat(jdbc.queryForObject("select current_setting('transaction_isolation')", String.class)).isEqualTo("repeatable read");
    }
    private static void concurrentEdit(long expectedVersion) {
        try (var writer = Executors.newVirtualThreadPerTaskExecutor()) {
            writer.submit(() -> tx.execute(status -> service.append(context(2L),
                    new MetadataChangeCommand(identity(2L), expectedVersion, MetadataOperation.UPDATE, SNAPSHOT, null))))
                    .get(10, TimeUnit.SECONDS);
        } catch (Exception failure) { throw new AssertionError("Concurrent writer must commit before head selection", failure); }
    }
    private void copyRevision(Long sourceId, Long appId, Long tenantId, Long predecessorId,
            MetadataOperation operation, Long restoredFrom) {
        jdbc.update("""
                insert into metadata_resource_revision(id, head_id, metadata_scope, app_id, tenant_id, resource_type, resource_key,
                    version_no, predecessor_id, operation, schema_version, snapshot_json, digest, restored_from_revision_id,
                    changed_by_type, changed_by, entry_app_id, entry_tenant_id, changed_at)
                select ?, head_id, metadata_scope, ?, ?, resource_type, resource_key, version_no + 10, ?, ?,
                    schema_version, snapshot_json, digest, ?, changed_by_type, changed_by, entry_app_id, entry_tenant_id, changed_at
                from metadata_resource_revision where id=?
                """, io.saasforge.common.id.MybatisPlusIdGenerator.nextId(), appId, tenantId, predecessorId,
                operation.name(), restoredFrom, sourceId);
    }
    private MetadataRevision create(MetadataIdentity identity) { return tx.execute(s -> service.append(context(identity.appId() == null ? 2L : identity.appId(), identity.tenantId() == null ? 9L : identity.tenantId()), command(identity, 0, MetadataOperation.CREATE))); }
    private MetadataChangeCommand command(MetadataIdentity identity, long version, MetadataOperation op) { return new MetadataChangeCommand(identity, version, op, op == MetadataOperation.DELETE ? null : SNAPSHOT, null); }
    private static MetadataIdentity identity(Long app) { return new MetadataIdentity(app == null ? MetadataScope.GLOBAL : MetadataScope.APP, app, "CONFIG", "one"); }
    private static MetadataIdentity tenantIdentity(Long app, Long tenant) {
        return new MetadataIdentity(MetadataScope.TENANT, app, tenant, "CONFIG", "one");
    }
    private static SecurityContext context(Long app) { return context(app, 9L); }
    private static SecurityContext context(Long app, Long tenant) {
        return new SecurityContext(new TenantContext(tenant, "platform", "PLATFORM", "Platform", 1), new AppContext(app, "app-" + app, "App", 1), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), Set.of(), List.of(), "test");
    }
}
