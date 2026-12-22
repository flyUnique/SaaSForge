package io.saasforge.fileparsing.core.toolflow.runtime;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.workspace.FileParseWorkspaceActorValidator;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.Objects;

/** Typed technical snapshots. Lifecycle changes are owned by fenced application services/repositories. */
public final class FileParseFlowRuntimeRecords {
    private FileParseFlowRuntimeRecords() { }
    public enum DefinitionKind { PUBLISHED_PROFILE, DEBUG_SNAPSHOT }
    public enum AttemptOutcome { RUNNING, SUCCEEDED, KNOWN_FAILED, UNKNOWN, CANCELLED_BEFORE_DISPATCH }
    public enum NativeUse { DISPATCH, REUSE }
    public enum DecisionType { SWITCH, FOREACH_MANIFEST, FALLBACK_PREFIX, FALLBACK_ACCEPTANCE, QUALITY_REJECTED,
        CONTENT_FAILURE, REUSE, EXECUTION_WINDOW, EXPRESSION_EVAL, STRATEGY_CANDIDATE, JOIN, BRANCH_ACTIVATION,
        NATIVE_PREPARATION, NATIVE_CONFIRMATION }
    public enum SourceKind { ARTIFACT, INPUT_ITEM, GROUP, DEBUG_SOURCE, DEBUG_TECHNICAL_FILE }

    public record Payload(JsonNode json, int maximumBytes) {
        public Payload {
            if (maximumBytes < 1 || maximumBytes > 20971520) throw new IllegalArgumentException("invalid technical payload budget");
            json = FileParseFlowContracts.json(json, maximumBytes);
        }
        @Override public JsonNode json() { return json.deepCopy(); }
        /** Copies only the selected immutable subtree, avoiding a full manifest copy for every page. */
        public JsonNode select(String pointer) { return json.at(Objects.requireNonNull(pointer)).deepCopy(); }
    }
    public record Requester(String actorType, Long actorId, String executionReference) {
        public Requester { FileParseWorkspaceActorValidator.requireTrustedActor(actorType, actorId, executionReference); }
    }
    public record Budget(long dynamicNodes, long persistedBytes, long expressionEvaluations) {
        public Budget {
            if (dynamicNodes < 0 || dynamicNodes > 50000 || persistedBytes < 0 || persistedBytes > 67108864
                    || expressionEvaluations < 0 || expressionEvaluations > 100000) throw new IllegalArgumentException("flow cumulative budget exceeded");
        }
        public Budget plus(Budget delta) {
            return new Budget(Math.addExact(dynamicNodes, delta.dynamicNodes), Math.addExact(persistedBytes, delta.persistedBytes),
                    Math.addExact(expressionEvaluations, delta.expressionEvaluations));
        }
    }
    public record DefinitionReference(DefinitionKind kind, Long profileVersionId, String debugSnapshotRef, String debugSnapshotDigest) {
        public DefinitionReference {
            Objects.requireNonNull(kind);
            if (kind == DefinitionKind.PUBLISHED_PROFILE) {
                profileVersionId = FileParseFlowContracts.positiveId(profileVersionId);
                if (debugSnapshotRef != null || debugSnapshotDigest != null) throw new IllegalArgumentException("published definition cannot impersonate a debug snapshot");
            } else {
                if (profileVersionId != null) throw new IllegalArgumentException("debug draft cannot fabricate a published version ID");
                debugSnapshotRef = FileParseFlowContracts.text(debugSnapshotRef, "debug definition reference");
                debugSnapshotDigest = FileParseFlowContracts.digest(debugSnapshotDigest);
            }
        }
    }
    public record NativeReference(String kind, Long id, NativeUse use, String slot, String targetBindingDigest) {
        public NativeReference {
            kind = machineCode(kind); id = FileParseFlowContracts.positiveId(id); Objects.requireNonNull(use);
            slot = FileParseFlowContracts.text(slot, "native call slot"); targetBindingDigest = FileParseFlowContracts.digest(targetBindingDigest);
        }
    }

