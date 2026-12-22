package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.signal.WorkflowSignalMessage;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowRuntimeTransactions;
import io.saasforge.workflow.port.graph.WorkflowGraphRunRepository;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class WorkflowSignalService {

    private static final int SIGNAL_MAX_CONTROL_STEPS = 100;

    public enum OwnedOutcome { SUCCEEDED, FAILED, UNKNOWN }

    private final WorkflowInstanceRepository instanceRepository;
    private final WorkflowGraphRunRepository graphRepository;
    private final GraphWorkflowEngine graphWorkflowEngine;
    private final Clock clock;
    private final WorkflowRuntimeTransactions transactions;

    public WorkflowSignalService(WorkflowInstanceRepository instanceRepository, WorkflowGraphRunRepository graphRepository,
            GraphWorkflowEngine graphWorkflowEngine, Clock clock, WorkflowRuntimeTransactions transactions) {
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.graphRepository = Objects.requireNonNull(graphRepository, "graphRepository must not be null");
        this.graphWorkflowEngine = Objects.requireNonNull(graphWorkflowEngine, "graphWorkflowEngine must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public void receiveSignal(WorkflowSignalMessage message) {
        Objects.requireNonNull(message, "message must not be null");
        graphRepository.saveSignalMessageIfAbsent(
                message,
                clock.instant()
        );
    }

    public WorkflowInstance consumeSignal(
            Long tenantId,
            String signalType,
            String correlationKey,
            String messageId
    ) {
        return consumeSignal(tenantId, null, signalType, correlationKey, messageId);
    }

    public WorkflowInstance consumeSignal(
            Long tenantId,
            Long workflowInstanceId,
            String signalType,
            String correlationKey,
            String messageId
    ) {
        return transactions.required(() -> consumeSignalInTransaction(tenantId, workflowInstanceId,
                signalType, correlationKey, messageId));
    }

    /** Only an internal owner may supply a terminal receipt for its exact accepted subscription. */
    public boolean completeOwned(WorkflowSignalMessage message, Long instanceId, Long subscriptionId,
            Long nodeRunId, Long attemptId, Long fence, OwnedOutcome outcome, String safeCode) {
        if (outcome == null || safeCode == null || !safeCode.matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw new IllegalArgumentException("Owned signal identity and outcome code required");
        }
        return transactions.required(() -> {
            var tenantId = message.tenantId();
            var instance = instanceRepository.findByIdForUpdate(tenantId, instanceId).orElse(null);
            if (instance == null || !instance.sourceAppId().equals(message.sourceAppId())) {
                return false;
            }
            var subscription = graphRepository.findOwnedSignalSubscription(tenantId, subscriptionId, true).orElse(null);
            if (subscription == null || !subscription.owned() || !subscription.id().equals(subscriptionId)
                    || !subscription.signalType().equals(message.signalType())
                    || !subscription.correlationKey().equals(message.correlationKey())
                    || !subscription.workflowInstanceId().equals(instanceId)
                    || !subscription.nodeRunId().equals(nodeRunId)
                    || !subscription.sourceAppId().equals(instance.sourceAppId())) {
                return false;
            }
            graphRepository.saveOwnedSignalMessageIfAbsent(subscription.id(), message, clock.instant());
            if (subscription.consumed() || instance.status() != WorkflowInstanceStatus.ACTIVE
                    || !"WAITING".equals(subscription.status())) {
                return false;
            }
            var run = graphRepository.findNodeRunForUpdate(tenantId, nodeRunId).orElse(null);
            var now = clock.instant();
            if (run == null || !run.workflowInstanceId().equals(instanceId)
                    || run.status() != WorkflowNodeRunStatus.WAITING_SIGNAL
                    || !graphWorkflowEngine.completeOwnedSignalWait(instance, run, subscription.successPort(), attemptId,
                            fence, message.signalType(), message.correlationKey(), outcome, safeCode, message.payload(),
                            message.occurredAt(), now)) {
                return false;
            }
            graphRepository.updateSignalSubscription(consumedSubscription(subscription, message.messageId(), now));
            appendEvent(instance, "SIGNAL_CONSUMED", Map.of("nodeKey", run.nodeKey(), "messageId", message.messageId()), now);
            // The owner schedules graph continuation with this commit. A downstream mapping cannot roll back the receipt.
            return true;
        });
    }

    private WorkflowInstance consumeSignalInTransaction(Long tenantId, Long workflowInstanceId,
            String signalType, String correlationKey, String messageId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        WorkflowSignalSubscription routing = graphRepository.findSignalSubscription(tenantId, signalType, correlationKey)
                .orElseThrow(() -> new IllegalStateException("Workflow signal subscription not found: " + signalType));
        if (workflowInstanceId != null && !workflowInstanceId.equals(routing.workflowInstanceId())) {
            throw new IllegalStateException("Workflow signal subscription does not belong to run");
        }
        // Every runtime mutation locks the aggregate first; locking a subscription first deadlocks with cancellation.
        WorkflowInstance instance = instanceRepository.findByIdForUpdate(tenantId, routing.workflowInstanceId())
                .orElseThrow(() -> new IllegalStateException("Workflow instance not found: " + routing.workflowInstanceId()));
        WorkflowSignalMessage message = graphRepository.findSignalMessageForUpdate(
                        tenantId,
                        signalType,
                        correlationKey,
                        messageId
                )
                .orElseThrow(() -> new IllegalStateException("Workflow signal message not found: " + messageId));
        WorkflowSignalSubscription subscription = graphRepository.findSignalSubscriptionForUpdate(
                        tenantId,
                        signalType,
                        correlationKey
                )
                .orElseThrow(() -> new IllegalStateException("Workflow signal subscription not found: " + signalType));
        if (subscription.owned() || !routing.id().equals(subscription.id())
                || !instance.instanceId().equals(subscription.workflowInstanceId())) {
            throw new IllegalStateException("Workflow signal subscription changed while locking its instance");
        }
        if (!subscription.sourceAppId().equals(message.sourceAppId())) {
            throw new IllegalStateException("Workflow signal source app mismatch");
        }
        if (!instance.sourceAppId().equals(subscription.sourceAppId())) {
            throw new IllegalStateException("Workflow signal instance app mismatch");
        }
        if (instance.status() != WorkflowInstanceStatus.ACTIVE
                || (!"WAITING".equals(subscription.status()) && !subscription.consumed())) {
            appendEvent(instance, "SIGNAL_LATE", Map.of("messageId", message.messageId()), clock.instant());
            return instance;
        }
        if (subscription.consumed()) {
            if (message.messageId().equals(subscription.consumedMessageId())) {
                return instance;
            }
            appendEvent(instance, "SIGNAL_LATE", Map.of("messageId", message.messageId()), clock.instant());
            return instance;
        }
        WorkflowNodeRun nodeRun = graphRepository.findNodeRunForUpdate(tenantId, subscription.nodeRunId())
                .orElseThrow(() -> new IllegalStateException("Workflow node run not found: " + subscription.nodeRunId()));
        if (nodeRun.status() != WorkflowNodeRunStatus.WAITING_SIGNAL) {
            appendEvent(instance, "SIGNAL_LATE", Map.of("messageId", message.messageId()), clock.instant());
            return instance;
        }
        Instant now = clock.instant();
        if (!graphWorkflowEngine.completeSignalWait(instance, nodeRun, subscription.successPort(), message.payload(), now)) {
            appendEvent(instance, "SIGNAL_LATE", Map.of("messageId", message.messageId()), now);
            return instanceRepository.findById(tenantId, instance.instanceId()).orElse(instance);
        }
        graphRepository.updateSignalSubscription(consumedSubscription(subscription, message.messageId(), now));
        appendEvent(
                instance,
                "SIGNAL_CONSUMED",
                Map.of("nodeKey", nodeRun.nodeKey(), "messageId", message.messageId()),
                now
        );
        graphWorkflowEngine.advanceControls(tenantId, subscription.workflowInstanceId(), SIGNAL_MAX_CONTROL_STEPS);
        return instanceRepository.findById(tenantId, subscription.workflowInstanceId())
                .orElse(instance);
    }

    private WorkflowSignalSubscription consumedSubscription(
            WorkflowSignalSubscription subscription,
            String messageId,
            Instant now
    ) {
        return new WorkflowSignalSubscription(
                subscription.id(),
                subscription.sourceAppId(),
                subscription.tenantId(),
                subscription.workflowInstanceId(),
                subscription.nodeRunId(),
                subscription.signalType(),
                subscription.correlationKey(),
                subscription.successPort(),
                "CONSUMED",
                messageId,
                subscription.createdAt(),
                now,
                now,
                subscription.versionNo() + 1,
                subscription.owned()
        );
    }

    private void appendEvent(WorkflowInstance instance, String eventType, Map<String, Object> payload, Instant now) {
        long sequence = graphRepository.nextEventSequence(instance.tenantId(), instance.instanceId());
        graphRepository.appendEvent(instance.tenantId(), instance.instanceId(), sequence, eventType, payload, now);
    }
}
