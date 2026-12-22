package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import tools.jackson.databind.ObjectMapper;

final class FileParseFlowEntityConverter {
    private final ObjectMapper json;
    FileParseFlowEntityConverter(ObjectMapper json) { this.json=json; }
    private FileParseFlowRuntimeRecords.Payload payload(String value) { return value==null?null:new FileParseFlowRuntimeRecords.Payload(json.readTree(value),262144); }
    FileParseFlowOwner owner(FileParseFlowRunEntity v) {
        var scope=new FileParseFlowScope(v.tenantId,v.sourceAppId);var stage=FileParseStageCode.valueOf(v.owningStageCode);
        return switch(FileParseFlowOwner.Kind.valueOf(v.ownerKind)) {
            case PRODUCTION_STAGE -> new FileParseFlowOwner.StageOwner(scope,v.productionRequestId,stage,v.projectionGroupId);
            case PRODUCTION_UNIT -> new FileParseFlowOwner.UnitOwner(scope,v.productionRequestId,v.unitId,v.originalRootUnitId,
                    FileParseFlowOwner.Purpose.valueOf(v.purpose),v.repairRoundCode,v.repairSourceDigest,stage);
            case DEBUG_CASE -> new FileParseFlowOwner.DebugOwner(scope,v.debugRunId,v.runCaseId,FileParseFlowOwner.Side.valueOf(v.debugSide),v.debugRootCode,
                    stage,FileParseFlowOwner.Purpose.valueOf(v.purpose),v.repairRoundCode,v.debugSidePlanDigest,v.repairSourceDigest);
        };
    }
    FileParseFlowRuntimeRecords.FlowRunSnapshot run(FileParseFlowRunEntity v) {
        return new FileParseFlowRuntimeRecords.FlowRunSnapshot(v.id,owner(v),
                new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.valueOf(v.definitionKind),v.profileVersionId,v.debugSnapshotRef,v.debugSnapshotDigest),
                v.planDigest,v.inputDigest,payload(v.planSnapshot),new FileParseFlowRuntimeRecords.Payload(json.readTree(v.inputPayload),20971520),FileParseFlowState.valueOf(v.state),v.generation,v.ownerGeneration,
                v.parentJobId,v.activeReceiptId,v.executionWindowNo,v.deadline,new FileParseFlowRuntimeRecords.Budget(v.dynamicNodeCount,v.persistedBytes,v.expressionEvaluationCount),
                new FileParseFlowRuntimeRecords.Requester(v.requestedByType,v.requestedById,v.requestedByRef),v.executionRef,v.createdAt,v.updatedAt,v.versionNo,v.resultDigest,v.safeErrorCode,v.waitReason);
    }
    FileParseFlowRuntimeRecords.NodeSnapshot node(FileParseFlowNodeEntity v) {
        return new FileParseFlowRuntimeRecords.NodeSnapshot(v.id,new FileParseFlowScope(v.tenantId,v.sourceAppId),v.flowRunId,v.nodePath,v.instanceKey,v.parentNodeId,v.itemKey,v.itemOrder,
                FileParseFlowNodeDefinition.Kind.valueOf(v.kind),FileParseFlowNodeState.valueOf(v.state),v.currentAttempt,v.activationNo,v.currentJobId,v.acceptedAttemptId,v.reuseDecisionId,v.resultDigest,v.nextRunAt,
                v.errorType,v.errorCode,v.executionRef,v.createdAt,v.updatedAt,v.versionNo);
    }
    FileParseFlowRuntimeRecords.AttemptSnapshot attempt(FileParseFlowAttemptEntity v) {
        var nativeRef=v.nativeRefId==null?null:new FileParseFlowRuntimeRecords.NativeReference(v.nativeRefKind,v.nativeRefId,FileParseFlowRuntimeRecords.NativeUse.valueOf(v.nativeUse),v.nativeSlot,v.targetBindingDigest);
        return new FileParseFlowRuntimeRecords.AttemptSnapshot(v.id,new FileParseFlowScope(v.tenantId,v.sourceAppId),v.flowRunId,v.nodeId,v.attemptNo,
                FileParseFlowOwner.Kind.valueOf(v.ownerKind),v.ownerId,v.ownerGeneration,v.flowGeneration,v.parentJobId,v.jobId,v.jobAttempt,v.stageReceiptId,v.rootSupervisionGeneration,v.rootSupervisionAttempt,
                v.executionWindowNo,v.leaseToken,v.leaseUntil,v.deadline,v.inputDigest,v.toolDigest,FileParseFlowRuntimeRecords.AttemptOutcome.valueOf(v.outcome),nativeRef,payload(v.outputPayload),v.outputRef,v.outputDigest,
                v.errorType,v.errorCode,v.reusedFromAttemptId,v.executionRef,v.startedAt,v.completedAt);
    }
    FileParseFlowRuntimeRecords.DecisionSnapshot decision(FileParseFlowDecisionEntity v) {
        return new FileParseFlowRuntimeRecords.DecisionSnapshot(v.id,new FileParseFlowScope(v.tenantId,v.sourceAppId),v.flowRunId,v.nodeId,v.attemptId,v.flowGeneration,
                FileParseFlowRuntimeRecords.DecisionType.valueOf(v.decisionType),v.decisionSlot,v.selectedCode,v.inputDigest,v.ruleDigest,v.evidenceDigest,payload(v.evidence),v.originalAttemptId,v.reuseSourceDecisionId,v.recognitionPathDigest,v.occurredAt,v.executionRef);
    }
    FileParseFlowRuntimeRecords.ManifestItem item(FileParseFlowItemEntity v) {
        return new FileParseFlowRuntimeRecords.ManifestItem(v.id,new FileParseFlowScope(v.tenantId,v.sourceAppId),v.flowRunId,v.foreachNodeId,v.itemKey,v.stableOrder,
                FileParseFlowRuntimeRecords.SourceKind.valueOf(v.sourceKind),v.sourceId,v.sourceDigest,v.collectionDigest,payload(v.inputPayload),v.frozenAt,v.executionRef);
    }
    FileParseFlowRuntimeRecords.DependencySnapshot dependency(FileParseFlowDependencyEntity v) {
        return new FileParseFlowRuntimeRecords.DependencySnapshot(v.id,new FileParseFlowScope(v.tenantId,v.sourceAppId),v.flowRunId,v.attemptId,v.referenceKind,v.referenceId,v.referenceRole,v.contentDigest,v.boundAt,v.executionRef);
    }
}