    public record FlowRunSnapshot(Long id, FileParseFlowOwner owner, DefinitionReference definition, String planDigest,
            String inputDigest, Payload planSnapshot, Payload inputPayload, FileParseFlowState state, long generation,
            long ownerGeneration, Long parentJobId, Long activeReceiptId, int executionWindowNo, Instant deadline,
            Budget budget, Requester requester, String executionRef, Instant createdAt, Instant updatedAt, long versionNo,
            String resultDigest, String safeErrorCode, String waitReason) {
        public FlowRunSnapshot {
            id = FileParseFlowContracts.positiveId(id); Objects.requireNonNull(owner); Objects.requireNonNull(definition);
            planDigest = FileParseFlowContracts.digest(planDigest); inputDigest = FileParseFlowContracts.digest(inputDigest);
            Objects.requireNonNull(planSnapshot); Objects.requireNonNull(inputPayload); Objects.requireNonNull(state); Objects.requireNonNull(budget);
            Objects.requireNonNull(requester); parentJobId = FileParseFlowContracts.positiveId(parentJobId);
            executionRef = FileParseFlowContracts.text(executionRef, "flow execution origin");
            Objects.requireNonNull(createdAt); Objects.requireNonNull(updatedAt); Objects.requireNonNull(deadline);
            if (generation < 1 || ownerGeneration < 0 || executionWindowNo < 1 || versionNo < 0 || !deadline.isAfter(createdAt)) throw new IllegalArgumentException("invalid flow coordination window");
            if (owner.kind() == FileParseFlowOwner.Kind.DEBUG_CASE) {
                if (activeReceiptId != null || !requester.actorType().equals("SYS_USER")) throw new IllegalArgumentException("debug owner has no production receipt or fabricated requester");
            } else {
                activeReceiptId = FileParseFlowContracts.positiveId(activeReceiptId);
                if (definition.kind() != DefinitionKind.PUBLISHED_PROFILE) throw new IllegalArgumentException("production flow requires a published Profile");
            }
            if (resultDigest != null) resultDigest = FileParseFlowContracts.digest(resultDigest);
            if (state == FileParseFlowState.SUCCEEDED && resultDigest == null) throw new IllegalArgumentException("successful flow requires an accepted result digest");
            if (safeErrorCode != null) safeErrorCode = machineCode(safeErrorCode);
        }
    }

    public record NodeSnapshot(Long id, FileParseFlowScope scope, Long flowRunId, String nodePath, String instanceKey,
            Long parentNodeId, String itemKey, Integer itemOrder, FileParseFlowNodeDefinition.Kind kind, FileParseFlowNodeState state,
            int currentAttempt, int activationNo, Long currentJobId, Long acceptedAttemptId, Long reuseDecisionId,
            String resultDigest, Instant nextRunAt, String errorType, String errorCode, String executionRef,
            Instant createdAt, Instant updatedAt, long versionNo) {
        public NodeSnapshot {
            id = FileParseFlowContracts.positiveId(id); Objects.requireNonNull(scope); flowRunId = FileParseFlowContracts.positiveId(flowRunId);
            nodePath = FileParseFlowContracts.text(nodePath, "node path"); instanceKey = FileParseFlowContracts.digest(instanceKey);
            if (nodePath.length() > 4096 || parentNodeId != null && parentNodeId.equals(id)) throw new IllegalArgumentException("invalid node path or parent");
            optionalId(parentNodeId); optionalId(currentJobId); optionalId(acceptedAttemptId); optionalId(reuseDecisionId);
            Objects.requireNonNull(kind); Objects.requireNonNull(state); Objects.requireNonNull(createdAt); Objects.requireNonNull(updatedAt);
            if ((itemKey == null) != (itemOrder == null) || itemOrder != null && itemOrder < 0 || currentAttempt < 0 || currentAttempt > 3
                    || activationNo < 0 || versionNo < 0) throw new IllegalArgumentException("invalid node technical counters");
            if (resultDigest != null) resultDigest = FileParseFlowContracts.digest(resultDigest);
            executionRef = FileParseFlowContracts.text(executionRef, "node execution origin");
            if ((state == FileParseFlowNodeState.WAITING_RESOURCE || state == FileParseFlowNodeState.WAITING_RETRY) && nextRunAt == null)
                throw new IllegalArgumentException("waiting node requires a durable next-run time");
            if (state == FileParseFlowNodeState.SUCCEEDED && (resultDigest == null || kind == FileParseFlowNodeDefinition.Kind.TOOL && acceptedAttemptId == null))
                throw new IllegalArgumentException("successful node requires accepted facts");
        }
    }

