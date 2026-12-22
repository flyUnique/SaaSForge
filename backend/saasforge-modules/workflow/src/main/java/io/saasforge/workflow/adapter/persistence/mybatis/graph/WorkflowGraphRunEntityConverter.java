package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalPolicy;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTaskStatus;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowIterationPath;
import io.saasforge.workflow.core.runtime.WorkflowJoinArrival;
import io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowRunEvent;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class WorkflowGraphRunEntityConverter {

    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> STRING_LIST_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public WorkflowGraphRunEntityConverter(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public WorkflowNodeRunEntity toNodeRunEntity(WorkflowNodeRun nodeRun) {
        Objects.requireNonNull(nodeRun, "nodeRun must not be null");
        WorkflowNodeRunEntity entity = new WorkflowNodeRunEntity();
        entity.setId(nodeRun.id());
        entity.setTenantId(nodeRun.tenantId());
        entity.setWorkflowInstanceId(nodeRun.workflowInstanceId());
        entity.setNodeKey(nodeRun.nodeKey());
        entity.setNodeType(nodeRun.nodeType().name());
        entity.setActivationKey(nodeRun.activationKey());
        entity.setIterationNo(nodeRun.iterationNo());
        entity.setIterationPath(nodeRun.iterationPath());
        entity.setBranchGroupKey(nodeRun.branchGroupKey());
        entity.setJoinEpoch(nodeRun.joinEpoch());
        entity.setStatus(nodeRun.status().name());
        entity.setInputRefsPayload(writeJson(nodeRun.inputRefs()));
        entity.setOutputRefsPayload(writeJson(nodeRun.outputRefs()));
        entity.setSelectedPortsPayload(writeJson(nodeRun.selectedPorts()));
        entity.setErrorPayload(writeJson(nodeRun.error()));
        entity.setDraftPayload(writeJson(nodeRun.draftPayload()));
        entity.setDraftClientRevision(nodeRun.draftClientRevision());
        entity.setDraftSavedByType(nodeRun.draftSavedByType());
        entity.setDraftSavedById(nodeRun.draftSavedById());
        entity.setDraftSavedAt(nodeRun.draftSavedAt());
        entity.setDeadlineAt(nodeRun.deadlineAt());
        entity.setReadyAt(nodeRun.readyAt());
        entity.setStartedAt(nodeRun.startedAt());
        entity.setCompletedAt(nodeRun.completedAt());
        entity.setCreatedAt(nodeRun.createdAt());
        entity.setUpdatedAt(nodeRun.updatedAt());
        entity.setVersionNo(nodeRun.versionNo());
        return entity;
    }

    public WorkflowNodeRun toNodeRun(WorkflowNodeRunEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowNodeRun(
                entity.getId(),
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getNodeKey(),
                WorkflowNodeType.valueOf(entity.getNodeType()),
                entity.getActivationKey(),
                entity.getIterationNo(),
                Objects.requireNonNull(entity.getIterationPath(), "Persisted iterationPath must not be null"),
                entity.getBranchGroupKey(),
                entity.getJoinEpoch(),
                WorkflowNodeRunStatus.valueOf(entity.getStatus()),
                readJson(entity.getInputRefsPayload(), MAP_TYPE, Map.of()),
                readJson(entity.getOutputRefsPayload(), MAP_TYPE, Map.of()),
                readJson(entity.getSelectedPortsPayload(), STRING_LIST_TYPE, List.of()),
                readJson(entity.getErrorPayload(), MAP_TYPE, Map.of()),
                readJson(entity.getDraftPayload(), MAP_TYPE, Map.of()),
                entity.getDraftClientRevision(),
                entity.getDraftSavedByType(),
                entity.getDraftSavedById(),
                entity.getDraftSavedAt(),
                entity.getDeadlineAt(),
                entity.getReadyAt(),
                entity.getStartedAt(),
                entity.getCompletedAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo()
        );
    }

    public WorkflowNodeAttemptEntity toAttemptEntity(WorkflowNodeAttempt attempt) {
        Objects.requireNonNull(attempt, "attempt must not be null");
        WorkflowNodeAttemptEntity entity = new WorkflowNodeAttemptEntity();
        entity.setId(attempt.id());
        entity.setTenantId(attempt.tenantId());
        entity.setWorkflowInstanceId(attempt.workflowInstanceId());
        entity.setNodeRunId(attempt.nodeRunId());
        entity.setAttemptNo(attempt.attemptNo());
        entity.setStatus(attempt.status().name());
        entity.setExecutorType(attempt.executorType());
        entity.setExecutorRef(attempt.executorRef());
        entity.setInputDigest(attempt.inputDigest());
        entity.setIdempotencyKey(attempt.idempotencyKey());
        entity.setDeliveryKey(attempt.deliveryKey());
        entity.setAsyncJobId(attempt.asyncJobId());
        entity.setFencingToken(attempt.fencingToken());
        entity.setLeaseUntil(attempt.leaseUntil());
        entity.setStartedAt(attempt.startedAt());
        entity.setCompletedAt(attempt.completedAt());
        entity.setReceiptPayload(writeJson(attempt.receipt()));
        entity.setResultPayload(writeJson(attempt.result()));
        entity.setUsagePayload(writeJson(attempt.usage()));
        entity.setErrorPayload(writeJson(attempt.error()));
        entity.setCreatedAt(attempt.createdAt());
        entity.setUpdatedAt(attempt.updatedAt());
        entity.setVersionNo(attempt.versionNo());
        return entity;
    }

    public WorkflowNodeAttempt toAttempt(WorkflowNodeAttemptEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowNodeAttempt(
                entity.getId(),
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getNodeRunId(),
                entity.getAttemptNo(),
                WorkflowNodeAttemptStatus.valueOf(entity.getStatus()),
                entity.getExecutorType(),
                entity.getExecutorRef(),
                entity.getInputDigest(),
                entity.getIdempotencyKey(),
                entity.getDeliveryKey(),
                entity.getAsyncJobId(),
                entity.getFencingToken(),
                entity.getLeaseUntil(),
                entity.getStartedAt(),
                entity.getCompletedAt(),
                readJson(entity.getReceiptPayload(), MAP_TYPE, Map.of()),
                readJson(entity.getResultPayload(), MAP_TYPE, Map.of()),
                readJson(entity.getUsagePayload(), MAP_TYPE, Map.of()),
                readJson(entity.getErrorPayload(), MAP_TYPE, Map.of()),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo()
        );
    }

    public WorkflowTokenEntity toTokenEntity(WorkflowToken token) {
        Objects.requireNonNull(token, "token must not be null");
        WorkflowTokenEntity entity = new WorkflowTokenEntity();
        entity.setId(token.id());
        entity.setTenantId(token.tenantId());
        entity.setWorkflowInstanceId(token.workflowInstanceId());
        entity.setTokenKey(token.tokenKey());
        entity.setSourceNodeRunId(token.sourceNodeRunId());
        entity.setSourceNodeKey(token.sourceNodeKey());
        entity.setSourcePort(token.sourcePort());
        entity.setTargetNodeKey(token.targetNodeKey());
        entity.setBranchGroupKey(token.branchGroupKey());
        entity.setJoinEpoch(token.joinEpoch());
        entity.setIterationNo(token.iterationNo());
        entity.setIterationPath(token.iterationPath());
        entity.setStatus(token.status());
        entity.setPayloadRefs(writeJson(token.payloadRefs()));
        entity.setCreatedAt(token.createdAt());
        entity.setConsumedAt(token.consumedAt());
        return entity;
    }

    public WorkflowToken toToken(WorkflowTokenEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowToken(
                entity.getId(),
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getTokenKey(),
                entity.getSourceNodeRunId(),
                entity.getSourceNodeKey(),
                entity.getSourcePort(),
                entity.getTargetNodeKey(),
                entity.getBranchGroupKey(),
                entity.getJoinEpoch(),
                entity.getIterationNo(),
                Objects.requireNonNull(entity.getIterationPath(), "Persisted iterationPath must not be null"),
                entity.getStatus(),
                readJson(entity.getPayloadRefs(), MAP_TYPE, Map.of()),
                entity.getCreatedAt(),
                entity.getConsumedAt()
        );
    }

    public WorkflowJoinArrivalEntity toJoinArrivalEntity(WorkflowJoinArrival arrival) {
        Objects.requireNonNull(arrival, "arrival must not be null");
        WorkflowJoinArrivalEntity entity = new WorkflowJoinArrivalEntity();
        entity.setId(arrival.id());
        entity.setTenantId(arrival.tenantId());
        entity.setWorkflowInstanceId(arrival.workflowInstanceId());
        entity.setJoinNodeKey(arrival.joinNodeKey());
        entity.setJoinActivationKey(arrival.joinActivationKey());
        entity.setEdgeKey(arrival.edgeKey());
        entity.setSourceNodeRunId(arrival.sourceNodeRunId());
        entity.setSourceNodeKey(arrival.sourceNodeKey());
        entity.setSourcePort(arrival.sourcePort());
        entity.setTokenKey(arrival.tokenKey());
        entity.setPayloadRefs(writeJson(arrival.payloadRefs()));
        entity.setArrivedAt(arrival.arrivedAt());
        return entity;
    }

    public WorkflowJoinArrival toJoinArrival(WorkflowJoinArrivalEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowJoinArrival(
                entity.getId(),
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getJoinNodeKey(),
                entity.getJoinActivationKey(),
                entity.getEdgeKey(),
                entity.getSourceNodeRunId(),
                entity.getSourceNodeKey(),
                entity.getSourcePort(),
                entity.getTokenKey(),
                readJson(entity.getPayloadRefs(), MAP_TYPE, Map.of()),
                entity.getArrivedAt()
        );
    }

    public WorkflowJoinSnapshotEntity toJoinSnapshotEntity(WorkflowJoinSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        WorkflowJoinSnapshotEntity entity = new WorkflowJoinSnapshotEntity();
        entity.setId(snapshot.id());
        entity.setTenantId(snapshot.tenantId());
        entity.setWorkflowInstanceId(snapshot.workflowInstanceId());
        entity.setJoinNodeKey(snapshot.joinNodeKey());
        entity.setJoinActivationKey(snapshot.joinActivationKey());
        entity.setJoinMode(snapshot.joinMode());
        entity.setRequiredArrivals(snapshot.requiredArrivals());
        entity.setExpectedEdgeKeysPayload(writeJson(snapshot.expectedEdgeKeys()));
        entity.setFrozenAt(snapshot.frozenAt());
        return entity;
    }

    public WorkflowJoinSnapshot toJoinSnapshot(WorkflowJoinSnapshotEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowJoinSnapshot(
                entity.getId(),
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getJoinNodeKey(),
                entity.getJoinActivationKey(),
                entity.getJoinMode(),
                entity.getRequiredArrivals(),
                readJson(entity.getExpectedEdgeKeysPayload(), STRING_LIST_TYPE, List.of()),
                entity.getFrozenAt()
        );
    }

    public WorkflowBranchSnapshotEntity toBranchSnapshotEntity(WorkflowBranchSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot must not be null");
        WorkflowBranchSnapshotEntity entity = new WorkflowBranchSnapshotEntity();
        entity.setId(snapshot.id());
        entity.setTenantId(snapshot.tenantId());
        entity.setWorkflowInstanceId(snapshot.workflowInstanceId());
        entity.setBranchActivationKey(snapshot.branchActivationKey());
        entity.setSourceNodeRunId(snapshot.sourceNodeRunId());
        entity.setSourceNodeKey(snapshot.sourceNodeKey());
        entity.setSelectedEdgeKeysPayload(writeJson(snapshot.selectedEdgeKeys()));
        entity.setSelectedTargetNodeKeysPayload(writeJson(snapshot.selectedTargetNodeKeys()));
        entity.setCreatedAt(snapshot.createdAt());
        return entity;
    }

    public WorkflowBranchSnapshot toBranchSnapshot(WorkflowBranchSnapshotEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowBranchSnapshot(
                entity.getId(),
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getBranchActivationKey(),
                entity.getSourceNodeRunId(),
                entity.getSourceNodeKey(),
                readJson(entity.getSelectedEdgeKeysPayload(), STRING_LIST_TYPE, List.of()),
                readJson(entity.getSelectedTargetNodeKeysPayload(), STRING_LIST_TYPE, List.of()),
                entity.getCreatedAt()
        );
    }

    public WorkflowApprovalTaskEntity toApprovalTaskEntity(WorkflowApprovalTask task) {
        Objects.requireNonNull(task, "task must not be null");
        WorkflowApprovalTaskEntity entity = new WorkflowApprovalTaskEntity();
        entity.setId(task.id());
        entity.setTenantId(task.tenantId());
        entity.setWorkflowInstanceId(task.workflowInstanceId());
        entity.setNodeRunId(task.nodeRunId());
        entity.setAttemptId(task.attemptId());
        entity.setStatus(task.status().name());
        entity.setPolicyMode(task.policyMode().name());
        entity.setRequiredApprovals(task.requiredApprovals());
        entity.setCandidateKeysPayload(writeJson(task.candidateKeys()));
        entity.setPolicyPayload(writeJson(task.policy()));
        entity.setAssigneePolicyPayload(writeJson(task.assigneePolicy()));
        entity.setDecisionSchemaPayload(writeJson(task.decisionSchema()));
        entity.setDeadlineAt(task.deadlineAt());
        entity.setCreatedAt(task.createdAt());
        entity.setCompletedAt(task.completedAt());
        entity.setUpdatedAt(task.updatedAt());
        entity.setVersionNo(task.versionNo());
        return entity;
    }

    public WorkflowApprovalTask toApprovalTask(WorkflowApprovalTaskEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowApprovalTask(
                entity.getId(),
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getNodeRunId(),
                entity.getAttemptId(),
                WorkflowApprovalTaskStatus.valueOf(entity.getStatus()),
                WorkflowApprovalPolicy.Mode.valueOf(entity.getPolicyMode()),
                entity.getRequiredApprovals(),
                readJson(entity.getCandidateKeysPayload(), STRING_LIST_TYPE, List.of()),
                readJson(entity.getPolicyPayload(), MAP_TYPE, Map.of()),
                readJson(entity.getAssigneePolicyPayload(), MAP_TYPE, Map.of()),
                readJson(entity.getDecisionSchemaPayload(), MAP_TYPE, Map.of()),
                entity.getDeadlineAt(),
                entity.getCreatedAt(),
                entity.getCompletedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo()
        );
    }

    public WorkflowApprovalDecisionEntity toApprovalDecisionEntity(WorkflowApprovalDecision decision) {
        Objects.requireNonNull(decision, "decision must not be null");
        WorkflowApprovalDecisionEntity entity = new WorkflowApprovalDecisionEntity();
        entity.setId(decision.id());
        entity.setTenantId(decision.tenantId());
        entity.setWorkflowInstanceId(decision.workflowInstanceId());
        entity.setApprovalTaskId(decision.approvalTaskId());
        entity.setNodeRunId(decision.nodeRunId());
        entity.setAttemptId(decision.attemptId());
        entity.setDeciderType(decision.deciderType());
        entity.setDeciderId(decision.deciderId());
        entity.setDecision(decision.decision());
        entity.setOutputRefsPayload(writeJson(decision.outputRefs()));
        entity.setSelectedPortsPayload(writeJson(decision.selectedPorts()));
        entity.setDecidedAt(decision.decidedAt());
        entity.setCreatedAt(decision.createdAt());
        return entity;
    }

    public WorkflowApprovalDecision toApprovalDecision(WorkflowApprovalDecisionEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowApprovalDecision(
                entity.getId(),
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getApprovalTaskId(),
                entity.getNodeRunId(),
                entity.getAttemptId(),
                entity.getDeciderType(),
                entity.getDeciderId(),
                entity.getDecision(),
                readJson(entity.getOutputRefsPayload(), MAP_TYPE, Map.of()),
                readJson(entity.getSelectedPortsPayload(), STRING_LIST_TYPE, List.of()),
                entity.getDecidedAt(),
                entity.getCreatedAt()
        );
    }

    public WorkflowRunEventEntity toRunEventEntity(
            Long tenantId,
            Long instanceId,
            long sequence,
            String eventType,
            Map<String, Object> payload,
            Instant occurredAt
    ) {
        WorkflowRunEventEntity entity = new WorkflowRunEventEntity();
        entity.setTenantId(Objects.requireNonNull(tenantId, "tenantId must not be null"));
        entity.setWorkflowInstanceId(Objects.requireNonNull(instanceId, "instanceId must not be null"));
        entity.setSequence(sequence);
        entity.setEventType(requireText(eventType, "eventType"));
        entity.setEventPayload(writeJson(payload));
        entity.setOccurredAt(Objects.requireNonNull(occurredAt, "occurredAt must not be null"));
        return entity;
    }

    public WorkflowRunEvent toRunEvent(WorkflowRunEventEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowRunEvent(
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getSequence(),
                entity.getEventType(),
                readJson(entity.getEventPayload(), MAP_TYPE, Map.of()),
                entity.getOccurredAt()
        );
    }

    public WorkflowSignalInboxEntity toSignalInboxEntity(WorkflowSignalMessage message, Instant receivedAt) {
        Objects.requireNonNull(message, "message must not be null");
        WorkflowSignalInboxEntity entity = new WorkflowSignalInboxEntity();
        entity.setSourceAppId(message.sourceAppId());
        entity.setTenantId(message.tenantId());
        entity.setSignalType(message.signalType());
        entity.setCorrelationKey(message.correlationKey());
        entity.setMessageId(message.messageId());
        entity.setPayload(writeJson(message.payload()));
        entity.setOccurredAt(message.occurredAt());
        entity.setReceivedAt(Objects.requireNonNull(receivedAt, "receivedAt must not be null"));
        return entity;
    }

    public WorkflowSignalMessage toSignalMessage(WorkflowSignalInboxEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowSignalMessage(
                entity.getSourceAppId(),
                entity.getTenantId(),
                entity.getSignalType(),
                entity.getCorrelationKey(),
                entity.getMessageId(),
                readJson(entity.getPayload(), MAP_TYPE, Map.of()),
                entity.getOccurredAt()
        );
    }

    public WorkflowSignalSubscriptionEntity toSignalSubscriptionEntity(WorkflowSignalSubscription subscription) {
        Objects.requireNonNull(subscription, "subscription must not be null");
        WorkflowSignalSubscriptionEntity entity = new WorkflowSignalSubscriptionEntity();
        entity.setId(subscription.id());
        entity.setSourceAppId(subscription.sourceAppId());
        entity.setTenantId(subscription.tenantId());
        entity.setWorkflowInstanceId(subscription.workflowInstanceId());
        entity.setNodeRunId(subscription.nodeRunId());
        entity.setSignalType(subscription.signalType());
        entity.setCorrelationKey(subscription.correlationKey());
        entity.setSuccessPort(subscription.successPort());
        entity.setStatus(subscription.status());
        entity.setConsumedMessageId(subscription.consumedMessageId());
        entity.setCreatedAt(subscription.createdAt());
        entity.setConsumedAt(subscription.consumedAt());
        entity.setUpdatedAt(subscription.updatedAt());
        entity.setVersionNo(subscription.versionNo());
        entity.setOwned(subscription.owned());
        return entity;
    }

    public WorkflowSignalSubscription toSignalSubscription(WorkflowSignalSubscriptionEntity entity) {
        Objects.requireNonNull(entity, "entity must not be null");
        return new WorkflowSignalSubscription(
                entity.getId(),
                entity.getSourceAppId(),
                entity.getTenantId(),
                entity.getWorkflowInstanceId(),
                entity.getNodeRunId(),
                entity.getSignalType(),
                entity.getCorrelationKey(),
                entity.getSuccessPort(),
                entity.getStatus(),
                entity.getConsumedMessageId(),
                entity.getCreatedAt(),
                entity.getConsumedAt(),
                entity.getUpdatedAt(),
                entity.getVersionNo(),
                entity.isOwned()
        );
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Failed to serialize workflow graph runtime payload", exception);
        }
    }

    private <T> T readJson(String value, TypeReference<T> typeReference, T defaultValue) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Persisted graph payload must not be missing or blank");
        }
        try {
            return objectMapper.readValue(value, typeReference);
        } catch (JacksonException exception) {
            throw new IllegalStateException("Failed to deserialize workflow graph runtime payload", exception);
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
