package io.saasforge.metadatarelease.adapter.publication.mybatis;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataResourceHeadMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MetadataRevisionMapper;
import io.saasforge.metadatachange.adapter.persistence.mybatis.MybatisMetadataRevisionRepository;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.testsupport.PlatformSchemaFixture;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.apache.ibatis.datasource.pooled.PooledDataSource;
import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.transaction.SpringManagedTransactionFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class MetadataPublicationHeadPostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static final Instant NOW = Instant.parse("2026-10-02T10:00:00Z");
    static JdbcTemplate jdbc;
    static TransactionTemplate tx;
    static MybatisMetadataPublicationHeadRepository repository;
    static MybatisMetadataRevisionRepository revisions;

    @BeforeAll static void setup() throws Exception {
        var ds = new PooledDataSource("org.postgresql.Driver", POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(ds);
        PlatformSchemaFixture.initialize(ds);
        PlatformSchemaFixture.seedScope(ds, 2L, 9L);
        PlatformSchemaFixture.seedScope(ds, 3L, 10L);
        var config = new Configuration();
        config.setMapUnderscoreToCamelCase(true);
        config.setEnvironment(new Environment("test", new SpringManagedTransactionFactory(), ds));
        config.addMapper(MetadataPublicationHeadMapper.class);
        config.addMapper(MetadataResourceHeadMapper.class);
        config.addMapper(MetadataRevisionMapper.class);
        var session = new SqlSessionTemplate(new SqlSessionFactoryBuilder().build(config));
        repository = new MybatisMetadataPublicationHeadRepository(session.getMapper(MetadataPublicationHeadMapper.class));
        revisions = new MybatisMetadataRevisionRepository(session.getMapper(MetadataResourceHeadMapper.class), session.getMapper(MetadataRevisionMapper.class), io.saasforge.metadatachange.port.MetadataSnapshotCache.direct());
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
    }

    @BeforeEach void reset() {
        jdbc.execute("truncate metadata_publication_action, metadata_publication_head, metadata_resource_revision, metadata_resource_head, cache_policy cascade");
    }

    @Test void independentAppTenantAndGlobalHeadsAndBatchQueriesNeverOverlay() {
        var identities = List.of(identity(2L, null), identity(3L, null), identity(2L, 9L),
                identity(2L, 10L), identity(3L, 9L), identity(null, null));
        var heads = identities.stream().map(this::stageFirst).toList();
        for (var head : heads) {
            assertThat(repository.find(head.identity())).contains(head);
            assertThat(repository.list(head.identity().scope(), head.identity().appId(), head.identity().tenantId(), "CONFIG", 0, 10)).containsExactly(head);
            assertThat(repository.findAll(List.of(head.identity(), head.identity()))).containsExactly(head);
        }
        assertThat(repository.findAll(List.of())).isEmpty();
        assertThatThrownBy(() -> repository.findAll(identities)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.list(MetadataScope.APP, null, null, "CONFIG", 0, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.list(MetadataScope.GLOBAL, 2L, null, "CONFIG", 0, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> repository.list(MetadataScope.APP, 2L, null, "CONFIG", 0, 101)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void publicationAdvancesOnlyExactStagedRevisionAndRecordsTrustedActor() {
        var first = stageFirst(identity(2L, null));
        var published = published(first);
        tx.executeWithoutResult(s -> repository.publish(published, first.draftRevisionId(), 1, 42L, NOW));
        assertThat(repository.find(first.identity())).contains(published);
        assertThat(published.latestRevisionId()).isEqualTo(first.draftRevisionId());
        assertThat(jdbc.queryForMap("select head_id, metadata_revision_id, published_by, publication_version from metadata_publication_action"))
                .containsEntry("head_id", first.id()).containsEntry("metadata_revision_id", first.draftRevisionId())
                .containsEntry("published_by", 42L).containsEntry("publication_version", 2L);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.publish(published, first.draftRevisionId(), 1, 42L, NOW)))
                .isInstanceOf(ApplicationException.class);
        var nextRevision = append(first.identity(), 1, MetadataOperation.UPDATE);
        var draft = new MetadataPublicationHead(first.id(), first.identity(), nextRevision.id(), published.publishedRevisionId(), 3);
        tx.executeWithoutResult(s -> repository.stage(draft, 2));
        assertThat(repository.find(first.identity())).contains(draft);
        var wrongPublished = new MetadataPublicationHead(first.id(), first.identity(), null, first.draftRevisionId(), 4);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.publish(wrongPublished, first.draftRevisionId(), 3, 42L, NOW)))
                .isInstanceOf(ApplicationException.class);
        assertThat(repository.find(first.identity())).contains(draft);
    }

    @Test void stagedDeletionCanBePublishedWithoutDuplicatingContent() {
        var first = stageFirst(identity(2L, null));
        tx.executeWithoutResult(s -> repository.publish(published(first), first.draftRevisionId(), 1, 42L, NOW));
        var deletion = append(first.identity(), 1, MetadataOperation.DELETE);
        var draft = new MetadataPublicationHead(first.id(), first.identity(), deletion.id(), first.draftRevisionId(), 3);
        tx.executeWithoutResult(s -> repository.stage(draft, 2));
        tx.executeWithoutResult(s -> repository.publish(published(draft), deletion.id(), 3, 43L, NOW));
        assertThat(repository.find(first.identity()).orElseThrow().publishedRevisionId()).isEqualTo(deletion.id());
        assertThat(jdbc.queryForObject("select count(*) from metadata_resource_revision", Long.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from metadata_publication_action", Long.class)).isEqualTo(2);
    }

    @Test void domainTriggersAndRepositoryKeepPublicationIdentityImmutable() {
        var first = stageFirst(identity(2L, 9L));
        var foreign = append(identity(3L, 9L), 0, MetadataOperation.CREATE);
        assertThatThrownBy(() -> jdbc.update("update metadata_publication_head set draft_revision_id=? where id=?", foreign.id(), first.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(revisions.findTenant(2L, 9L, "CONFIG", "one", Long.MAX_VALUE)).isEmpty();
        assertThatThrownBy(() -> jdbc.update("update metadata_publication_head set app_id=3 where id=?", first.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update metadata_publication_head set metadata_scope='UNKNOWN' where id=?", first.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.stage(
                new MetadataPublicationHead(first.id(), identity(3L, 9L), foreign.id(), null, 2), 1)))
                .isInstanceOf(ApplicationException.class);
        assertThat(repository.find(first.identity())).contains(first);
    }

    @Test void actionFactsRejectScopeMismatchAndRemainImmutable() {
        var first = stageFirst(identity(2L, null));
        var foreign = stageFirst(identity(3L, null));
        tx.executeWithoutResult(s -> repository.publish(published(first), first.draftRevisionId(), 1, 42L, NOW));
        assertThatThrownBy(() -> jdbc.update("insert into metadata_publication_action values (?,?,?,42,now(),3)",
                MybatisPlusIdGenerator.nextId(), first.id(), foreign.draftRevisionId())).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("update metadata_publication_action set published_by=43")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("delete from metadata_publication_action")).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void failedActionInsertRollsBackPublishedPointer() {
        var first = stageFirst(identity(2L, null));
        jdbc.execute("create function reject_test_publication() returns trigger language plpgsql as $$ begin raise exception 'ACTION_INSERT_FAILED'; end $$");
        jdbc.execute("create trigger reject_test_publication before insert on metadata_publication_action for each row execute function reject_test_publication()");
        try {
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.publish(published(first), first.draftRevisionId(), 1, 42L, NOW)))
                    .hasRootCauseInstanceOf(java.sql.SQLException.class);
            assertThat(repository.find(first.identity())).contains(first);
            assertThat(jdbc.queryForObject("select count(*) from metadata_publication_action", Long.class)).isZero();
        } finally {
            jdbc.execute("drop trigger reject_test_publication on metadata_publication_action");
            jdbc.execute("drop function reject_test_publication()");
        }
    }

    @Test void stagesRequireTransactionAndCannotRewritePublishedPointerOrIgnoreCas() {
        var revision = append(identity(2L, null), 0, MetadataOperation.CREATE);
        var first = new MetadataPublicationHead(MybatisPlusIdGenerator.nextId(), revision.identity(), revision.id(), null, 1);
        assertThatThrownBy(() -> repository.stage(first, 0)).isInstanceOf(IllegalStateException.class);
        var readOnly = new TransactionTemplate(tx.getTransactionManager());
        readOnly.setReadOnly(true);
        assertThatThrownBy(() -> readOnly.executeWithoutResult(s -> repository.stage(first, 0))).isInstanceOf(IllegalStateException.class);
        tx.executeWithoutResult(s -> repository.stage(first, 0));
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.stage(first, 0))).isInstanceOf(ApplicationException.class);
        assertThatThrownBy(() -> repository.publish(published(first), revision.id(), 1, 42L, NOW)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.publish(published(first), revision.id(), 1, 0L, NOW)))
                .isInstanceOf(IllegalArgumentException.class);
        var forged = new MetadataPublicationHead(first.id(), first.identity(), revision.id(), revision.id(), 2);
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> repository.stage(forged, 1))).isInstanceOf(ApplicationException.class);
        assertThat(repository.find(first.identity())).contains(first);
    }

    @Test void concurrentCreationAndPublicationHaveOneWinnerWithoutExternalLocks() throws Exception {
        var revision = append(identity(2L, null), 0, MetadataOperation.CREATE);
        runConcurrent(() -> repository.stage(new MetadataPublicationHead(MybatisPlusIdGenerator.nextId(), revision.identity(), revision.id(), null, 1), 0));
        var first = repository.find(revision.identity()).orElseThrow();
        runConcurrent(() -> repository.publish(published(first), revision.id(), 1, 42L, NOW));
        assertThat(jdbc.queryForObject("select count(*) from metadata_publication_head", Long.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from metadata_publication_action", Long.class)).isEqualTo(1);
    }

    private static void runConcurrent(Runnable action) throws Exception {
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<Boolean> attempt = () -> {
                start.await(5, TimeUnit.SECONDS);
                try { tx.executeWithoutResult(s -> action.run()); return true; }
                catch (ApplicationException conflict) { return false; }
            };
            var first = pool.submit(attempt);
            var second = pool.submit(attempt);
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
    }
    private MetadataPublicationHead stageFirst(MetadataIdentity identity) {
        var revision = append(identity, 0, MetadataOperation.CREATE);
        var head = new MetadataPublicationHead(MybatisPlusIdGenerator.nextId(), identity, revision.id(), null, 1);
        tx.executeWithoutResult(s -> repository.stage(head, 0));
        return head;
    }
    @Test void installationSelectionAndRestorationPreserveTheActualAuthoredDraftAcrossApps() {
        for (long app : List.of(2L, 3L)) {
            var first = stageFirst(identity(app, null));
            var active = published(first);
            tx.executeWithoutResult(status -> repository.publish(active, first.draftRevisionId(), 1, 42L, NOW));
            var authored = append(first.identity(), 1, MetadataOperation.UPDATE);
            var draft = new MetadataPublicationHead(first.id(), first.identity(), authored.id(), active.publishedRevisionId(), 3);
            tx.executeWithoutResult(status -> repository.stage(draft, 2));
            var installed = append(first.identity(), 2, MetadataOperation.UPDATE);
            var preparation = new io.saasforge.metadata.installation.NativeInstallationReference(8100L + app, 4, "a".repeat(64));
            var choice = new io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection(preparation, first.identity(),
                    first.id(), draft, installed.id(), io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection.Kind.INSTALL,
                    42L, app, 9L, NOW);
            tx.executeWithoutResult(status -> repository.selectInstallation(choice));
            assertThat(repository.find(first.identity())).contains(choice.after());
            assertThat(choice.after().draftRevisionId()).isEqualTo(authored.id());
            assertThat(jdbc.queryForObject("select selected_revision_id from metadata_installation_selection_action where head_id=?", Long.class, first.id()))
                    .isEqualTo(installed.id());
            var restore = new io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection(preparation, first.identity(),
                    first.id(), choice.after(), active.publishedRevisionId(), io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection.Kind.RESTORE,
                    42L, app, 9L, NOW.plusSeconds(1));
            tx.executeWithoutResult(status -> repository.selectInstallation(restore));
            assertThat(repository.find(first.identity())).contains(restore.after());
            assertThat(restore.after().draftRevisionId()).isEqualTo(authored.id());
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> repository.selectInstallation(choice)))
                    .isInstanceOf(ApplicationException.class);
            assertThatThrownBy(() -> jdbc.update("delete from metadata_installation_selection_action where head_id=?", first.id()))
                    .hasMessageContaining("METADATA_REVISION_APPEND_ONLY");
        }
    }

    @Test void installationWithNoPriorSelectionRestoresExplicitEmptySelectionInAppTenantAndGlobalScopes() {
        for (var identity : List.of(identity(2L, null), identity(3L, 9L), new MetadataIdentity(MetadataScope.GLOBAL, null, null, "CONFIG", "installation-default"))) {
            var revision = append(identity, 0, MetadataOperation.CREATE);
            long headId = MybatisPlusIdGenerator.nextId();
            var preparation = new io.saasforge.metadata.installation.NativeInstallationReference(8300L, 1, "b".repeat(64));
            var choice = new io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection(preparation, identity,
                    headId, null, revision.id(), io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection.Kind.INSTALL, 42L, 2L, 9L, NOW);
            tx.executeWithoutResult(status -> repository.selectInstallation(choice));
            var restore = new io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection(preparation, identity,
                    headId, choice.after(), null, io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection.Kind.RESTORE, 42L, 2L, 9L, NOW.plusSeconds(1));
            tx.executeWithoutResult(status -> repository.selectInstallation(restore));
            var restored = repository.find(identity).orElseThrow();
            assertThat(restored.publishedRevisionId()).isNull();
            assertThat(restored.draftRevisionId()).isNull();
            assertThat(restored.versionNo()).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from metadata_installation_selection_action where head_id=?", Long.class, headId)).isEqualTo(2);
        }
    }

    private MetadataRevision append(MetadataIdentity identity, long expected, MetadataOperation operation) {
        var snapshot = operation == MetadataOperation.DELETE ? null : new MetadataSnapshotCodec().encode(1, "{\"mode\":\"LOCAL\"}", Set.of("mode"));
        return tx.execute(s -> revisions.appendInCurrentTransaction(new MetadataRevision(MybatisPlusIdGenerator.nextId(), identity,
                expected + 1, null, operation, snapshot, null, 42L, 2L, 9L, NOW, null, null, null, null), expected));
    }

    @Test void publicationEligibilityUsesActualOwnedSelectionFactsAndNeverAnAuthorOrdinal() {
        var first = stageFirst(identity(2L, null));
        assertThat(repository.wasPublished(first.identity(), first.draftRevisionId())).isFalse();
        tx.executeWithoutResult(status -> repository.publish(published(first), first.draftRevisionId(), 1, 42L, NOW));
        assertThat(repository.wasPublished(first.identity(), first.draftRevisionId())).isTrue();
        assertThat(repository.wasPublished(identity(3L, null), first.draftRevisionId())).isFalse();
        var next = append(first.identity(), 1, MetadataOperation.UPDATE);
        var staged = new MetadataPublicationHead(first.id(), first.identity(), next.id(), first.draftRevisionId(), 3);
        tx.executeWithoutResult(status -> repository.stage(staged, 2));
        assertThat(repository.wasPublished(first.identity(), next.id())).isFalse();
        tx.executeWithoutResult(status -> repository.publish(published(staged), next.id(), 3, 42L, NOW));
        assertThat(repository.wasPublished(first.identity(), first.draftRevisionId())).isTrue();
    }
    private static MetadataPublicationHead published(MetadataPublicationHead head) {
        return new MetadataPublicationHead(head.id(), head.identity(), null, head.draftRevisionId(), head.versionNo() + 1);
    }
    private static MetadataIdentity identity(Long app, Long tenant) {
        return new MetadataIdentity(app == null ? MetadataScope.GLOBAL : tenant == null ? MetadataScope.APP : MetadataScope.TENANT, app, tenant, "CONFIG", "same");
    }
}
