package io.saasforge.ledger.core;

import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportScalar;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class LedgerModel {
    private LedgerModel() { }
    public record Loaded(List<ReportRow> rows, String sourceStamp, Instant refreshedAt) {
        public Loaded { rows = List.copyOf(rows); LedgerDefinition.text(sourceStamp, 1024); Objects.requireNonNull(refreshedAt); }
    }
    public record Snapshot(Long id, long appId, long tenantId, long requestedBy, long requestSessionId,
                           LedgerDefinition definition, Map<String, ReportScalar> parameters, List<String> groupBy,
                           List<ReportRow> rows, String sourceStamp, Instant refreshedAt, Instant createdAt, Instant expiresAt,
                           String securityDigest, String dataScopeDigest, String requestDigest, String idempotencyKey) {
        public Snapshot {
            parameters = Map.copyOf(parameters); groupBy = List.copyOf(groupBy); rows = List.copyOf(rows);
        }
    }
    public record View(Long id, Long snapshotId, long appId, long tenantId, long requestedBy, List<ReportScalar> path, Instant createdAt) {
        public View { path = List.copyOf(path); }
    }
    public record ResultRow(String key, Map<String, ReportScalar> values, Map<String, ReportScalar> metrics,
                            boolean drillable, boolean traceable) {
        public ResultRow { values = Map.copyOf(values); metrics = Map.copyOf(metrics); }
    }
    public record Page(Long viewId, Long snapshotId, LedgerDefinition definition, List<String> groupBy,
                       List<ReportScalar> path, List<ResultRow> rows, Map<String, ReportScalar> totals,
                       long total, int pageNo, int pageSize, Instant refreshedAt, Instant expiresAt) {
        public Page {
            groupBy = List.copyOf(groupBy); path = List.copyOf(path); rows = List.copyOf(rows); totals = Map.copyOf(totals);
        }
    }
    public record EvidenceRef(String type, String id, String version) {
        public EvidenceRef { LedgerDefinition.token(type); LedgerDefinition.text(id, 128); LedgerDefinition.text(version, 128); }
    }
    public record EvidenceNode(EvidenceRef reference, String label, String kind, Instant occurredAt, String actorLabel) {
        public EvidenceNode {
            Objects.requireNonNull(reference); LedgerDefinition.text(label, 512); LedgerDefinition.token(kind);
            if (actorLabel != null) LedgerDefinition.text(actorLabel, 256);
        }
    }
    public record EvidenceEdge(EvidenceRef from, EvidenceRef to, String relation) {
        public EvidenceEdge { Objects.requireNonNull(from); Objects.requireNonNull(to); LedgerDefinition.token(relation); }
    }
    public record Lineage(EvidenceRef root, List<EvidenceNode> nodes, List<EvidenceEdge> edges, boolean truncated) {
        public Lineage { Objects.requireNonNull(root); nodes = List.copyOf(nodes); edges = List.copyOf(edges); }
    }
}
