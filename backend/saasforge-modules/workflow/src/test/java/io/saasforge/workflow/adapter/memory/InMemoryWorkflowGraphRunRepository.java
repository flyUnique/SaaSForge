package io.saasforge.workflow.adapter.memory;

import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttemptStatus;
import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTaskStatus;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowJoinArrival;
import io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowRunEvent;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class InMemoryWorkflowGraphRunRepository implements WorkflowGraphRunRepository {





    private final Map<Long, WorkflowNodeRun> nodeRuns = new LinkedHashMap<>();
    private final Map<Long, WorkflowNodeAttempt> attempts = new LinkedHashMap<>();
    private final Map<Long, WorkflowApprovalTask> approvalTasks = new LinkedHashMap<>();
    private final Map<Long, WorkflowApprovalDecision> approvalDecisions = new LinkedHashMap<>();
    private final Map<Long, WorkflowToken> tokens = new LinkedHashMap<>();
    private final Map<String, WorkflowJoinArrival> joinArrivals = new LinkedHashMap<>();
    private final Map<String, WorkflowJoinSnapshot> joinSnapshots = new LinkedHashMap<>();
    private final Map<String, WorkflowBranchSnapshot> branchSnapshots = new LinkedHashMap<>();
    private final Map<String, WorkflowSignalMessage> signalMessages = new LinkedHashMap<>();
    private final Map<Long, WorkflowSignalSubscription> signalSubscriptions = new LinkedHashMap<>();
    private final Map<String, Long> eventSequences = new LinkedHashMap<>();
    private final List<WorkflowRunEvent> events = new ArrayList<>();

    @Override
    public synchronized Optional<WorkflowNodeRun> findNodeRunForUpdate(Long tenantId, Long nodeRunId) {
        return Optional.ofNullable(nodeRuns.get(nodeRunId))
                .filter(nodeRun -> nodeRun.tenantId().equals(tenantId));
    }

    @Override
    public synchronized Optional<WorkflowNodeAttempt> findAttemptForUpdate(Long tenantId, Long attemptId) {
        return Optional.ofNullable(attempts.get(attemptId))
                .filter(attempt -> attempt.tenantId().equals(tenantId));
    }

    @Override
    public synchronized Optional<WorkflowSignalMessage> findSignalMessageForUpdate(
            Long tenantId,
            String signalType,
            String correlationKey,
            String messageId
    ) {
        return Optional.ofNullable(signalMessages.get(signalMessageKey(tenantId, signalType, correlationKey, messageId)));
    }

    @Override
    public synchronized Optional<WorkflowSignalSubscription> findSignalSubscription(
            Long tenantId,
            String signalType,
            String correlationKey
    ) {
        return signalSubscriptions.values().stream()
                .filter(subscription -> subscription.tenantId().equals(tenantId))
                .filter(subscription -> subscription.signalType().equals(signalType))
                .filter(subscription -> subscription.correlationKey().equals(correlationKey))
                .findFirst();
    }

    @Override
    public synchronized Optional<WorkflowSignalSubscription> findSignalSubscriptionForUpdate(
            Long tenantId, String signalType, String correlationKey) {
        return findSignalSubscription(tenantId, signalType, correlationKey);
    }

    @Override
    public synchronized List<WorkflowNodeRun> findReadyNodeRuns(Long tenantId, Long instanceId) {
        return findNodeRuns(tenantId, instanceId).stream()
                .filter(nodeRun -> nodeRun.status() == WorkflowNodeRunStatus.READY)
                .sorted(Comparator
                        .comparing(WorkflowNodeRun::readyAt, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(WorkflowNodeRun::id))
                .toList();
    }

    @Override
    public synchronized List<WorkflowNodeRun> findDueRetryNodeRuns(
            Long tenantId,
            Long instanceId,
            Instant dueAt,
            int limit
    ) {
        return findNodeRuns(tenantId, instanceId).stream()
                .filter(nodeRun -> nodeRun.status() == WorkflowNodeRunStatus.RETRY_SCHEDULED)
                .filter(nodeRun -> retryAfter(nodeRun).map(retryAfter -> !retryAfter.isAfter(dueAt)).orElse(false))
                .sorted(Comparator
                        .comparing((WorkflowNodeRun nodeRun) -> retryAfter(nodeRun).orElse(Instant.MAX))
                        .thenComparing(WorkflowNodeRun::id))
                .limit(limit)
                .toList();
    }

    @Override
    public synchronized List<WorkflowNodeRun> findNodeRuns(Long tenantId, Long instanceId) {
        return nodeRuns.values().stream()
                .filter(nodeRun -> nodeRun.tenantId().equals(tenantId))
                .filter(nodeRun -> nodeRun.workflowInstanceId().equals(instanceId))
                .sorted(Comparator.comparing(WorkflowNodeRun::id))
                .toList();
    }

    @Override
    public synchronized List<WorkflowSignalMessage> findInboxMessages(
            Long tenantId,
            String signalType,
            String correlationKey
    ) {
        return signalMessages.values().stream()
                .filter(message -> message.tenantId().equals(tenantId))
                .filter(message -> message.signalType().equals(signalType))
                .filter(message -> message.correlationKey().equals(correlationKey))
                .sorted(Comparator.comparing(WorkflowSignalMessage::occurredAt)
                        .thenComparing(WorkflowSignalMessage::messageId))
                .toList();
    }

    @Override
    public synchronized List<WorkflowSignalMessage> findConsumedSignals(Long tenantId, Long instanceId) {
        return signalSubscriptions.values().stream()
                .filter(subscription -> subscription.tenantId().equals(tenantId))
                .filter(subscription -> subscription.workflowInstanceId().equals(instanceId))
                .filter(WorkflowSignalSubscription::consumed)
                .flatMap(subscription -> findSignalMessageForUpdate(
                        tenantId,
                        subscription.signalType(),
                        subscription.correlationKey(),
                        subscription.consumedMessageId()
                ).stream())
                .toList();
    }

    @Override
    public synchronized List<WorkflowJoinArrival> findJoinArrivals(
            Long tenantId,
            Long instanceId,
            String joinActivationKey
    ) {
        return joinArrivals.values().stream()
                .filter(arrival -> arrival.tenantId().equals(tenantId))
                .filter(arrival -> arrival.workflowInstanceId().equals(instanceId))
                .filter(arrival -> arrival.joinActivationKey().equals(joinActivationKey))
                .sorted(Comparator.comparing(WorkflowJoinArrival::arrivedAt)
                        .thenComparing(WorkflowJoinArrival::edgeKey))
                .toList();
    }

    @Override
    public synchronized Optional<WorkflowJoinSnapshot> findJoinSnapshotForUpdate(
            Long tenantId,
            Long instanceId,
            String joinActivationKey
    ) {
        return Optional.ofNullable(joinSnapshots.get(joinSnapshotKey(tenantId, instanceId, joinActivationKey)));
    }

    @Override
    public synchronized List<WorkflowJoinSnapshot> findJoinSnapshots(Long tenantId, Long instanceId) {
        return joinSnapshots.values().stream()
                .filter(snapshot -> snapshot.tenantId().equals(tenantId))
                .filter(snapshot -> snapshot.workflowInstanceId().equals(instanceId))
                .sorted(Comparator.comparing(WorkflowJoinSnapshot::frozenAt)
                        .thenComparing(WorkflowJoinSnapshot::id))
                .toList();
    }

    @Override
    public synchronized List<WorkflowBranchSnapshot> findBranchSnapshots(Long tenantId, Long instanceId) {
        return branchSnapshots.values().stream()
                .filter(snapshot -> snapshot.tenantId().equals(tenantId))
                .filter(snapshot -> snapshot.workflowInstanceId().equals(instanceId))
                .sorted(Comparator.comparing(WorkflowBranchSnapshot::createdAt)
                        .thenComparing(WorkflowBranchSnapshot::id))
                .toList();
    }

    @Override
    public synchronized Optional<WorkflowApprovalTask> findApprovalTaskForUpdate(Long tenantId, Long nodeRunId) {
        return approvalTasks.values().stream()
                .filter(task -> task.tenantId().equals(tenantId))
                .filter(task -> task.nodeRunId().equals(nodeRunId))
                .findFirst();
    }

    @Override
    public synchronized List<WorkflowApprovalTask> findDueApprovalTasks(
            Long tenantId,
            Long instanceId,
            Instant now,
            int limit
    ) {
        if (limit < 1) {
            return List.of();
        }
        return approvalTasks.values().stream()
                .filter(task -> task.tenantId().equals(tenantId))
                .filter(task -> task.workflowInstanceId().equals(instanceId))
                .filter(task -> task.status() == WorkflowApprovalTaskStatus.ACTIVE)
                .filter(task -> !task.deadlineAt().isAfter(now))
                .sorted(Comparator.comparing(WorkflowApprovalTask::deadlineAt)
                        .thenComparing(WorkflowApprovalTask::id))
                .limit(limit)
                .toList();
    }

    @Override
    public synchronized List<WorkflowApprovalTask> findApprovalTasks(Long tenantId, Long instanceId) {
        return approvalTasks.values().stream()
                .filter(task -> task.tenantId().equals(tenantId))
                .filter(task -> task.workflowInstanceId().equals(instanceId))
                .sorted(Comparator.comparing(WorkflowApprovalTask::createdAt)
                        .thenComparing(WorkflowApprovalTask::id))
                .toList();
    }

    @Override
    public synchronized Optional<WorkflowApprovalDecision> findApprovalDecisionByActor(
            Long tenantId,
            Long approvalTaskId,
            String deciderType,
            String deciderId
    ) {
        return approvalDecisions.values().stream()
                .filter(decision -> decision.tenantId().equals(tenantId))
                .filter(decision -> decision.approvalTaskId().equals(approvalTaskId))
                .filter(decision -> decision.deciderType().equals(deciderType))
                .filter(decision -> decision.deciderId().equals(deciderId))
                .findFirst();
    }

    @Override
    public synchronized List<WorkflowApprovalDecision> findApprovalDecisions(Long tenantId, Long approvalTaskId) {
        return approvalDecisions.values().stream()
                .filter(decision -> decision.tenantId().equals(tenantId))
                .filter(decision -> decision.approvalTaskId().equals(approvalTaskId))
                .sorted(Comparator.comparing(WorkflowApprovalDecision::decidedAt)
                        .thenComparing(WorkflowApprovalDecision::id))
                .toList();
    }

    @Override
    public synchronized List<WorkflowRunEvent> findEvents(Long tenantId, Long instanceId) {
        return events.stream()
                .filter(event -> event.tenantId().equals(tenantId))
                .filter(event -> event.workflowInstanceId().equals(instanceId))
                .sorted(Comparator.comparingLong(WorkflowRunEvent::sequence))
                .toList();
    }

    @Override
    public synchronized List<WorkflowNodeAttempt> findAttempts(Long tenantId, Long instanceId) {
        return attempts.values().stream()
                .filter(attempt -> attempt.tenantId().equals(tenantId))
                .filter(attempt -> attempt.workflowInstanceId().equals(instanceId))
                .sorted(Comparator.comparing(WorkflowNodeAttempt::nodeRunId)
                        .thenComparing(WorkflowNodeAttempt::attemptNo)
                        .thenComparing(WorkflowNodeAttempt::id))
                .toList();
    }

    @Override
    public synchronized List<WorkflowToken> findTokens(Long tenantId, Long instanceId) {
        return tokens.values().stream()
                .filter(token -> token.tenantId().equals(tenantId))
                .filter(token -> token.workflowInstanceId().equals(instanceId))
                .sorted(Comparator.comparing(WorkflowToken::createdAt)
                        .thenComparing(WorkflowToken::id))
                .toList();
    }

    @Override
    public synchronized List<WorkflowSignalSubscription> findSignalSubscriptions(Long tenantId, Long instanceId) {
        return signalSubscriptions.values().stream()
                .filter(subscription -> subscription.tenantId().equals(tenantId))
                .filter(subscription -> subscription.workflowInstanceId().equals(instanceId))
                .sorted(Comparator.comparing(WorkflowSignalSubscription::createdAt)
                        .thenComparing(WorkflowSignalSubscription::id))
                .toList();
    }

    @Override
    public synchronized void insertNodeRun(WorkflowNodeRun nodeRun) {
        nodeRuns.put(nodeRun.id(), nodeRun);
    }

    @Override
    public synchronized void insertAttempt(WorkflowNodeAttempt attempt) {
        attempts.put(attempt.id(), attempt);
    }

    @Override
    public synchronized void updateNodeRun(WorkflowNodeRun nodeRun) {
        nodeRuns.put(nodeRun.id(), nodeRun);
    }

    @Override
    public synchronized void updateAttempt(WorkflowNodeAttempt attempt) {
        attempts.put(attempt.id(), attempt);
    }

    @Override
    public synchronized int nextAttemptNo(Long tenantId, Long nodeRunId) {
        return attempts.values().stream()
                .filter(attempt -> attempt.tenantId().equals(tenantId))
                .filter(attempt -> attempt.nodeRunId().equals(nodeRunId))
                .mapToInt(WorkflowNodeAttempt::attemptNo)
                .max()
                .orElse(0) + 1;
    }

    public synchronized WorkflowNodeAttempt createAttemptForReadyNode(Long tenantId, Long instanceId, String nodeKey) {
        WorkflowNodeRun nodeRun = findReadyNodeRuns(tenantId, instanceId).stream()
                .filter(candidate -> candidate.nodeKey().equals(nodeKey))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Ready node run not found: " + nodeKey));
        int attemptNo = nextAttemptNo(tenantId, nodeRun.id());
        Instant startedAt = nodeRun.readyAt() == null ? nodeRun.createdAt() : nodeRun.readyAt();
        WorkflowNodeAttempt attempt = new WorkflowNodeAttempt(nextId(),
                tenantId,
                instanceId,
                nodeRun.id(),
                attemptNo,
                WorkflowNodeAttemptStatus.RUNNING,
                nodeRun.nodeType().name(),
                nodeRun.nodeKey(),
                "input:" + nodeRun.id(),
                "attempt:" + nodeRun.id() + ":" + attemptNo,
                null,
                null,
                1L,
                startedAt.plusSeconds(300),
                startedAt,
                null,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                nodeRun.readyAt() == null ? Instant.EPOCH : nodeRun.readyAt(),
                nodeRun.readyAt() == null ? Instant.EPOCH : nodeRun.readyAt(),
                0);
        insertAttempt(attempt);
        return attempt;
    }

    @Override
    public synchronized void insertToken(WorkflowToken token) {
        tokens.put(token.id(), token);
    }

    @Override
    public synchronized void updateToken(WorkflowToken token) {
        WorkflowToken current = tokens.get(token.id());
        if (current == null || !current.tenantId().equals(token.tenantId())
                || !current.workflowInstanceId().equals(token.workflowInstanceId()) || !"PENDING".equals(current.status())) {
            throw new IllegalStateException("Pending workflow token is no longer available in this instance");
        }
        tokens.put(token.id(), token);
    }

    @Override
    public synchronized void recordJoinArrival(WorkflowJoinArrival arrival) {
        joinArrivals.putIfAbsent(joinArrivalKey(arrival), arrival);
    }

    @Override
    public synchronized void insertJoinSnapshot(WorkflowJoinSnapshot snapshot) {
        joinSnapshots.putIfAbsent(
                joinSnapshotKey(snapshot.tenantId(), snapshot.workflowInstanceId(), snapshot.joinActivationKey()),
                snapshot
        );
    }

    @Override
    public synchronized void insertBranchSnapshot(WorkflowBranchSnapshot snapshot) {
        branchSnapshots.putIfAbsent(
                branchSnapshotKey(snapshot.tenantId(), snapshot.workflowInstanceId(), snapshot.branchActivationKey()),
                snapshot
        );
    }

    @Override
    public synchronized void insertApprovalTask(WorkflowApprovalTask task) {
        approvalTasks.put(task.id(), task);
    }

    @Override
    public synchronized void updateApprovalTask(WorkflowApprovalTask task) {
        approvalTasks.put(task.id(), task);
    }

    @Override
    public synchronized void insertApprovalDecision(WorkflowApprovalDecision decision) {
        approvalDecisions.putIfAbsent(approvalDecisionKey(decision), decision);
    }

    @Override
    public synchronized void saveSignalMessageIfAbsent(WorkflowSignalMessage message, Instant receivedAt) {
        signalMessages.putIfAbsent(signalMessageKey(
                message.tenantId(),
                message.signalType(),
                message.correlationKey(),
                message.messageId()
        ), message);
    }

    @Override
    public synchronized void insertSignalSubscription(WorkflowSignalSubscription subscription) {
        signalSubscriptions.put(subscription.id(), subscription);
    }

    @Override
    public synchronized void updateSignalSubscription(WorkflowSignalSubscription subscription) {
        signalSubscriptions.put(subscription.id(), subscription);
    }

    @Override
    public synchronized long nextEventSequence(Long tenantId, Long instanceId) {
        String key = eventKey(tenantId, instanceId);
        return eventSequences.getOrDefault(key, 0L) + 1L;
    }

    @Override
    public synchronized void appendEvent(
            Long tenantId,
            Long instanceId,
            long sequence,
            String eventType,
            Map<String, Object> payload,
            Instant occurredAt
    ) {
        eventSequences.put(eventKey(tenantId, instanceId), sequence);
        events.add(new WorkflowRunEvent(
                tenantId,
                instanceId,
                sequence,
                eventType,
                Map.copyOf(Objects.requireNonNull(payload, "payload must not be null")),
                occurredAt
        ));
    }

    private String eventKey(Long tenantId, Long instanceId) {
        return tenantId + ":" + instanceId;
    }

    private String signalMessageKey(Long tenantId, String signalType, String correlationKey, String messageId) {
        return tenantId + ":" + signalType + ":" + correlationKey + ":" + messageId;
    }

    private String joinArrivalKey(WorkflowJoinArrival arrival) {
        return arrival.tenantId() + ":"
                + arrival.workflowInstanceId() + ":"
                + arrival.joinActivationKey() + ":"
                + arrival.edgeKey();
    }

    private String joinSnapshotKey(Long tenantId, Long instanceId, String joinActivationKey) {
        return tenantId + ":" + instanceId + ":" + joinActivationKey;
    }

    private String branchSnapshotKey(Long tenantId, Long instanceId, String branchActivationKey) {
        return tenantId + ":" + instanceId + ":" + branchActivationKey;
    }

    private Long approvalDecisionKey(WorkflowApprovalDecision decision) {
        return approvalDecisions.values().stream()
                .filter(candidate -> candidate.tenantId().equals(decision.tenantId()))
                .filter(candidate -> candidate.approvalTaskId().equals(decision.approvalTaskId()))
                .filter(candidate -> candidate.deciderType().equals(decision.deciderType()))
                .filter(candidate -> candidate.deciderId().equals(decision.deciderId()))
                .map(WorkflowApprovalDecision::id)
                .findFirst()
                .orElse(decision.id());
    }

    private Optional<Instant> retryAfter(WorkflowNodeRun nodeRun) {
        Object value = nodeRun.error().get("retryAfter");
        if (!(value instanceof String text) || text.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(Instant.parse(text));
    }

    private long nextId() {
        return 900_000L + attempts.size() + 1L;
    }
}