    public record AttemptSnapshot(Long id, FileParseFlowScope scope, Long flowRunId, Long nodeId, int attemptNo,
            FileParseFlowOwner.Kind ownerKind, Long ownerId, long ownerGeneration, long flowGeneration, Long parentJobId,
            Long jobId, int jobAttempt, Long stageReceiptId, Long rootSupervisionGeneration, Integer rootSupervisionAttempt,
            int executionWindowNo, String leaseToken, Instant leaseUntil, Instant deadline, String inputDigest, String toolDigest,
            AttemptOutcome outcome, NativeReference nativeReference, Payload outputPayload, String outputRef, String outputDigest,
            String errorType, String errorCode, Long reusedFromAttemptId, String executionRef, Instant startedAt, Instant completedAt) {
        public AttemptSnapshot {
            id = FileParseFlowContracts.positiveId(id); Objects.requireNonNull(scope); flowRunId = FileParseFlowContracts.positiveId(flowRunId);
            nodeId = FileParseFlowContracts.positiveId(nodeId); ownerId = FileParseFlowContracts.positiveId(ownerId);
            parentJobId = FileParseFlowContracts.positiveId(parentJobId); jobId = FileParseFlowContracts.positiveId(jobId);
            Objects.requireNonNull(ownerKind); Objects.requireNonNull(outcome); Objects.requireNonNull(startedAt); Objects.requireNonNull(leaseUntil); Objects.requireNonNull(deadline);
            leaseToken = FileParseFlowContracts.text(leaseToken, "node lease token"); inputDigest = FileParseFlowContracts.digest(inputDigest); toolDigest = FileParseFlowContracts.digest(toolDigest);
            executionRef = FileParseFlowContracts.text(executionRef, "attempt execution origin"); optionalId(reusedFromAttemptId);
            if (attemptNo < 1 || attemptNo > 3 || ownerGeneration < 0 || flowGeneration < 1 || jobAttempt < 1 || executionWindowNo < 1
                    || leaseUntil.isAfter(deadline) || !leaseUntil.isAfter(startedAt) || id.equals(reusedFromAttemptId)) throw new IllegalArgumentException("invalid actual attempt fence");
            if (ownerKind == FileParseFlowOwner.Kind.DEBUG_CASE) {
                if (stageReceiptId != null || rootSupervisionGeneration != null || rootSupervisionAttempt != null) throw new IllegalArgumentException("debug attempt cannot own a production receipt");
            } else {
                stageReceiptId = FileParseFlowContracts.positiveId(stageReceiptId);
                if (ownerKind == FileParseFlowOwner.Kind.PRODUCTION_UNIT && (rootSupervisionGeneration == null || rootSupervisionGeneration < 0
                        || rootSupervisionAttempt == null || rootSupervisionAttempt < 1)) throw new IllegalArgumentException("unit attempt requires its actual supervision");
                if (ownerKind == FileParseFlowOwner.Kind.PRODUCTION_STAGE && (rootSupervisionGeneration != null || rootSupervisionAttempt != null)) throw new IllegalArgumentException("stage attempt has no unit supervision");
            }
            if ((outcome == AttemptOutcome.RUNNING) != (completedAt == null) || completedAt != null && completedAt.isBefore(startedAt)) throw new IllegalArgumentException("invalid attempt completion fact");
            if (outputDigest != null) outputDigest = FileParseFlowContracts.digest(outputDigest);
            if (errorCode != null) errorCode = machineCode(errorCode);
            if (outcome == AttemptOutcome.SUCCEEDED && (outputDigest == null || outputPayload == null && outputRef == null)) throw new IllegalArgumentException("success requires a real result");
            if (outcome == AttemptOutcome.UNKNOWN && (nativeReference == null || !"UNKNOWN".equals(errorType) || errorCode == null)) throw new IllegalArgumentException("unknown effect requires its native identity");
            if (outcome == AttemptOutcome.KNOWN_FAILED && (errorType == null || "UNKNOWN".equals(errorType) || errorCode == null)) throw new IllegalArgumentException("known failure requires typed evidence");
            if (outcome == AttemptOutcome.CANCELLED_BEFORE_DISPATCH && nativeReference != null) throw new IllegalArgumentException("dispatched calls cannot be cancelled-before-dispatch");
        }
    }

