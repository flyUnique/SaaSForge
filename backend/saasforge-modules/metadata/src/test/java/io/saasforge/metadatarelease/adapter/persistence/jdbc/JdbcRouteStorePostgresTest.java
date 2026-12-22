package io.saasforge.metadatarelease.adapter.persistence.jdbc;

import java.util.Map;
import io.saasforge.metadatarelease.core.routing.RouteModels.VersionReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.routing.RouteChecks;
import io.saasforge.metadatarelease.core.routing.RouteModels.Action;
import io.saasforge.metadatarelease.core.routing.RouteModels.Binding;
import io.saasforge.metadatarelease.core.routing.RouteModels.Decision;
import io.saasforge.metadatarelease.core.routing.RouteModels.ExactVersion;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.routing.RouteModels.Mode;
import io.saasforge.metadatarelease.core.routing.RouteModels.Policy;
import io.saasforge.metadatarelease.core.routing.RouteModels.Revision;
import io.saasforge.metadatarelease.core.routing.RouteModels.State;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class JdbcRouteStorePostgresTest {
    @Container static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    static JdbcRouteStore store;
    static TransactionTemplate tx;
    static JdbcTemplate jdbc;
    static final Instant NOW = Instant.parse("2026-09-26T16:00:00Z");
    @BeforeAll static void setup() throws Exception {
        var source = new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(source);
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(source);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source,11L,17L);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source,12L,18L);
        jdbc.execute("create table route_test_business_task(id bigint primary key, binding_id bigint not null)");
        store = new JdbcRouteStore(source, new tools.jackson.databind.json.JsonMapper()); tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    }
    @Test void policyCasIsAppScopedAndOuterRollbackPreservesActiveAndHistory() {
        MetadataIdentity first = new MetadataIdentity(MetadataScope.APP, 11L, "TEST", "cas"); MetadataIdentity other = new MetadataIdentity(MetadataScope.APP, 12L, "TEST", "cas");
        State a = save(first); State b = save(other);
        assertThat(a.id()).isNotEqualTo(b.id());
        assertThat(store.find(first, "production")).isEmpty();
        assertThatThrownBy(() -> tx.execute(status -> store.append(first, "test", 0, revision(2), null, false, 23L, NOW))).isInstanceOf(RuntimeException.class);
        tx.executeWithoutResult(status -> { store.append(first, "test", 1, revision(2), 2L, false, 23L, NOW); status.setRollbackOnly(); });
        assertThat(store.find(first, "test").orElseThrow().currentRevision()).isEqualTo(1);
        assertThat(store.revision(first, "test", 2)).isEmpty();
        assertThat(store.find(other, "test").orElseThrow().currentRevision()).isEqualTo(1);
        tx.executeWithoutResult(status -> store.append(first, "test", 1, revision(2), 2L, false, 23L, NOW));
        assertThat(store.find(first, "test").orElseThrow().activeRevision()).isEqualTo(2);
        assertThat(store.revisions(first, "test", 0, 1)).extracting(Revision::revision).containsExactly(2L);
        assertThat(store.countRevisions(first, "test")).isEqualTo(2);
        assertThatThrownBy(() -> jdbc.update("update metadata_version_route_revision set reason = 'tamper' where policy_id = ?", a.id())).hasMessageContaining("IMMUTABLE");
    }
    @Test void policyIdentityCreationFactsAndExactNextCasAreDatabaseInvariants() {
        var state = save(new MetadataIdentity(MetadataScope.APP, 11L, "TEST", "immutable-policy"));
        for (String mutation : List.of("resource_key='changed'", "created_by_id=22", "created_at=created_at+interval '1 second'", "version_no=version_no+2", "paused=true", "version_no=version_no+1")) {
            assertThatThrownBy(() -> jdbc.update("update metadata_version_route_policy set " + mutation + " where id=?", state.id()))
                    .as(mutation).hasMessageContaining("ROUTE_POLICY");
        }
        assertThat(jdbc.update("update metadata_version_route_policy set paused=paused where id=?", state.id())).isEqualTo(1);
        assertThat(store.find(state.identity(), "test").orElseThrow().versionNo()).isEqualTo(1);
    }
    @Test void twoConcurrentCasWritersHaveOneWinner() throws Exception {
        MetadataIdentity identity = new MetadataIdentity(MetadataScope.APP, 11L, "TEST", "parallel"); save(identity);
        var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one = executor.submit(() -> race(identity, ready, start));
            var two = executor.submit(() -> race(identity, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue(); start.countDown();
            assertThat(List.of(one.get(10, TimeUnit.SECONDS), two.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        }
        assertThat(store.countRevisions(identity, "test")).isEqualTo(2);
    }
    @Test void bindingAndBusinessInsertRollbackTogetherAndSameKeyIsSerialized() throws Exception {
        MetadataIdentity identity = new MetadataIdentity(MetadataScope.APP, 11L, "TEST", "bind");
        Binding binding = binding(identity, 1001L, 17L);
        tx.executeWithoutResult(status -> {
            store.lockBinding(identity, "test", 11L, 17L, "same"); store.insertBinding(identity, binding);
            jdbc.update("insert into route_test_business_task values (1, 1001)"); status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("select count(*) from metadata_version_route_binding where id = 1001", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from route_test_business_task", Integer.class)).isZero();
        var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var one = executor.submit(() -> accept(identity, binding(identity, 1002L, 17L), ready, start));
            var two = executor.submit(() -> accept(identity, binding(identity, 1003L, 17L), ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue(); start.countDown();
            assertThat(one.get(10, TimeUnit.SECONDS)).isEqualTo(two.get(10, TimeUnit.SECONDS));
        }
        tx.executeWithoutResult(status -> {
            assertThat(store.lockBinding(identity, "test", 11L, 18L, "same")).isEmpty();
            assertThat(store.lockBinding(new MetadataIdentity(MetadataScope.APP, 12L, "TEST", "bind"), "test", 12L, 17L, "same")).isEmpty();
        });
    }
    static State save(MetadataIdentity i) { return tx.execute(status -> { store.lock(i, "test", 21L, NOW, true); return store.append(i, "test", 0, revision(1), null, false, 21L, NOW); }); }
    static Revision revision(long number) { return new Revision(number, Action.SAVE, new Policy(VersionReference.nativeVersion("v1"), "tenant", "salt", null, List.of(), null), 21L, NOW, "test", List.of(), null); }
    static Binding binding(MetadataIdentity i, Long id, Long tenant) { return new Binding(id, i.appId(), tenant, "test", "same", "a".repeat(64), "SYS_USER", 21L,
            new Decision(i, new ExactVersion(VersionReference.nativeVersion("v1"), "content1", "b".repeat(64), List.of(), Map.of(), Map.of()), null, Mode.FIXED, null, "FIXED", null), NOW); }
    static boolean race(MetadataIdentity i, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown(); start.await();
        try { tx.executeWithoutResult(status -> { var current = store.lock(i, "test", 21L, NOW, false); if (current.versionNo() != 1) throw RouteChecks.conflict(); store.append(i, "test", 1, revision(2), 2L, false, 21L, NOW); }); return true; }
        catch (io.saasforge.error.ApplicationException ex) { if (ex.errorCode().equals("METADATA_ROUTE_CONFLICT")) return false; throw ex; }
    }
    static Long accept(MetadataIdentity i, Binding b, CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown(); start.await(); return tx.execute(status -> { var existing = store.lockBinding(i, "test", b.sourceAppId(), b.tenantId(), "same"); if (existing.isPresent()) return existing.get().id(); store.insertBinding(i, b); return b.id(); });
    }
}
