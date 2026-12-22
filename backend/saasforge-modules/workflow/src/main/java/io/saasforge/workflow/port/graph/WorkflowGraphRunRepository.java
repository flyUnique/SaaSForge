package io.saasforge.workflow.port.graph;

import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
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
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public interface WorkflowGraphRunRepository {

    Optional<WorkflowNodeRun> findNodeRunForUpdate(Long tenantId, Long nodeRunId);

    Optional<WorkflowNodeAttempt> findAttemptForUpdate(Long tenantId, Long attemptId);

    Optional<WorkflowSignalMessage> findSignalMessageForUpdate(
            Long tenantId,
            String signalType,
            String correlationKey,
            String messageId
    );

    /** Routing hint only; acquire the instance lock and re-read the subscription before consuming. */
    Optional<WorkflowSignalSubscription> findSignalSubscription(
            Long tenantId,
            String signalType,
            String correlationKey
    );

    Optional<WorkflowSignalSubscription> findSignalSubscriptionForUpdate(
            Long tenantId,
            String signalType,
            String correlationKey
    );

    default Optional<WorkflowSignalSubscription> findOwnedSignalSubscription(Long tenantId, Long subscriptionId, boolean lock) {
        return Optional.empty();
    }

    List<WorkflowNodeRun> findNodeRuns(Long tenantId, Long instanceId);

    List<WorkflowNodeRun> findReadyNodeRuns(Long tenantId, Long instanceId);

    List<WorkflowNodeAttempt> findAttempts(Long tenantId, Long instanceId);

    List<WorkflowToken> findTokens(Long tenantId, Long instanceId);

    List<WorkflowSignalSubscription> findSignalSubscriptions(Long tenantId, Long instanceId);

    List<WorkflowNodeRun> findDueRetryNodeRuns(
            Long tenantId,
            Long instanceId,
            Instant dueAt,
            int limit
    );

    List<WorkflowSignalMessage> findInboxMessages(Long tenantId, String signalType, String correlationKey);

    List<WorkflowSignalMessage> findConsumedSignals(Long tenantId, Long instanceId);

    List<WorkflowJoinArrival> findJoinArrivals(Long tenantId, Long instanceId, String joinActivationKey);

    Optional<WorkflowJoinSnapshot> findJoinSnapshotForUpdate(
            Long tenantId,
            Long instanceId,
            String joinActivationKey
    );

    List<WorkflowJoinSnapshot> findJoinSnapshots(Long tenantId, Long instanceId);

    List<WorkflowBranchSnapshot> findBranchSnapshots(Long tenantId, Long instanceId);

    Optional<WorkflowApprovalTask> findApprovalTaskForUpdate(Long tenantId, Long nodeRunId);

    List<WorkflowApprovalTask> findDueApprovalTasks(
            Long tenantId,
            Long instanceId,
            Instant now,
            int limit
    );

    List<WorkflowApprovalTask> findApprovalTasks(Long tenantId, Long instanceId);

    Optional<WorkflowApprovalDecision> findApprovalDecisionByActor(
            Long tenantId,
            Long approvalTaskId,
            String deciderType,
            String deciderId
    );

    List<WorkflowApprovalDecision> findApprovalDecisions(Long tenantId, Long approvalTaskId);

    List<WorkflowRunEvent> findEvents(Long tenantId, Long instanceId);

    default Optional<Instant> findNextWakeupAt(Long tenantId, Long instanceId) {
        List<WorkflowNodeRun> nodeRuns = findNodeRuns(tenantId, instanceId);
        List<WorkflowNodeAttempt> attempts = findAttempts(tenantId, instanceId);
        Set<Long> runningNodeIds = nodeRuns.stream()
                .filter(node -> node.status() == WorkflowNodeRunStatus.RUNNING)
                .map(WorkflowNodeRun::id).collect(Collectors.toSet());
        Map<Long, Integer> latestAttempts = attempts.stream().collect(Collectors.toMap(
                WorkflowNodeAttempt::nodeRunId, WorkflowNodeAttempt::attemptNo, Integer::max));
        Set<Long> ownedSignalNodes = findSignalSubscriptions(tenantId, instanceId).stream()
                .filter(WorkflowSignalSubscription::owned).map(WorkflowSignalSubscription::nodeRunId).collect(Collectors.toSet());
        Stream<Instant> nodes = nodeRuns.stream()
                .map(node -> switch (node.status()) {
                    case READY -> switch (node.nodeType()) {
                        case FORM, JOIN -> null;
                        default -> node.readyAt() != null ? node.readyAt() : node.createdAt();
                    };
                    case WAITING_SIGNAL, WAITING_TIMER, WAITING_APPROVAL -> attempts.stream()
                            .filter(attempt -> attempt.nodeRunId().equals(node.id())
                                    && attempt.attemptNo() == latestAttempts.get(node.id())
                                    && attempt.status().name().equals(node.status().name())
                                    && !ownedSignalNodes.contains(node.id()))
                            .map(attempt -> node.deadlineAt()).filter(java.util.Objects::nonNull).findFirst().orElse(null);
                    case RETRY_SCHEDULED -> {
                        Object retry = node.error().get("retryAfter");
                        yield retry instanceof String value ? Instant.parse(value) : null;
                    }
                    default -> null;
                });
        Stream<Instant> recovery = attempts.stream()
                .filter(attempt -> attempt.status() == WorkflowNodeAttemptStatus.RUNNING)
                .filter(attempt -> runningNodeIds.contains(attempt.nodeRunId())
                        && attempt.attemptNo() == latestAttempts.get(attempt.nodeRunId()))
                .map(WorkflowNodeAttempt::recoveryAt);
        Stream<Instant> pending = findTokens(tenantId, instanceId).stream()
                .filter(token -> "PENDING".equals(token.status())).map(WorkflowToken::createdAt);
        return Stream.of(nodes, recovery, pending).flatMap(stream -> stream)
                .filter(java.util.Objects::nonNull).min(java.util.Comparator.naturalOrder());
    }

    default Map<String, Map<String, Long>> runtimeStatusCounts(Long tenantId, Long instanceId) {
        return Map.of("nodes", countStatuses(findNodeRuns(tenantId, instanceId).stream().map(node -> node.status().name()).toList()),
                "attempts", countStatuses(findAttempts(tenantId, instanceId).stream().map(attempt -> attempt.status().name()).toList()),
                "tokens", countStatuses(findTokens(tenantId, instanceId).stream().map(WorkflowToken::status).toList()),
                "signals", countStatuses(findSignalSubscriptions(tenantId, instanceId).stream().map(WorkflowSignalSubscription::status).toList()));
    }

    private static Map<String, Long> countStatuses(List<String> statuses) {
        return statuses.stream().collect(java.util.stream.Collectors.groupingBy(java.util.function.Function.identity(),
                java.util.stream.Collectors.counting()));
    }

    default List<WorkflowRunEvent> findEventsAfter(Long tenantId, Long instanceId, long afterSequence, int limit) {
        return findEvents(tenantId, instanceId).stream().filter(event -> event.sequence() > afterSequence)
                .sorted(java.util.Comparator.comparingLong(WorkflowRunEvent::sequence)).limit(limit).toList();
    }

    default List<WorkflowNodeRun> findNodeRunsForSummary(Long tenantId, Long instanceId, int limit) {
        return findNodeRuns(tenantId, instanceId).stream()
                .sorted(java.util.Comparator.comparing((WorkflowNodeRun node) -> node.completedAt() != null)
                        .thenComparing(WorkflowNodeRun::createdAt, java.util.Comparator.reverseOrder()))
                .limit(limit).toList();
    }

    default Optional<WorkflowNodeRun> findNodeRun(Long tenantId, Long instanceId, Long nodeRunId) {
        return findNodeRuns(tenantId, instanceId).stream().filter(node -> node.id().equals(nodeRunId)).findFirst();
    }

    default List<WorkflowNodeAttempt> findNodeAttempts(Long tenantId, Long instanceId, Long nodeRunId, int limit) {
        return findAttempts(tenantId, instanceId).stream().filter(attempt -> attempt.nodeRunId().equals(nodeRunId))
                .sorted(java.util.Comparator.comparingInt(WorkflowNodeAttempt::attemptNo).reversed()).limit(limit).toList();
    }

    default List<WorkflowToken> findNodeTokens(Long tenantId, Long instanceId, WorkflowNodeRun node, int limit) {
        return findTokens(tenantId, instanceId).stream().filter(token -> node.id().equals(token.sourceNodeRunId())
                || node.nodeKey().equals(token.targetNodeKey())
                    && token.tokenKey().endsWith(":" + node.activationKey())).limit(limit).toList();
    }

    default List<WorkflowApprovalTask> findApprovalTasksForNodes(Long tenantId, Long instanceId, List<Long> nodeRunIds) {
        return findApprovalTasks(tenantId, instanceId).stream().filter(task -> nodeRunIds.contains(task.nodeRunId())).toList();
    }

    default List<WorkflowApprovalDecision> findApprovalDecisionsForTasks(Long tenantId, List<Long> taskIds) {
        return taskIds.stream().flatMap(id -> findApprovalDecisions(tenantId, id).stream()).toList();
    }

    default List<WorkflowApprovalDecision> findApprovalDecisionsForActor(Long tenantId, List<Long> taskIds,
            String actorType, String actorId) {
        return findApprovalDecisionsForTasks(tenantId, taskIds).stream()
                .filter(decision -> decision.deciderType().equals(actorType) && decision.deciderId().equals(actorId)).toList();
    }

    default List<WorkflowApprovalDecision> findApprovalDecisionsForTasks(Long tenantId, List<Long> taskIds, int limit) {
        return findApprovalDecisionsForTasks(tenantId, taskIds).stream().limit(limit).toList();
    }

    default List<WorkflowJoinSnapshot> findNodeJoinSnapshots(Long tenantId, Long instanceId, WorkflowNodeRun node) {
        return findJoinSnapshots(tenantId, instanceId).stream()
                .filter(snapshot -> snapshot.joinNodeKey().equals(node.nodeKey())
                        && snapshot.joinActivationKey().equals(node.activationKey())).limit(1).toList();
    }

    default List<WorkflowBranchSnapshot> findNodeBranchSnapshots(Long tenantId, Long instanceId, Long nodeRunId) {
        return findBranchSnapshots(tenantId, instanceId).stream()
                .filter(snapshot -> snapshot.sourceNodeRunId().equals(nodeRunId)).limit(1).toList();
    }

    void insertNodeRun(WorkflowNodeRun nodeRun);

    void insertAttempt(WorkflowNodeAttempt attempt);

    void updateNodeRun(WorkflowNodeRun nodeRun);

    void updateAttempt(WorkflowNodeAttempt attempt);

    int nextAttemptNo(Long tenantId, Long nodeRunId);

    void insertToken(WorkflowToken token);

    /** Under the instance lock, finish an existing PENDING token in the same transaction as propagation. */
    void updateToken(WorkflowToken token);

    void recordJoinArrival(WorkflowJoinArrival arrival);

    void insertJoinSnapshot(WorkflowJoinSnapshot snapshot);

    void insertBranchSnapshot(WorkflowBranchSnapshot snapshot);

    void insertApprovalTask(WorkflowApprovalTask task);

    void updateApprovalTask(WorkflowApprovalTask task);

    void insertApprovalDecision(WorkflowApprovalDecision decision);

    void saveSignalMessageIfAbsent(WorkflowSignalMessage message, Instant receivedAt);

    default void saveOwnedSignalMessageIfAbsent(Long subscriptionId, WorkflowSignalMessage message, Instant receivedAt) {
        throw new UnsupportedOperationException("Owned workflow inbox is unavailable");
    }

    void insertSignalSubscription(WorkflowSignalSubscription subscription);

    void updateSignalSubscription(WorkflowSignalSubscription subscription);

    long nextEventSequence(Long tenantId, Long instanceId);

    void appendEvent(
            Long tenantId,
            Long instanceId,
            long sequence,
            String eventType,
            Map<String, Object> payload,
            Instant occurredAt
    );
}
