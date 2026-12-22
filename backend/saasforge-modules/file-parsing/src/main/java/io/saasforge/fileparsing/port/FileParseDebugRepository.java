package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseRecord;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Dependency;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Lease;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.OwnerType;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Revision;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Run;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RunCase;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Scoped persistence. Submission/revision/pin creation participate in the caller's application transaction. */
public interface FileParseDebugRepository {
    int MAXIMUM_FLOW_SLOTS=50000;
    List<io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile> technicalFiles(Scope scope, Long runId, Long runCaseId);
    default Optional<io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile> findTechnicalFile(Scope scope,Long runId,Long runCaseId,Long id) {
        throw new UnsupportedOperationException("Scoped Debug technical File lookup unavailable");
    }
    void insertTechnicalFile(io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile value);
    /** Joins the current Flow authority/publication transaction; no synchronous Case lease is substituted. */
    default void insertFlowTechnicalFile(io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowOwner current,
            io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile value) {
        throw new UnsupportedOperationException("Debug Flow technical publication is unavailable");
    }

    void insertCase(CaseRecord value);
    Optional<CaseRecord> lockCase(Scope scope, Long caseId);
    Optional<CaseRecord> findCase(Scope scope, Long caseId);
    List<CaseRecord> pageCases(Scope scope, int offset, int limit);
    boolean updateCaseMetadata(CaseRecord value, long expectedVersion);
    void appendRevision(Revision revision, long expectedCaseVersion);
    Optional<Revision> findRevision(Scope scope, Long revisionId);
    boolean archiveCase(Scope scope, Long caseId, long expectedVersion, Long actor, Instant now);
    List<Revision> caseRevisions(Scope scope, Long caseId);
    boolean isRevisionRetired(Scope scope, Long revisionId);
    default Optional<io.saasforge.fileparsing.core.debug.FileParseDebugRecords.RevisionLifecycle> revisionLifecycle(Scope scope, Long revisionId) {
        throw new UnsupportedOperationException("revision lifecycle facts unavailable");
    }
    boolean retireRevision(Scope scope, Long caseId, Long revisionId, long expectedVersion, Long actor, Instant now);
    void insertRun(Run run);
    void insertRunCase(RunCase value);
    boolean beginOcrCall(io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall call);
    java.util.Optional<io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome> ocrCallOutcome(Scope scope, Long runId, Long runCaseId, String logicalKey);
    void acknowledgeOcrCall(io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall call, io.saasforge.fileparsing.core.debug.FileParseDebugOcrCall.Outcome outcome, Instant now);
    void completeOcrCall(io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile raw, Instant now);
    record OcrCallFact(Long id, String logicalKey, String state, int caseAttempt, int nativeJobAttempt,
            Long technicalFileId, Instant dispatchedAt, Instant completedAt) { }
    default List<OcrCallFact> ocrCalls(Scope scope, Long runId, Long runCaseId, int limit) {
        throw new UnsupportedOperationException("debug call timeline is unavailable");
    }
    boolean hasUnknownOcrCall(Scope scope, Long runId);
    /** Unconfirmed owned native slots remain blockers after cancellation, timeout or a new Run. */
    boolean hasUnresolvedNativeCalls(Scope scope, Long runId);
    record PendingRun(Scope scope, Long runId, Long asyncJobId) { }
    List<PendingRun> pendingConvergence(Long afterRunId, int limit);
    List<Run> pageRuns(Scope scope, int offset, int limit);
    boolean failRun(Scope scope, Long runId, long generation, Long asyncJobId, String errorCode, Instant now);
    Optional<Run> findRun(Scope scope, Long runId);
    Optional<Run> lockRun(Scope scope, Long runId);
    Optional<Run> findByIdempotencyKey(Scope scope, String idempotencyKey);
    List<RunCase> pageRunCases(Scope scope, Long runId, int offset, int limit);
    Optional<Lease> claimCase(Scope scope, Long runId, Long runCaseId, long generation, Instant now, Instant leaseUntil);
    Optional<Lease> claimCase(Scope scope, Long runId, Long runCaseId, long generation, Instant now, Instant leaseUntil, int nativeJobAttempt);
    record DebugFlowSupervision(Scope scope, Long runId, Long runCaseId, long generation, int caseAttempt,
            int executionWindowNo, Instant deadline,
            List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef> flowRefs) {
        public DebugFlowSupervision {
            java.util.Objects.requireNonNull(scope); java.util.Objects.requireNonNull(deadline);
            if (runId == null || runId < 1 || runCaseId == null || runCaseId < 1 || generation < 0
                    || caseAttempt < 1 || executionWindowNo < 1 || flowRefs == null || flowRefs.isEmpty()
                    || flowRefs.size() > MAXIMUM_FLOW_SLOTS || flowRefs.stream().distinct().count() != flowRefs.size())
                throw new IllegalArgumentException("DEBUG_FLOW_SUPERVISION_INVALID");
            flowRefs = flowRefs.stream().sorted(java.util.Comparator.comparing(
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef::runId)).toList();
            var expected = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(scope.tenantId(), scope.sourceAppId());
            if (flowRefs.stream().anyMatch(ref -> !ref.scope().equals(expected)))
                throw new IllegalArgumentException("DEBUG_FLOW_SCOPE_MISMATCH");
        }
    }
    record CaseFinalizeLease(Lease lease, int parentJobAttempt) {
        public CaseFinalizeLease { java.util.Objects.requireNonNull(lease); if (parentJobAttempt < 1) throw new IllegalArgumentException("actual parent attempt required"); }
    }
    default DebugFlowSupervision suspendCaseForFlow(Lease lease,
            List<io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef> flowRefs, Instant now) {
        throw new UnsupportedOperationException("debug flow supervision unavailable");
    }
    default Optional<DebugFlowSupervision> flowSupervision(Scope scope, Long runId, Long runCaseId) {
        throw new UnsupportedOperationException("debug flow supervision unavailable");
    }
    /** Actual scoped frontier only; UNKNOWN is never drained. */
    default boolean flowDrained(DebugFlowSupervision supervision) {
        throw new UnsupportedOperationException("Debug Flow drain inspection unavailable");
    }
    default CaseFinalizeLease resumeCaseFlow(DebugFlowSupervision supervision,
            io.saasforge.asynctask.core.AsyncJob actualParentJob, Instant now) {
        throw new UnsupportedOperationException("debug flow finalization unavailable");
    }
    boolean markWaiting(Scope scope, Long runId, long generation, Instant now);
    boolean completeCase(Lease lease, CaseState state, String outputFile, String outputDigest, String diffFile,
            String diffDigest, long outputBytes, String errorCode, Instant now);
    boolean deferCase(Lease lease, Instant nextRunAt, Instant now);
    boolean cancel(Scope scope, Long runId, Long actor, Instant now);
    boolean finish(Scope scope, Long runId, long generation, Instant now);
    /** Lock real source requests in increasing ID order before locking revision/run owners. */
    void lockSourceRequests(Scope scope, List<Long> requestIds);
    void bindPins(Scope scope, OwnerType ownerType, Long ownerId, String closureDigest,
            List<Dependency> dependencies, Long actor, String executionReference, Instant now);
    int releasePins(Scope scope, OwnerType ownerType, Long ownerId, Long actor, String executionReference, Instant now);
    List<Dependency> pinnedDependencies(Scope scope, OwnerType ownerType, Long ownerId);
    boolean hasRequestPins(Scope scope, Long requestId);
    boolean hasRequiredBindingPins(Scope scope, String fileCode, String bizType, String bizId, String bizRole);
    boolean hasFilePins(Scope scope, String fileCode);
    /** Retention must call after source -> Case -> Run locks; this is not expiry or Hold authorization. */
    boolean hasRunRetentionBlockers(Scope scope, Long runId);
    boolean hasCaseRetentionBlockers(Scope scope, Long caseId);
}
