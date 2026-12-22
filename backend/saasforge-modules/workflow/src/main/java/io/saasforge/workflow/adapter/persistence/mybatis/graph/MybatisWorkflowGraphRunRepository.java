package io.saasforge.workflow.adapter.persistence.mybatis.graph;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowJoinArrival;
import io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowRunEvent;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class MybatisWorkflowGraphRunRepository implements WorkflowGraphRunRepository {

    private final WorkflowNodeRunMapper nodeRunMapper;
    private final WorkflowNodeAttemptMapper attemptMapper;
    private final WorkflowTokenMapper tokenMapper;
    private final WorkflowApprovalTaskMapper approvalTaskMapper;
    private final WorkflowApprovalDecisionMapper approvalDecisionMapper;
    private final WorkflowJoinArrivalMapper joinArrivalMapper;
    private final WorkflowJoinSnapshotMapper joinSnapshotMapper;
    private final WorkflowBranchSnapshotMapper branchSnapshotMapper;
    private final WorkflowRunEventMapper eventMapper;
    private final WorkflowSignalInboxMapper signalInboxMapper;
    private final WorkflowSignalSubscriptionMapper signalSubscriptionMapper;
    private final WorkflowGraphRunEntityConverter converter;

    public MybatisWorkflowGraphRunRepository(
            WorkflowNodeRunMapper nodeRunMapper,
            WorkflowNodeAttemptMapper attemptMapper,
            WorkflowTokenMapper tokenMapper,
            WorkflowRunEventMapper eventMapper,
            WorkflowJoinArrivalMapper joinArrivalMapper,
            WorkflowJoinSnapshotMapper joinSnapshotMapper,
            WorkflowSignalInboxMapper signalInboxMapper,
            WorkflowSignalSubscriptionMapper signalSubscriptionMapper,
            WorkflowApprovalTaskMapper approvalTaskMapper,
            WorkflowApprovalDecisionMapper approvalDecisionMapper,
            WorkflowBranchSnapshotMapper branchSnapshotMapper,
            ObjectMapper objectMapper
    ) {
        this(
                nodeRunMapper,
                attemptMapper,
                tokenMapper,
                eventMapper,
                joinArrivalMapper,
                joinSnapshotMapper,
                signalInboxMapper,
                signalSubscriptionMapper,
                approvalTaskMapper,
                approvalDecisionMapper,
                branchSnapshotMapper,
                new WorkflowGraphRunEntityConverter(objectMapper)
        );
    }

    public MybatisWorkflowGraphRunRepository(
            WorkflowNodeRunMapper nodeRunMapper,
            WorkflowNodeAttemptMapper attemptMapper,
            WorkflowTokenMapper tokenMapper,
            WorkflowRunEventMapper eventMapper,
            WorkflowJoinArrivalMapper joinArrivalMapper,
            WorkflowJoinSnapshotMapper joinSnapshotMapper,
            WorkflowSignalInboxMapper signalInboxMapper,
            WorkflowSignalSubscriptionMapper signalSubscriptionMapper,
            WorkflowApprovalTaskMapper approvalTaskMapper,
            WorkflowApprovalDecisionMapper approvalDecisionMapper,
            WorkflowBranchSnapshotMapper branchSnapshotMapper,
            WorkflowGraphRunEntityConverter converter
    ) {
        this.nodeRunMapper = Objects.requireNonNull(nodeRunMapper, "nodeRunMapper must not be null");
        this.attemptMapper = Objects.requireNonNull(attemptMapper, "attemptMapper must not be null");
        this.tokenMapper = Objects.requireNonNull(tokenMapper, "tokenMapper must not be null");
        this.approvalTaskMapper = Objects.requireNonNull(approvalTaskMapper, "approvalTaskMapper must not be null");
        this.approvalDecisionMapper = Objects.requireNonNull(
                approvalDecisionMapper,
                "approvalDecisionMapper must not be null"
        );
        this.joinArrivalMapper = Objects.requireNonNull(joinArrivalMapper, "joinArrivalMapper must not be null");
        this.joinSnapshotMapper = Objects.requireNonNull(joinSnapshotMapper, "joinSnapshotMapper must not be null");
        this.branchSnapshotMapper = Objects.requireNonNull(branchSnapshotMapper, "branchSnapshotMapper must not be null");
        this.eventMapper = Objects.requireNonNull(eventMapper, "eventMapper must not be null");
        this.signalInboxMapper = Objects.requireNonNull(signalInboxMapper, "signalInboxMapper must not be null");
        this.signalSubscriptionMapper = Objects.requireNonNull(
                signalSubscriptionMapper,
                "signalSubscriptionMapper must not be null"
        );
        this.converter = Objects.requireNonNull(converter, "converter must not be null");
    }

    @Override
    public Optional<WorkflowNodeRun> findNodeRunForUpdate(Long tenantId, Long nodeRunId) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        Long requiredNodeRunId = Objects.requireNonNull(nodeRunId, "nodeRunId must not be null");
        return Optional.ofNullable(nodeRunMapper.selectByTenantAndIdForUpdate(requiredTenantId, requiredNodeRunId))
                .map(converter::toNodeRun);
    }

    @Override
    public Optional<WorkflowNodeAttempt> findAttemptForUpdate(Long tenantId, Long attemptId) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        Long requiredAttemptId = Objects.requireNonNull(attemptId, "attemptId must not be null");
        return Optional.ofNullable(attemptMapper.selectByTenantAndIdForUpdate(requiredTenantId, requiredAttemptId))
                .map(converter::toAttempt);
    }

    @Override
    public Optional<WorkflowSignalMessage> findSignalMessageForUpdate(
            Long tenantId,
            String signalType,
            String correlationKey,
            String messageId
    ) {
        return findSignalMessageForUpdate(tenantId, signalType, correlationKey, messageId, null);
    }

    private Optional<WorkflowSignalMessage> findSignalMessageForUpdate(Long tenantId, String signalType,
            String correlationKey, String messageId, Long ownedSubscriptionId) {
        return Optional.ofNullable(signalInboxMapper.selectByMessageKeyForUpdate(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        requireText(signalType, "signalType"),
                        requireText(correlationKey, "correlationKey"),
                        requireText(messageId, "messageId"), ownedSubscriptionId
                ))
                .map(converter::toSignalMessage);
    }

    @Override
    public Optional<WorkflowSignalSubscription> findSignalSubscription(Long tenantId, String signalType, String correlationKey) {
        return Optional.ofNullable(signalSubscriptionMapper.selectBySignal(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        requireText(signalType, "signalType"), requireText(correlationKey, "correlationKey")))
                .map(converter::toSignalSubscription);
    }

    @Override
    public Optional<WorkflowSignalSubscription> findOwnedSignalSubscription(Long tenantId, Long subscriptionId, boolean lock) {
        return Optional.ofNullable(signalSubscriptionMapper.selectOwned(
                Objects.requireNonNull(tenantId), Objects.requireNonNull(subscriptionId), lock)).map(converter::toSignalSubscription);
    }

    @Override
    public Optional<WorkflowSignalSubscription> findSignalSubscriptionForUpdate(
            Long tenantId,
            String signalType,
            String correlationKey
    ) {
        return Optional.ofNullable(signalSubscriptionMapper.selectBySignalForUpdate(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        requireText(signalType, "signalType"),
                        requireText(correlationKey, "correlationKey")
                ))
                .map(converter::toSignalSubscription);
    }

    @Override
    public List<WorkflowNodeRun> findNodeRuns(Long tenantId, Long instanceId) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        return nodeRunMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowNodeRunEntity.class)
                                .eq(WorkflowNodeRunEntity::getTenantId, requiredTenantId)
                                .eq(WorkflowNodeRunEntity::getWorkflowInstanceId, requiredInstanceId)
                                .orderByAsc(WorkflowNodeRunEntity::getId)
                ).stream()
                .map(converter::toNodeRun)
                .toList();
    }

    @Override
    public List<WorkflowNodeRun> findReadyNodeRuns(Long tenantId, Long instanceId) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        return nodeRunMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowNodeRunEntity.class)
                                .eq(WorkflowNodeRunEntity::getTenantId, requiredTenantId)
                                .eq(WorkflowNodeRunEntity::getWorkflowInstanceId, requiredInstanceId)
                                .eq(WorkflowNodeRunEntity::getStatus, WorkflowNodeRunStatus.READY.name())
                                .orderByAsc(WorkflowNodeRunEntity::getReadyAt)
                                .orderByAsc(WorkflowNodeRunEntity::getId)
                ).stream()
                .map(converter::toNodeRun)
                .toList();
    }

    @Override
    public List<WorkflowNodeAttempt> findAttempts(Long tenantId, Long instanceId) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        return attemptMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowNodeAttemptEntity.class)
                                .eq(WorkflowNodeAttemptEntity::getTenantId, requiredTenantId)
                                .eq(WorkflowNodeAttemptEntity::getWorkflowInstanceId, requiredInstanceId)
                                .orderByAsc(WorkflowNodeAttemptEntity::getNodeRunId)
                                .orderByAsc(WorkflowNodeAttemptEntity::getAttemptNo)
                                .orderByAsc(WorkflowNodeAttemptEntity::getId)
                ).stream()
                .map(converter::toAttempt)
                .toList();
    }

    @Override
    public List<WorkflowToken> findTokens(Long tenantId, Long instanceId) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        return tokenMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowTokenEntity.class)
                                .eq(WorkflowTokenEntity::getTenantId, requiredTenantId)
                                .eq(WorkflowTokenEntity::getWorkflowInstanceId, requiredInstanceId)
                                .orderByAsc(WorkflowTokenEntity::getCreatedAt)
                                .orderByAsc(WorkflowTokenEntity::getId)
                ).stream()
                .map(converter::toToken)
                .toList();
    }

    @Override
    public List<WorkflowSignalSubscription> findSignalSubscriptions(Long tenantId, Long instanceId) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        return signalSubscriptionMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowSignalSubscriptionEntity.class)
                                .eq(WorkflowSignalSubscriptionEntity::getTenantId, requiredTenantId)
                                .eq(WorkflowSignalSubscriptionEntity::getWorkflowInstanceId, requiredInstanceId)
                                .orderByAsc(WorkflowSignalSubscriptionEntity::getCreatedAt)
                                .orderByAsc(WorkflowSignalSubscriptionEntity::getId)
                ).stream()
                .map(converter::toSignalSubscription)
                .toList();
    }

    @Override
    public List<WorkflowNodeRun> findDueRetryNodeRuns(Long tenantId, Long instanceId, Instant dueAt, int limit) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        Instant requiredDueAt = Objects.requireNonNull(dueAt, "dueAt must not be null");
        if (limit < 1) {
            return List.of();
        }
        return nodeRunMapper.selectDueRetryNodeRuns(
                        requiredTenantId,
                        requiredInstanceId,
                        requiredDueAt.toString(),
                        limit
                ).stream()
                .map(converter::toNodeRun)
                .toList();
    }

    @Override
    public List<WorkflowSignalMessage> findInboxMessages(Long tenantId, String signalType, String correlationKey) {
        return signalInboxMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowSignalInboxEntity.class)
                                .eq(WorkflowSignalInboxEntity::getTenantId, Objects.requireNonNull(
                                        tenantId,
                                        "tenantId must not be null"
                                ))
                                .eq(WorkflowSignalInboxEntity::getSignalType, requireText(signalType, "signalType"))
                                .eq(WorkflowSignalInboxEntity::getCorrelationKey, requireText(
                                        correlationKey,
                                        "correlationKey"
                                ))
                                .isNull(WorkflowSignalInboxEntity::getOwnedSubscriptionId)
                                .orderByAsc(WorkflowSignalInboxEntity::getOccurredAt)
                                .orderByAsc(WorkflowSignalInboxEntity::getMessageId)
                ).stream()
                .map(converter::toSignalMessage)
                .toList();
    }

    @Override
    public List<WorkflowSignalMessage> findConsumedSignals(Long tenantId, Long instanceId) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        return signalSubscriptionMapper.selectConsumedByInstance(
                        requiredTenantId,
                        Objects.requireNonNull(instanceId, "instanceId must not be null")
                ).stream()
                .flatMap(subscription -> findSignalMessageForUpdate(
                        requiredTenantId,
                        subscription.getSignalType(),
                        subscription.getCorrelationKey(),
                        subscription.getConsumedMessageId(),
                        subscription.isOwned() ? subscription.getId() : null
                ).stream())
                .toList();
    }

    @Override
    public List<WorkflowJoinArrival> findJoinArrivals(Long tenantId, Long instanceId, String joinActivationKey) {
        return joinArrivalMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowJoinArrivalEntity.class)
                                .eq(WorkflowJoinArrivalEntity::getTenantId, Objects.requireNonNull(
                                        tenantId,
                                        "tenantId must not be null"
                                ))
                                .eq(WorkflowJoinArrivalEntity::getWorkflowInstanceId, Objects.requireNonNull(
                                        instanceId,
                                        "instanceId must not be null"
                                ))
                                .eq(WorkflowJoinArrivalEntity::getJoinActivationKey, requireText(
                                        joinActivationKey,
                                        "joinActivationKey"
                                ))
                                .orderByAsc(WorkflowJoinArrivalEntity::getArrivedAt)
                                .orderByAsc(WorkflowJoinArrivalEntity::getEdgeKey)
                ).stream()
                .map(converter::toJoinArrival)
                .toList();
    }

    @Override
    public Optional<WorkflowJoinSnapshot> findJoinSnapshotForUpdate(
            Long tenantId,
            Long instanceId,
            String joinActivationKey
    ) {
        return Optional.ofNullable(joinSnapshotMapper.selectByActivationForUpdate(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(instanceId, "instanceId must not be null"),
                        requireText(joinActivationKey, "joinActivationKey")
                ))
                .map(converter::toJoinSnapshot);
    }

    @Override
    public List<WorkflowJoinSnapshot> findJoinSnapshots(Long tenantId, Long instanceId) {
        return joinSnapshotMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowJoinSnapshotEntity.class)
                                .eq(WorkflowJoinSnapshotEntity::getTenantId, Objects.requireNonNull(
                                        tenantId,
                                        "tenantId must not be null"
                                ))
                                .eq(WorkflowJoinSnapshotEntity::getWorkflowInstanceId, Objects.requireNonNull(
                                        instanceId,
                                        "instanceId must not be null"
                                ))
                                .orderByAsc(WorkflowJoinSnapshotEntity::getFrozenAt)
                                .orderByAsc(WorkflowJoinSnapshotEntity::getId)
                ).stream()
                .map(converter::toJoinSnapshot)
                .toList();
    }

    @Override
    public List<WorkflowBranchSnapshot> findBranchSnapshots(Long tenantId, Long instanceId) {
        return branchSnapshotMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowBranchSnapshotEntity.class)
                                .eq(WorkflowBranchSnapshotEntity::getTenantId, Objects.requireNonNull(
                                        tenantId,
                                        "tenantId must not be null"
                                ))
                                .eq(WorkflowBranchSnapshotEntity::getWorkflowInstanceId, Objects.requireNonNull(
                                        instanceId,
                                        "instanceId must not be null"
                                ))
                                .orderByAsc(WorkflowBranchSnapshotEntity::getCreatedAt)
                                .orderByAsc(WorkflowBranchSnapshotEntity::getId)
                ).stream()
                .map(converter::toBranchSnapshot)
                .toList();
    }

    @Override
    public Optional<WorkflowApprovalTask> findApprovalTaskForUpdate(Long tenantId, Long nodeRunId) {
        return Optional.ofNullable(approvalTaskMapper.selectByNodeRunForUpdate(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(nodeRunId, "nodeRunId must not be null")
                ))
                .map(converter::toApprovalTask);
    }

    @Override
    public List<WorkflowApprovalTask> findDueApprovalTasks(Long tenantId, Long instanceId, Instant now, int limit) {
        if (limit < 1) {
            return List.of();
        }
        return approvalTaskMapper.selectDueApprovalTasks(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(instanceId, "instanceId must not be null"),
                        Objects.requireNonNull(now, "now must not be null"),
                        limit
                ).stream()
                .map(converter::toApprovalTask)
                .toList();
    }

    @Override
    public List<WorkflowApprovalTask> findApprovalTasks(Long tenantId, Long instanceId) {
        return approvalTaskMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowApprovalTaskEntity.class)
                                .eq(WorkflowApprovalTaskEntity::getTenantId, Objects.requireNonNull(
                                        tenantId,
                                        "tenantId must not be null"
                                ))
                                .eq(WorkflowApprovalTaskEntity::getWorkflowInstanceId, Objects.requireNonNull(
                                        instanceId,
                                        "instanceId must not be null"
                                ))
                                .orderByAsc(WorkflowApprovalTaskEntity::getCreatedAt)
                                .orderByAsc(WorkflowApprovalTaskEntity::getId)
                ).stream()
                .map(converter::toApprovalTask)
                .toList();
    }

    @Override
    public Optional<WorkflowApprovalDecision> findApprovalDecisionByActor(
            Long tenantId,
            Long approvalTaskId,
            String deciderType,
            String deciderId
    ) {
        return Optional.ofNullable(approvalDecisionMapper.selectByActor(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(approvalTaskId, "approvalTaskId must not be null"),
                        requireText(deciderType, "deciderType"),
                        requireText(deciderId, "deciderId")
                ))
                .map(converter::toApprovalDecision);
    }

    @Override
    public List<WorkflowApprovalDecision> findApprovalDecisions(Long tenantId, Long approvalTaskId) {
        return approvalDecisionMapper.selectList(
                        Wrappers.lambdaQuery(WorkflowApprovalDecisionEntity.class)
                                .eq(WorkflowApprovalDecisionEntity::getTenantId, Objects.requireNonNull(
                                        tenantId,
                                        "tenantId must not be null"
                                ))
                                .eq(WorkflowApprovalDecisionEntity::getApprovalTaskId, Objects.requireNonNull(
                                        approvalTaskId,
                                        "approvalTaskId must not be null"
                                ))
                                .orderByAsc(WorkflowApprovalDecisionEntity::getDecidedAt)
                                .orderByAsc(WorkflowApprovalDecisionEntity::getId)
                ).stream()
                .map(converter::toApprovalDecision)
                .toList();
    }

    @Override
    public List<WorkflowRunEvent> findEvents(Long tenantId, Long instanceId) {
        return eventMapper.selectByInstance(
                        Objects.requireNonNull(tenantId, "tenantId must not be null"),
                        Objects.requireNonNull(instanceId, "instanceId must not be null")
                ).stream()
                .map(converter::toRunEvent)
                .toList();
    }

    @Override
    public Optional<Instant> findNextWakeupAt(Long tenantId, Long instanceId) {
        return Optional.ofNullable(nodeRunMapper.selectNextWakeupAt(tenantId, instanceId));
    }

    @Override
    public Map<String, Map<String, Long>> runtimeStatusCounts(Long tenantId, Long instanceId) {
        Map<String, Map<String, Long>> counts = new java.util.LinkedHashMap<>();
        for (Map<String, Object> row : nodeRunMapper.selectStatusCounts(tenantId, instanceId)) {
            counts.computeIfAbsent((String) row.get("kind"), key -> new java.util.LinkedHashMap<>())
                    .put((String) row.get("status"), ((Number) row.get("total")).longValue());
        }
        return Map.copyOf(counts);
    }

    @Override
    public List<WorkflowRunEvent> findEventsAfter(Long tenantId, Long instanceId, long afterSequence, int limit) {
        return eventMapper.selectList(Wrappers.lambdaQuery(WorkflowRunEventEntity.class)
                .eq(WorkflowRunEventEntity::getTenantId, tenantId)
                .eq(WorkflowRunEventEntity::getWorkflowInstanceId, instanceId)
                .gt(WorkflowRunEventEntity::getSequence, afterSequence)
                .orderByAsc(WorkflowRunEventEntity::getSequence).last("limit " + boundedLimit(limit)))
                .stream().map(converter::toRunEvent).toList();
    }

    @Override
    public List<WorkflowNodeRun> findNodeRunsForSummary(Long tenantId, Long instanceId, int limit) {
        return nodeRunMapper.selectSummary(tenantId, instanceId, boundedLimit(limit))
                .stream().map(converter::toNodeRun).toList();
    }

    @Override
    public Optional<WorkflowNodeRun> findNodeRun(Long tenantId, Long instanceId, Long nodeRunId) {
        return Optional.ofNullable(nodeRunMapper.selectOne(Wrappers.lambdaQuery(WorkflowNodeRunEntity.class)
                .eq(WorkflowNodeRunEntity::getTenantId, tenantId)
                .eq(WorkflowNodeRunEntity::getWorkflowInstanceId, instanceId)
                .eq(WorkflowNodeRunEntity::getId, nodeRunId))).map(converter::toNodeRun);
    }

    @Override
    public List<WorkflowNodeAttempt> findNodeAttempts(Long tenantId, Long instanceId, Long nodeRunId, int limit) {
        return attemptMapper.selectList(Wrappers.lambdaQuery(WorkflowNodeAttemptEntity.class)
                .eq(WorkflowNodeAttemptEntity::getTenantId, tenantId)
                .eq(WorkflowNodeAttemptEntity::getWorkflowInstanceId, instanceId)
                .eq(WorkflowNodeAttemptEntity::getNodeRunId, nodeRunId)
                .orderByDesc(WorkflowNodeAttemptEntity::getAttemptNo).last("limit " + boundedLimit(limit)))
                .stream().map(converter::toAttempt).toList();
    }

    @Override
    public List<WorkflowToken> findNodeTokens(Long tenantId, Long instanceId, WorkflowNodeRun node, int limit) {
        return tokenMapper.selectList(Wrappers.lambdaQuery(WorkflowTokenEntity.class)
                .eq(WorkflowTokenEntity::getTenantId, tenantId)
                .eq(WorkflowTokenEntity::getWorkflowInstanceId, instanceId)
                .and(query -> query.eq(WorkflowTokenEntity::getSourceNodeRunId, node.id())
                        .or(inbound -> inbound.eq(WorkflowTokenEntity::getTargetNodeKey, node.nodeKey())
                                .apply("right(token_key, char_length({0})) = {0}", ":" + node.activationKey())))
                .orderByDesc(WorkflowTokenEntity::getCreatedAt).last("limit " + boundedLimit(limit)))
                .stream().map(converter::toToken).toList();
    }

    @Override
    public List<WorkflowApprovalTask> findApprovalTasksForNodes(Long tenantId, Long instanceId, List<Long> nodeRunIds) {
        if (nodeRunIds.isEmpty()) { return List.of(); }
        return approvalTaskMapper.selectList(Wrappers.lambdaQuery(WorkflowApprovalTaskEntity.class)
                .eq(WorkflowApprovalTaskEntity::getTenantId, tenantId)
                .eq(WorkflowApprovalTaskEntity::getWorkflowInstanceId, instanceId)
                .in(WorkflowApprovalTaskEntity::getNodeRunId, nodeRunIds)
                .orderByAsc(WorkflowApprovalTaskEntity::getCreatedAt)).stream().map(converter::toApprovalTask).toList();
    }

    @Override
    public List<WorkflowApprovalDecision> findApprovalDecisionsForTasks(Long tenantId, List<Long> taskIds) {
        if (taskIds.isEmpty()) { return List.of(); }
        return approvalDecisionMapper.selectList(Wrappers.lambdaQuery(WorkflowApprovalDecisionEntity.class)
                .eq(WorkflowApprovalDecisionEntity::getTenantId, tenantId)
                .in(WorkflowApprovalDecisionEntity::getApprovalTaskId, taskIds)
                .orderByAsc(WorkflowApprovalDecisionEntity::getDecidedAt)
                .orderByAsc(WorkflowApprovalDecisionEntity::getId)).stream().map(converter::toApprovalDecision).toList();
    }

    @Override
    public List<WorkflowApprovalDecision> findApprovalDecisionsForActor(Long tenantId, List<Long> taskIds,
            String actorType, String actorId) {
        if (taskIds.isEmpty()) { return List.of(); }
        return approvalDecisionMapper.selectList(Wrappers.lambdaQuery(WorkflowApprovalDecisionEntity.class)
                .eq(WorkflowApprovalDecisionEntity::getTenantId, tenantId)
                .in(WorkflowApprovalDecisionEntity::getApprovalTaskId, taskIds)
                .eq(WorkflowApprovalDecisionEntity::getDeciderType, actorType)
                .eq(WorkflowApprovalDecisionEntity::getDeciderId, actorId))
                .stream().map(converter::toApprovalDecision).toList();
    }

    @Override
    public List<WorkflowApprovalDecision> findApprovalDecisionsForTasks(Long tenantId, List<Long> taskIds, int limit) {
        if (taskIds.isEmpty()) { return List.of(); }
        return approvalDecisionMapper.selectList(Wrappers.lambdaQuery(WorkflowApprovalDecisionEntity.class)
                .eq(WorkflowApprovalDecisionEntity::getTenantId, tenantId)
                .in(WorkflowApprovalDecisionEntity::getApprovalTaskId, taskIds)
                .orderByDesc(WorkflowApprovalDecisionEntity::getDecidedAt)
                .orderByDesc(WorkflowApprovalDecisionEntity::getId).last("limit " + boundedLimit(limit)))
                .stream().map(converter::toApprovalDecision).toList();
    }

    @Override
    public List<WorkflowJoinSnapshot> findNodeJoinSnapshots(Long tenantId, Long instanceId, WorkflowNodeRun node) {
        return joinSnapshotMapper.selectList(Wrappers.lambdaQuery(WorkflowJoinSnapshotEntity.class)
                .eq(WorkflowJoinSnapshotEntity::getTenantId, tenantId)
                .eq(WorkflowJoinSnapshotEntity::getWorkflowInstanceId, instanceId)
                .eq(WorkflowJoinSnapshotEntity::getJoinNodeKey, node.nodeKey())
                .eq(WorkflowJoinSnapshotEntity::getJoinActivationKey, node.activationKey()).last("limit 1"))
                .stream().map(converter::toJoinSnapshot).toList();
    }

    @Override
    public List<WorkflowBranchSnapshot> findNodeBranchSnapshots(Long tenantId, Long instanceId, Long nodeRunId) {
        return branchSnapshotMapper.selectList(Wrappers.lambdaQuery(WorkflowBranchSnapshotEntity.class)
                .eq(WorkflowBranchSnapshotEntity::getTenantId, tenantId)
                .eq(WorkflowBranchSnapshotEntity::getWorkflowInstanceId, instanceId)
                .eq(WorkflowBranchSnapshotEntity::getSourceNodeRunId, nodeRunId).last("limit 1"))
                .stream().map(converter::toBranchSnapshot).toList();
    }

    private static int boundedLimit(int limit) {
        if (limit < 1 || limit > 501) { throw new IllegalArgumentException("limit must be between 1 and 501"); }
        return limit;
    }

    @Override
    public void insertNodeRun(WorkflowNodeRun nodeRun) {
        nodeRunMapper.insert(converter.toNodeRunEntity(nodeRun));
    }

    @Override
    public void insertAttempt(WorkflowNodeAttempt attempt) {
        attemptMapper.insert(converter.toAttemptEntity(attempt));
    }

    @Override
    public void updateNodeRun(WorkflowNodeRun nodeRun) {
        nodeRunMapper.updateById(converter.toNodeRunEntity(nodeRun));
    }

    @Override
    public void updateAttempt(WorkflowNodeAttempt attempt) {
        attemptMapper.updateById(converter.toAttemptEntity(attempt));
    }

    @Override
    public int nextAttemptNo(Long tenantId, Long nodeRunId) {
        return attemptMapper.selectNextAttemptNo(
                Objects.requireNonNull(tenantId, "tenantId must not be null"),
                Objects.requireNonNull(nodeRunId, "nodeRunId must not be null")
        );
    }

    @Override
    public void insertToken(WorkflowToken token) {
        tokenMapper.insert(converter.toTokenEntity(token));
    }

    @Override
    public void updateToken(WorkflowToken token) {
        if (tokenMapper.finishPending(token.tenantId(), token.workflowInstanceId(), token.id(),
                token.status(), token.consumedAt()) != 1) {
            throw new IllegalStateException("Pending workflow token is no longer available in this instance");
        }
    }

    @Override
    public void recordJoinArrival(WorkflowJoinArrival arrival) {
        joinArrivalMapper.insert(converter.toJoinArrivalEntity(arrival));
    }

    @Override
    public void insertJoinSnapshot(WorkflowJoinSnapshot snapshot) {
        joinSnapshotMapper.insert(converter.toJoinSnapshotEntity(snapshot));
    }

    @Override
    public void insertBranchSnapshot(WorkflowBranchSnapshot snapshot) {
        branchSnapshotMapper.insert(converter.toBranchSnapshotEntity(snapshot));
    }

    @Override
    public void insertApprovalTask(WorkflowApprovalTask task) {
        approvalTaskMapper.insert(converter.toApprovalTaskEntity(task));
    }

    @Override
    public void updateApprovalTask(WorkflowApprovalTask task) {
        approvalTaskMapper.updateById(converter.toApprovalTaskEntity(task));
    }

    @Override
    public void insertApprovalDecision(WorkflowApprovalDecision decision) {
        approvalDecisionMapper.insert(converter.toApprovalDecisionEntity(decision));
    }

    @Override
    public void saveSignalMessageIfAbsent(WorkflowSignalMessage message, Instant receivedAt) {
        saveSignalMessageIfAbsent(message, receivedAt, null);
    }

    @Override
    public void saveOwnedSignalMessageIfAbsent(Long subscriptionId, WorkflowSignalMessage message, Instant receivedAt) {
        saveSignalMessageIfAbsent(message, receivedAt, Objects.requireNonNull(subscriptionId));
    }

    private void saveSignalMessageIfAbsent(WorkflowSignalMessage message, Instant receivedAt, Long subscriptionId) {
        if (findSignalMessageForUpdate(
                message.tenantId(),
                message.signalType(),
                message.correlationKey(),
                message.messageId(), subscriptionId
        ).isEmpty()) {
            var entity = converter.toSignalInboxEntity(message, receivedAt);
            entity.setOwnedSubscriptionId(subscriptionId);
            signalInboxMapper.insert(entity);
        }
    }

    @Override
    public void insertSignalSubscription(WorkflowSignalSubscription subscription) {
        signalSubscriptionMapper.insert(converter.toSignalSubscriptionEntity(subscription));
    }

    @Override
    public void updateSignalSubscription(WorkflowSignalSubscription subscription) {
        signalSubscriptionMapper.updateById(converter.toSignalSubscriptionEntity(subscription));
    }

    @Override
    public long nextEventSequence(Long tenantId, Long instanceId) {
        Long requiredTenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        Long requiredInstanceId = Objects.requireNonNull(instanceId, "instanceId must not be null");
        Long current = eventMapper.selectMaxSequence(requiredTenantId, requiredInstanceId);
        return current == null ? 1L : current + 1L;
    }

    @Override
    public void appendEvent(
            Long tenantId,
            Long instanceId,
            long sequence,
            String eventType,
            Map<String, Object> payload,
            Instant occurredAt
    ) {
        eventMapper.insert(converter.toRunEventEntity(
                tenantId,
                instanceId,
                sequence,
                eventType,
                Objects.requireNonNull(payload, "payload must not be null"),
                occurredAt
        ));
    }

    private String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
