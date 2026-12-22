package io.saasforge.ledger;

import io.saasforge.ledger.core.LedgerDefinition;
import io.saasforge.ledger.core.LedgerModel;
import io.saasforge.ledger.core.LedgerService;
import io.saasforge.ledger.port.LedgerEvidenceResolver;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LedgerLineageTest {
    @Test void usesFrozenExactReferenceAndFiltersUnauthorizedNodesAndEdges() {
        var original = LedgerServiceTest.definition();
        var definition = new LedgerDefinition(original.appCode(), original.code(), original.version(), original.label(), original.sourceKey(),
                original.datasetVersionId(), original.columns(), original.rowKeyField(), original.dimensions(), original.metrics(),
                original.parameters(), new LedgerDefinition.SourceMapping("evidence", "document", "id", "id"));
        var root = new LedgerModel.EvidenceRef("document", "1", "1");
        var hidden = new LedgerModel.EvidenceRef("document", "secret", "v1");
        var resolver = new LedgerEvidenceResolver() {
            public String key() { return "evidence"; }
            public boolean canRead(SecurityContext context, LedgerModel.EvidenceRef ref) { return !ref.equals(hidden); }
            public LedgerModel.Lineage resolve(SecurityContext context, LedgerModel.EvidenceRef ref, int maximumNodes) {
                assertThat(ref).isEqualTo(root);
                return new LedgerModel.Lineage(ref,
                        List.of(new LedgerModel.EvidenceNode(root, "Original", "source", null, null),
                                new LedgerModel.EvidenceNode(hidden, "Invisible", "source", null, null)),
                        List.of(new LedgerModel.EvidenceEdge(root, hidden, "derived_from")), false);
            }
        };
        var ids = new AtomicLong();
        var service = new LedgerService(List.of(definition), List.of(new LedgerServiceTest.Source()), List.of(resolver),
                new LedgerServiceTest.MemoryStore(), LedgerServiceTest.CLOCK, ids::incrementAndGet, 100, 8192, 24);
        var context = LedgerServiceTest.context(1, 2, 3);
        var result = service.query(context, "sample", "1", Map.of(), List.of(), "lineage");
        assertThat(service.lineage(context, result.viewId(), "r0").nodes()).hasSize(1);
        assertThat(service.lineage(context, result.viewId(), "r0").edges()).isEmpty();
        var unavailable = new LedgerService(List.of(definition), List.of(new LedgerServiceTest.Source()), List.of(),
                new LedgerServiceTest.MemoryStore(), LedgerServiceTest.CLOCK, ids::incrementAndGet, 100, 8192, 24);
        var noResolver = unavailable.query(context, "sample", "1", Map.of(), List.of(), "unavailable");
        assertThat(noResolver.rows()).allMatch(r -> !r.traceable());
        assertThatThrownBy(() -> unavailable.lineage(context, noResolver.viewId(), "r0")).isInstanceOfSatisfying(io.saasforge.error.ApplicationException.class, error -> assertThat(error.errorCode()).isEqualTo("LEDGER_LINEAGE_UNAVAILABLE"));
    }
}
