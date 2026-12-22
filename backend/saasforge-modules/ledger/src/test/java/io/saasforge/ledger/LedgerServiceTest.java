package io.saasforge.ledger;

import io.saasforge.ledger.core.LedgerDefinition;
import io.saasforge.ledger.core.LedgerModel;
import io.saasforge.ledger.core.LedgerService;
import io.saasforge.ledger.port.LedgerSource;
import io.saasforge.ledger.port.LedgerStore;
import io.saasforge.reporting.domain.formula.ReportColumn;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LedgerServiceTest {
    static final Instant NOW = Instant.parse("2026-09-20T00:00:00Z");
    static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    final MemoryStore store = new MemoryStore();
    final Source source = new Source();
    final AtomicLong ids = new AtomicLong(100);
    final LedgerService service = new LedgerService(List.of(definition()), List.of(source), List.of(), store, CLOCK,
            ids::incrementAndGet, 10000, 8 * 1024 * 1024, 24);

    @Test void groupsAndDrillsTheOriginalDecimalRowsAfterTheSourceChanges() {
        var root = service.query(context(1, 2, 3), "sample", "1", Map.of(), List.of("currency", "party"), "request-1");
        assertThat(root.rows()).hasSize(1);
        assertThat(root.rows().getFirst().metrics().get("amount")).isEqualTo(ReportScalar.number("30.30"));
        source.rows = List.of(row("x", "999", "HKD", "changed"));
        var parties = service.drill(context(1, 2, 3), root.viewId(), root.rows().getFirst().key());
        assertThat(parties.rows()).hasSize(2);
        var details = service.drill(context(1, 2, 3), parties.viewId(), parties.rows().getFirst().key());
        assertThat(details.rows()).hasSize(2);
        assertThat(details.rows().getFirst().values().get("id")).isEqualTo(ReportScalar.text("1"));
        assertThat(details.totals().get("amount")).isEqualTo(ReportScalar.number("10.30"));
        assertThat(service.view(context(1, 2, 3), details.viewId(), 2, 1).rows().getFirst().values().get("id"))
                .isEqualTo(ReportScalar.text("2"));
    }

    @Test void idempotencyDoesNotReloadAndRejectsChangedGrouping() {
        var a = service.query(context(1, 2, 3), "sample", "1", Map.of(), List.of("currency"), "same");
        source.rows = List.of();
        var b = service.query(context(1, 2, 3), "sample", "1", Map.of(), List.of("currency"), "same");
        assertThat(b.snapshotId()).isEqualTo(a.snapshotId());
        assertThat(b.rows()).hasSize(1);
        assertThatThrownBy(() -> service.query(context(1, 2, 3), "sample", "1", Map.of(), List.of("currency", "party"), "same"))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_IDEMPOTENCY_CONFLICT"));
    }

    @Test void scopesEveryReadAndReauthorizesTheSource() {
        var root = service.query(context(1, 2, 3), "sample", "1", Map.of(), List.of("currency"), "scope");
        for (var other : List.of(context(9, 2, 3), context(1, 9, 3), context(1, 2, 9))) {
            assertThatThrownBy(() -> service.view(other, root.viewId(), 1, 20)).isInstanceOf(RuntimeException.class);
        }
        source.allowed = false;
        assertThatThrownBy(() -> service.view(context(1, 2, 3), root.viewId(), 1, 20)).hasMessageContaining("source denied");
    }

    @Test void rejectsMixedUnitSummariesDuplicateGrainAndForgedRows() {
        assertThatThrownBy(() -> service.query(context(1, 2, 3), "sample", "1", Map.of(), List.of("party"), "units"))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_UNIT_DIMENSION_REQUIRED"));
        source.rows = List.of(row("1", "1", "HKD", "a"), row("1", "2", "HKD", "b"));
        assertThatThrownBy(() -> service.query(context(1, 2, 3), "sample", "1", Map.of(), List.of("currency"), "duplicates"))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_SOURCE_INVALID"));
        source.rows = List.of(row("1", "1", "HKD", "a"));
        var root = service.query(context(1, 2, 3), "sample", "1", Map.of(), List.of("currency"), "valid");
        assertThatThrownBy(() -> service.drill(context(1, 2, 3), root.viewId(), "not-a-row"))
                .isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_ROW_UNAVAILABLE"));
    }

    @Test void sameCodeAndRequestKeyRemainIndependentAcrossTwoAppsAndTenants() {
        var a = definition();
        var b = new LedgerDefinition("app-9", a.code(), a.version(), a.label(), a.sourceKey(), a.datasetVersionId(),
                a.columns(), a.rowKeyField(), a.dimensions(), a.metrics(), a.parameters(), a.sourceMapping());
        var runtime = new LedgerService(List.of(a, b), List.of(source), List.of(), store, CLOCK,
                ids::incrementAndGet, 10000, 8 * 1024 * 1024, 24);
        var first = runtime.query(context(1, 2, 3), "sample", "1", Map.of(), List.of(), "shared-key");
        var second = runtime.query(context(9, 2, 3), "sample", "1", Map.of(), List.of(), "shared-key");
        var third = runtime.query(context(1, 8, 3), "sample", "1", Map.of(), List.of(), "shared-key");
        assertThat(second.snapshotId()).isNotEqualTo(first.snapshotId()).isNotEqualTo(third.snapshotId());
        assertThat(runtime.view(context(9, 2, 3), second.viewId(), 1, 20).rows()).hasSize(3);
        assertThatThrownBy(() -> runtime.view(context(1, 2, 3), second.viewId(), 1, 20)).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_UNAVAILABLE"));
        assertThat(store.snapshots).hasSize(3);
    }

    static LedgerDefinition definition() {
        return new LedgerDefinition("app-1", "sample", "1", "Sample", "fixture", null,
                List.of(new ReportColumn("id", ReportValueType.TEXT), new ReportColumn("amount", ReportValueType.NUMBER),
                        new ReportColumn("currency", ReportValueType.TEXT), new ReportColumn("party", ReportValueType.TEXT)),
                "id", List.of("currency", "party"), List.of(new LedgerDefinition.Metric("amount", "Amount",
                LedgerDefinition.Aggregate.SUM, "amount", Set.of("currency"))), Map.of(), null);
    }

    static ReportRow row(String id, String amount, String currency, String party) {
        return new ReportRow(Map.of("id", ReportScalar.text(id), "amount", ReportScalar.number(amount),
                "currency", ReportScalar.text(currency), "party", party == null ? ReportScalar.nullValue() : ReportScalar.text(party)));
    }

    static SecurityContext context(long app, long tenant, long actor) {
        return new SecurityContext(new TenantContext(tenant, "t", "BUSINESS", "Tenant", 0L),
                new AppContext(app, "app-" + app, "App", 0L), new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, actor, "User", "INTERNAL"),
                Set.of(), Set.of("ledger:query:run", "ledger:query:read", "ledger:lineage:read"), List.of(), "trace").withSessionId(8L);
    }

    static class Source implements LedgerSource {
        List<ReportRow> rows = List.of(row("1", "10.10", "HKD", "a"), row("2", "0.20", "HKD", "a"), row("3", "20", "HKD", null));
        boolean allowed = true;
        public String key() { return "fixture"; }
        public void authorize(SecurityContext context, LedgerDefinition definition, Map<String, ReportScalar> parameters) {
            if (!allowed) throw new IllegalStateException("source denied");
        }
        public LedgerModel.Loaded load(SecurityContext context, LedgerDefinition definition, Map<String, ReportScalar> parameters, int limit) {
            return new LedgerModel.Loaded(rows, "source-v1", NOW);
        }
    }

    static class MemoryStore implements LedgerStore {
        final Map<Long, LedgerModel.Snapshot> snapshots = new HashMap<>();
        final Map<Long, LedgerModel.View> views = new HashMap<>();
        public Optional<LedgerModel.Snapshot> findRequest(long app, long tenant, long actor, String key) {
            return snapshots.values().stream().filter(s -> s.appId() == app && s.tenantId() == tenant && s.requestedBy() == actor && s.idempotencyKey().equals(key)).findFirst();
        }
        public LedgerModel.Snapshot save(LedgerModel.Snapshot snapshot) {
            var existing = findRequest(snapshot.appId(), snapshot.tenantId(), snapshot.requestedBy(), snapshot.idempotencyKey());
            if (existing.isPresent()) return existing.get();
            snapshots.put(snapshot.id(), snapshot); return snapshot;
        }
        public Optional<LedgerModel.Snapshot> snapshot(long app, long tenant, long actor, long id) {
            return Optional.ofNullable(snapshots.get(id)).filter(s -> s.appId() == app && s.tenantId() == tenant && s.requestedBy() == actor);
        }
        public LedgerModel.View saveView(LedgerModel.View view) {
            var existing = views.values().stream().filter(v -> v.snapshotId().equals(view.snapshotId()) && v.path().equals(view.path())).findFirst();
            if (existing.isPresent()) return existing.get();
            views.put(view.id(), view); return view;
        }
        public Optional<LedgerModel.View> view(long app, long tenant, long actor, long id) {
            return Optional.ofNullable(views.get(id)).filter(v -> snapshot(app, tenant, actor, v.snapshotId()).isPresent());
        }
    }
}
