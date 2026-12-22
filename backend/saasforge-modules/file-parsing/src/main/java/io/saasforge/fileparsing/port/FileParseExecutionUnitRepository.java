package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.flow.FileParseUnitProfileBinding;
import io.saasforge.fileparsing.core.flow.FileParseUnitFailure;
import tools.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Each mutation locks the owning request and rejects stale generation/cancelled state. */
public interface FileParseExecutionUnitRepository {
    int MAXIMUM_FREEZE_BATCH_SIZE = 20_000;

    record UnitSupervision(FileParseUnitSnapshot unit) {
        public UnitSupervision {
            if (unit == null || unit.state() != FileParseUnitSnapshot.State.WAITING_NODES || unit.flowSupervision() == null)
                throw new IllegalArgumentException("supervision requires the actual suspended unit");
        }
    }
    default UnitSupervision suspendForFlow(FileParseUnitSnapshot lease,
            io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef flow) {
        throw new UnsupportedOperationException("native unit Flow suspension unavailable");
    }
    default FileParseUnitSnapshot resumeFlow(UnitSupervision supervision,
            io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority authority) {
        throw new UnsupportedOperationException("native unit Flow resumption unavailable");
    }

    /** Atomically freezes the complete distinct plan set in input order, before any execution may begin. */
    List<FileParseUnitSnapshot> freezeBatch(FileParseExecutionScope scope, List<FileParseUnitPlan> plans, long generation, Instant now);
    FileParseUnitSnapshot freeze(FileParseExecutionScope scope, FileParseUnitPlan plan, long generation, Instant now);
    List<FileParseUnitSnapshot> findByRequest(FileParseExecutionScope scope);
    /** Exact scoped historical metadata, including real REPAIR children; no execution lease is granted. */
    Optional<FileParseUnitSnapshot> findById(FileParseExecutionScope scope,Long unitId);
    default List<FileParseUnitSnapshot> pageRoots(FileParseExecutionScope scope,long afterId,int limit) {
        throw new UnsupportedOperationException("bounded root metadata unavailable");
    }
    default long countRoots(FileParseExecutionScope scope) {
        throw new UnsupportedOperationException("root source coverage verification unavailable");
    }
    default Optional<FileParseUnitSnapshot> findByUnitCode(FileParseExecutionScope scope, String unitCode) {
        throw new UnsupportedOperationException("exact unit source verification unavailable");
    }
    default List<FileParseUnitSnapshot> findArtifactProducers(FileParseExecutionScope scope, String rootCode, Long artifactId) {
        throw new UnsupportedOperationException("artifact producer verification unavailable");
    }
    default List<FileParseUnitSnapshot> findAttempts(FileParseExecutionScope scope, String parentUnitCode) {
        return List.of();
    }
    default List<FileParseUnitProfileBinding> findProfileBindings(FileParseExecutionScope scope) {
        return findByRequest(scope).stream().map(unit -> new FileParseUnitProfileBinding(unit.scope(),
                unit.plan().groupId(), unit.plan().profileVersionId(), unit.plan().businessHandlerCode())).distinct().toList();
    }

    default List<FileParseUnitProfileBinding> findProfileBindings(Long tenantId, Long sourceAppId, List<Long> requestIds) {
        return requestIds.stream().distinct().flatMap(id -> findProfileBindings(
                new FileParseExecutionScope(tenantId, sourceAppId, id)).stream()).toList();
    }
    /** After validating request/parent fences, an unexpired durable resource wait propagates as typed
     * FileParseResourceWait without claiming or incrementing attempt; empty means ordinary contention. */
    Optional<FileParseUnitSnapshot> claim(FileParseExecutionScope scope, String unitCode,
            long generation, Instant now, Instant leaseUntil);
    boolean complete(FileParseUnitSnapshot lease, JsonNode result, String digest, List<Long> artifactIds, Instant now);
    default boolean defer(FileParseUnitSnapshot lease, Instant nextRunAt, Instant now) {
        throw new UnsupportedOperationException("durable resource wait is not implemented");
    }
    boolean fail(FileParseUnitSnapshot lease, FileParseUnitFailure failure, Instant now);
    default boolean fail(FileParseUnitSnapshot lease, FileParseUnitFailure failure, List<Long> diagnostics, Instant now) {
        if (!diagnostics.isEmpty()) throw new UnsupportedOperationException("diagnostic failure association unavailable");
        return fail(lease, failure, now);
    }
    default Optional<io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence> failedDiagnostic(FileParseExecutionScope scope, Long evidenceArtifactId) {
        return Optional.empty();
    }
    default List<io.saasforge.fileparsing.core.flow.FileParseFailedDiagnosticEvidence> failedDiagnostics(FileParseExecutionScope scope, String rootCode, long afterId, int limit) {
        return List.of();
    }
}