    public record DecisionSnapshot(Long id, FileParseFlowScope scope, Long flowRunId, Long nodeId, Long attemptId,
            long flowGeneration, DecisionType type, String slot, String selectedCode, String inputDigest, String ruleDigest,
            String evidenceDigest, Payload evidence, Long originalAttemptId, Long reuseSourceDecisionId,
            String recognitionPathDigest, Instant occurredAt, String executionRef) {
        public DecisionSnapshot {
            id = FileParseFlowContracts.positiveId(id); Objects.requireNonNull(scope); flowRunId = FileParseFlowContracts.positiveId(flowRunId);
            nodeId = FileParseFlowContracts.positiveId(nodeId); optionalId(attemptId); optionalId(originalAttemptId); optionalId(reuseSourceDecisionId);
            Objects.requireNonNull(type); slot = FileParseFlowContracts.text(slot, "decision slot");
            if (flowGeneration < 1 || slot.length() > 1024) throw new IllegalArgumentException("invalid decision identity");
            inputDigest = FileParseFlowContracts.digest(inputDigest); ruleDigest = FileParseFlowContracts.digest(ruleDigest); evidenceDigest = FileParseFlowContracts.digest(evidenceDigest);
            Objects.requireNonNull(evidence); Objects.requireNonNull(occurredAt); executionRef = FileParseFlowContracts.text(executionRef, "decision execution origin");
            if (recognitionPathDigest != null) recognitionPathDigest = FileParseFlowContracts.digest(recognitionPathDigest);
        }
    }
    public record ManifestItem(Long id, FileParseFlowScope scope, Long flowRunId, Long foreachNodeId, String itemKey,
            int stableOrder, SourceKind sourceKind, Long sourceId, String sourceDigest, String collectionDigest,
            Payload inputPayload, Instant frozenAt, String executionRef) {
        public ManifestItem {
            id = FileParseFlowContracts.positiveId(id); Objects.requireNonNull(scope); flowRunId = FileParseFlowContracts.positiveId(flowRunId);
            foreachNodeId = FileParseFlowContracts.positiveId(foreachNodeId); itemKey = FileParseFlowContracts.text(itemKey, "manifest item key");
            Objects.requireNonNull(sourceKind); sourceId = FileParseFlowContracts.positiveId(sourceId);
            sourceDigest = FileParseFlowContracts.digest(sourceDigest); collectionDigest = FileParseFlowContracts.digest(collectionDigest);
            Objects.requireNonNull(frozenAt); executionRef = FileParseFlowContracts.text(executionRef, "manifest execution origin");
            if (stableOrder < 0 || stableOrder > 9999 || itemKey.length() > 256) throw new IllegalArgumentException("invalid manifest order or identity");
        }
    }
    public record DependencySnapshot(Long id, FileParseFlowScope scope, Long flowRunId, Long attemptId,
            String referenceKind, Long referenceId, String referenceRole, String contentDigest, Instant boundAt, String executionRef) {
        public DependencySnapshot {
            id = FileParseFlowContracts.positiveId(id); Objects.requireNonNull(scope); flowRunId = FileParseFlowContracts.positiveId(flowRunId);
            attemptId = FileParseFlowContracts.positiveId(attemptId); referenceKind = machineCode(referenceKind); referenceId = FileParseFlowContracts.positiveId(referenceId);
            referenceRole = machineCode(referenceRole); contentDigest = FileParseFlowContracts.digest(contentDigest);
            Objects.requireNonNull(boundAt); executionRef = FileParseFlowContracts.text(executionRef, "dependency binding origin");
        }
    }
    /** Native publishers provide these observations; arbitrary Tool JSON cannot grant quality authority. */
    public record QualityEvidence(int fieldCount, int textLength, java.math.BigDecimal confidence, boolean hardBlocked) {
        public QualityEvidence {
            if(fieldCount<0 || textLength<0 || confidence!=null && (confidence.signum()<0 || confidence.compareTo(java.math.BigDecimal.ONE)>0))
                throw new IllegalArgumentException("invalid observed quality facts");
        }
    }
    /** Complete failure categories across nested controls; no prior rejection may disappear at a parent boundary. */
    public record FailureSummary(boolean qualityRejected, java.util.Set<io.saasforge.fileparsing.core.quality.FileParseContentFailureReason> contentReasons,
            java.util.Set<io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.FailureKind> kinds) {
        public FailureSummary { contentReasons=FileParseFlowContracts.orderedEnums(contentReasons);kinds=FileParseFlowContracts.orderedEnums(kinds); }
        public static FailureSummary of(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure failure,boolean qualityRejected) {
            return new FailureSummary(qualityRejected,failure==null?java.util.Set.of():failure.contentReasons(),failure==null?java.util.Set.of():java.util.Set.of(failure.kind()));
        }
        public FailureSummary plus(FailureSummary other) {
            var reasons=new java.util.HashSet<>(contentReasons);reasons.addAll(other.contentReasons);
            var categories=new java.util.HashSet<>(kinds);categories.addAll(other.kinds);
            return new FailureSummary(qualityRejected || other.qualityRejected,reasons,categories);
        }
    }
    public record NodeFact(NodeSnapshot node, Payload output, io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.Failure failure,
            QualityEvidence quality, Long terminalAttemptId, boolean qualityRejected, FailureSummary aggregateFailure) {
        public FailureSummary failureSummary() {
            return aggregateFailure!=null?aggregateFailure:FailureSummary.of(failure,qualityRejected);
        }
        public NodeFact {
            Objects.requireNonNull(node);optionalId(terminalAttemptId);
            if(node.state()==FileParseFlowNodeState.SUCCEEDED && (output==null || !io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(output.json()).equals(node.resultDigest())))
                throw new IllegalArgumentException("accepted node output does not match its digest");
            if(node.kind()==FileParseFlowNodeDefinition.Kind.TOOL && node.state().terminal() && node.state()!=FileParseFlowNodeState.CANCELLED && node.state()!=FileParseFlowNodeState.NOT_SELECTED && (node.state()==FileParseFlowNodeState.SUCCEEDED || node.currentAttempt()>0) && terminalAttemptId==null)
                throw new IllegalArgumentException("terminal Tool requires its actual attempt reference");
            if(qualityRejected && (node.kind()==FileParseFlowNodeDefinition.Kind.TOOL || failure!=null || node.state()!=FileParseFlowNodeState.FAILED))
                throw new IllegalArgumentException("quality rejection is a separate control fact");
        }
    }
    public record FlowRuntimeSnapshot(long versionNo, Instant now, java.util.Map<String,NodeFact> nodes,
            java.util.Map<String,java.util.List<ManifestItem>> manifests, java.util.Map<String,DecisionSnapshot> decisions,
            java.util.Map<String,io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult> evaluations,
            boolean emptyCollectionAllowed, boolean collectOutcomesAllowed, java.util.Set<String> unknownNodes) {
        public FlowRuntimeSnapshot {
            if(versionNo<0 || nodes.size()>50000 || evaluations.size()>100000) throw new IllegalArgumentException("runtime snapshot exceeds flow bounds");
            Objects.requireNonNull(now);nodes=java.util.Map.copyOf(nodes);decisions=java.util.Map.copyOf(decisions);evaluations=java.util.Map.copyOf(evaluations);
            var frozen=new java.util.LinkedHashMap<String,java.util.List<ManifestItem>>();
            manifests.forEach((key,value) -> frozen.put(key,java.util.List.copyOf(value)));manifests=java.util.Map.copyOf(frozen);unknownNodes=java.util.Set.copyOf(unknownNodes);
        }
    }
    private static void optionalId(Long value) { if (value != null) FileParseFlowContracts.positiveId(value); }
    private static String machineCode(String value) {
        if (value == null || !value.matches("[A-Z][A-Z0-9_]{0,127}")) throw new IllegalArgumentException("stable technical code required");
        return value;
    }
}
