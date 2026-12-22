package io.saasforge.ledger;

import io.saasforge.ledger.adapter.persistence.JdbcLedgerStore;
import io.saasforge.ledger.core.LedgerModel;
import io.saasforge.ledger.core.LedgerService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
class LedgerJdbcStoreTest {
    @Container static final PostgreSQLContainer PG = new PostgreSQLContainer("postgres:16-alpine");
    static DriverManagerDataSource source;
    @BeforeAll static void schema() throws Exception {
        source = new DriverManagerDataSource(PG.getJdbcUrl(), PG.getUsername(), PG.getPassword());
        io.saasforge.testsupport.PlatformSchemaFixture.initialize(source);
        io.saasforge.testsupport.PlatformSchemaFixture.seedScope(source,1L,2L);
    }
    @Test void survivesRestartScopesReadsAndRejectsMutation() {
        var ids = new AtomicLong(800);
        var store = new JdbcLedgerStore(source);
        var fixture = new LedgerServiceTest.Source();
        var service = new LedgerService(List.of(LedgerServiceTest.definition()), List.of(fixture), List.of(), store,
                LedgerServiceTest.CLOCK, ids::incrementAndGet, 10000, 8 * 1024 * 1024, 24);
        var context = LedgerServiceTest.context(1, 2, 3);
        var root = service.query(context, "sample", "1", Map.of(), List.of("currency", "party"), "durable");
        var snapshot = store.snapshot(1, 2, 3, root.snapshotId()).orElseThrow();
        var reloaded = new JdbcLedgerStore(source);
        assertThat(reloaded.snapshot(1, 2, 3, root.snapshotId())).contains(snapshot);
        assertThat(reloaded.view(9, 2, 3, root.viewId())).isEmpty();
        assertThat(reloaded.snapshot(1, 9, 3, root.snapshotId())).isEmpty();
        assertThat(reloaded.snapshot(1, 2, 9, root.snapshotId())).isEmpty();
        var competitor = new LedgerModel.Snapshot(999L, snapshot.appId(), snapshot.tenantId(), snapshot.requestedBy(),
                snapshot.requestSessionId(), snapshot.definition(), snapshot.parameters(), snapshot.groupBy(),
                snapshot.rows(), snapshot.sourceStamp(), snapshot.refreshedAt(), snapshot.createdAt(), snapshot.expiresAt(),
                snapshot.securityDigest(), snapshot.dataScopeDigest(), snapshot.requestDigest(), snapshot.idempotencyKey());
        assertThat(reloaded.save(competitor).id()).isEqualTo(snapshot.id());
        var child = service.drill(context, root.viewId(), "g0");
        var restarted = new LedgerService(List.of(LedgerServiceTest.definition()), List.of(fixture), List.of(), reloaded,
                LedgerServiceTest.CLOCK, ids::incrementAndGet, 10000, 8 * 1024 * 1024, 24);
        assertThat(restarted.view(context, child.viewId(), 1, 20).rows()).hasSize(2);
        assertThatThrownBy(() -> new JdbcTemplate(source).update("update ledger_snapshot set source_app_id = 7 where id = ?", snapshot.id()))
                .hasMessageContaining("immutable");
        assertThatThrownBy(() -> new JdbcTemplate(source).update("update ledger_view set path_digest = 'tampered' where id = ?", root.viewId()))
                .hasMessageContaining("immutable");
    }
    @Test void concurrentRetriesConvergeOnOnePersistedSnapshotAndRootView() throws Exception {
        var ids = new AtomicLong(2000);
        var store = new JdbcLedgerStore(source);
        var runtime = new LedgerService(List.of(LedgerServiceTest.definition()), List.of(new LedgerServiceTest.Source()), List.of(), store,
                LedgerServiceTest.CLOCK, ids::incrementAndGet, 10000, 8 * 1024 * 1024, 24);
        var start = new java.util.concurrent.CyclicBarrier(2);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.concurrent.Callable<LedgerModel.Page> query = () -> {
                start.await();
                return runtime.query(LedgerServiceTest.context(1, 2, 3), "sample", "1", Map.of(), List.of("currency"), "concurrent");
            };
            var first = executor.submit(query);
            var second = executor.submit(query);
            var a = first.get(20, java.util.concurrent.TimeUnit.SECONDS);
            var b = second.get(20, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(a.snapshotId()).isEqualTo(b.snapshotId());
            assertThat(a.viewId()).isEqualTo(b.viewId());
            assertThat(new JdbcTemplate(source).queryForObject("select count(*) from ledger_snapshot where idempotency_key='concurrent'", Long.class))
                    .isEqualTo(1);
        }
    }

    @Test void retainsExactLargeAndSmallDecimalAmountsAndNumericDrillPaths() {
        var ids = new AtomicLong(4000);
        var store = new JdbcLedgerStore(source);
        var fixture = new LedgerServiceTest.Source();
        fixture.rows = List.of(LedgerServiceTest.row("1", "9007199254740993.25", "HKD", "a"),
                LedgerServiceTest.row("2", "0.00001", "HKD", "b"));
        var base = LedgerServiceTest.definition();
        var definition = new io.saasforge.ledger.core.LedgerDefinition(base.appCode(), base.code(), base.version(), base.label(),
                base.sourceKey(), base.datasetVersionId(), base.columns(), base.rowKeyField(), List.of("currency", "amount"),
                base.metrics(), base.parameters(), base.sourceMapping());
        var runtime = new LedgerService(List.of(definition), List.of(fixture), List.of(), store,
                LedgerServiceTest.CLOCK, ids::incrementAndGet, 10000, 8 * 1024 * 1024, 24);
        var context = LedgerServiceTest.context(1, 2, 3);
        var root = runtime.query(context, "sample", "1", Map.of(), List.of("currency", "amount"), "precision");
        assertThat(root.totals().get("amount")).isEqualTo(io.saasforge.reporting.domain.formula.ReportScalar.number("9007199254740993.25001"));
        var amounts = runtime.drill(context, root.viewId(), "g0");
        var leaf = runtime.drill(context, amounts.viewId(), "g1");
        assertThat(runtime.view(context, leaf.viewId(), 1, 20).rows().getFirst().values().get("amount"))
                .isEqualTo(io.saasforge.reporting.domain.formula.ReportScalar.number("0.00001"));
    }

}
