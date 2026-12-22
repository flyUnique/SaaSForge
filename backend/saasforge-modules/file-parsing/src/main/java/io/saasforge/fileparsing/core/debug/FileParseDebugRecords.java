package io.saasforge.fileparsing.core.debug;

import tools.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Persistent debug identities. Source production identities are references, never rewritten execution owners. */
public final class FileParseDebugRecords {
    private FileParseDebugRecords() { }
    public static final long MAXIMUM_OUTPUT_BYTES = 20L * 1024 * 1024;
    public static final long MAXIMUM_RUN_BYTES = 200L * 1024 * 1024;
    public enum Mode { RULE_REPLAY, PARSE_COMPARE }
    public enum RunState { PENDING, RUNNING, WAITING_RESOURCE, WAITING_NODES, BLOCKED_UNKNOWN, COMPLETED, CANCELLED, ERROR }
    public enum CaseState { PENDING, RUNNING, WAITING_RESOURCE, WAITING_NODES, BLOCKED_UNKNOWN, PASS, FAIL, ERROR, CANCELLED }
    public enum OwnerType { REVISION, RUN }
    public enum DependencyKind { ARTIFACT, INPUT, GROUP, GROUP_ITEM, UNIT, PREPROCESS_UNIT, PREPROCESS_OUTPUT, RECEIPT, RELATION, PROFILE_VERSION, AI_INVOCATION, FILE, REUSED_RUN_CASE }
    public record Scope(Long tenantId, Long sourceAppId) {
        public Scope { id(tenantId); id(sourceAppId); }
    }
    public record CaseRecord(Long caseId, Scope scope, String code, String description, List<String> tags,
            Long currentRevisionId, boolean archived, Long createdBy, Long updatedBy, long versionNo,
            Instant createdAt, Instant updatedAt) {
        public CaseRecord {
            id(caseId); Objects.requireNonNull(scope); id(createdBy); id(updatedBy);
            if (code == null || !code.matches("[A-Za-z0-9_.:-]{1,100}") || description == null || description.length() > 4000
                    || tags.size() > 20 || tags.stream().anyMatch(tag -> tag == null || tag.isBlank() || tag.length() > 80 || tag.chars().anyMatch(Character::isISOControl)) || versionNo < 0)
                throw new IllegalArgumentException("invalid debug case");
            tags = List.copyOf(tags); Objects.requireNonNull(createdAt); Objects.requireNonNull(updatedAt);
            if (currentRevisionId != null) id(currentRevisionId);
        }
    }
    /** Current lifecycle facts; not part of immutable revision content or a fabricated action version. */
    public record RevisionLifecycle(Long revisionId, Long caseId, boolean isRetired, Instant retiredAt,
            long caseVersion, boolean caseArchived, Long currentRevisionId, boolean isCurrent) { }
    public record Revision(Long revisionId, Scope scope, Long caseId, int revisionNo, Long previousRevisionId,
            Long sourceRequestId, JsonNode sourceSelection, String sourceDigest, String expectedFileCode,
            String expectedDigest, FileParseGoldenAssertions assertions, Long actionBy, Instant actionAt) {
        public Revision {
            id(revisionId); Objects.requireNonNull(scope); id(caseId); id(sourceRequestId); id(actionBy);
            if (revisionNo < 1) throw new IllegalArgumentException("revision number must be positive");
            if (previousRevisionId != null) id(previousRevisionId);
            sourceSelection = object(sourceSelection); digest(sourceDigest); digest(expectedDigest);
            text(expectedFileCode); Objects.requireNonNull(assertions); Objects.requireNonNull(actionAt);
        }
        @Override public JsonNode sourceSelection() { return sourceSelection.deepCopy(); }
    }
    public record Run(Long runId, Scope scope, Mode mode, RunState state, String idempotencyKey,
            String frozenDigest, JsonNode frozenDefinition, Long requestedBy, Long asyncJobId,
            Long resumeFromRunId, int reuseDepth, long generation, int caseCount, int passCount, int failCount,
            int errorCount, int cancelledCount, long outputBytes, Instant createdAt, Instant deadline,
            Instant completedAt, Long cancelledBy, Instant cancelledAt) {
        public Run {
            id(runId); Objects.requireNonNull(scope); Objects.requireNonNull(mode); Objects.requireNonNull(state);
            text(idempotencyKey); digest(frozenDigest); frozenDefinition = object(frozenDefinition); id(requestedBy); id(asyncJobId);
            if (resumeFromRunId != null) id(resumeFromRunId);
            if (reuseDepth < 0 || reuseDepth > 8 || generation < 0 || caseCount < 1 || caseCount > 100
                    || passCount < 0 || failCount < 0 || errorCount < 0 || cancelledCount < 0
                    || passCount + failCount + errorCount + cancelledCount > caseCount || outputBytes < 0 || outputBytes > MAXIMUM_RUN_BYTES)
                throw new IllegalArgumentException("invalid debug run bounds");
            Objects.requireNonNull(createdAt); Objects.requireNonNull(deadline);
            if (!deadline.isAfter(createdAt)) throw new IllegalArgumentException("run requires a fixed future deadline");
        }
        @Override public JsonNode frozenDefinition() { return frozenDefinition.deepCopy(); }
    }
    public record RunCase(Long runCaseId, Scope scope, Long runId, int caseOrder, Long revisionId,
            CaseState state, int attempt, String leaseToken, Instant leaseUntil, Instant nextRunAt,
            Long reusedFromRunCaseId, String outputFileCode, String outputDigest, String diffFileCode,
            long outputBytes, String diffDigest, String errorCode) {
        public RunCase {
            id(runCaseId); Objects.requireNonNull(scope); id(runId); id(revisionId); Objects.requireNonNull(state);
            if (caseOrder < 0 || caseOrder > 99 || attempt < 0 || outputBytes < 0 || outputBytes > MAXIMUM_RUN_BYTES)
                throw new IllegalArgumentException("invalid debug case bounds");
            if (state == CaseState.RUNNING && (leaseToken == null || leaseUntil == null))
                throw new IllegalArgumentException("running case requires lease");
            if ((state == CaseState.WAITING_RESOURCE || state == CaseState.WAITING_NODES) && nextRunAt == null)
                throw new IllegalArgumentException("waiting case requires schedule");
            if (state == CaseState.PASS || state == CaseState.FAIL) {
                text(outputFileCode); digest(outputDigest); text(diffFileCode); digest(diffDigest);
            }
            if (state == CaseState.ERROR) text(errorCode);
        }
    }
    public record Lease(RunCase runCase, long generation) {
        public Lease { if (runCase.state() != CaseState.RUNNING) throw new IllegalArgumentException("active case required"); }
        public int attempt() { return runCase.attempt(); }
    }
    /** A row in the fixed dependency closure, not an authority to read it. */
    public record Dependency(Long sourceRequestId, Long groupId, String rootCode, DependencyKind kind,
            Long dependencyId, String digest, String fileCode, Integer pageIndex) {
        public Dependency {
            id(sourceRequestId); if (groupId != null) id(groupId); Objects.requireNonNull(kind); id(dependencyId);
            FileParseDebugRecords.digest(digest);
            if (rootCode != null && !rootCode.matches("[A-Za-z0-9_.:-]{1,160}")) throw new IllegalArgumentException("invalid root");
            if (pageIndex != null && pageIndex < 0) throw new IllegalArgumentException("invalid page");
        }
    }
    public static void digest(String value) {
        if (value == null || !value.matches("[a-f0-9]{64}")) throw new IllegalArgumentException("canonical SHA256 required");
    }
    private static JsonNode object(JsonNode value) {
        if (value == null || !value.isObject()) throw new IllegalArgumentException("object snapshot required");
        io.saasforge.fileparsing.core.quality.QualityJsonBounds.requireBounded(value, 64, 100_000, (int) MAXIMUM_OUTPUT_BYTES);
        return value.deepCopy();
    }
    private static void id(Long value) { if (value == null || value < 1) throw new IllegalArgumentException("positive identity required"); }
    private static void text(String value) { if (value == null || value.isBlank() || value.length() > 200) throw new IllegalArgumentException("bounded text required"); }
}
