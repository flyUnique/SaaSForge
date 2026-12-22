package io.saasforge.app.workflow.application;

import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.runtime.WorkflowApprovalDecision;
import io.saasforge.workflow.core.runtime.WorkflowApprovalTask;
import io.saasforge.workflow.core.runtime.WorkflowBranchSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowJoinSnapshot;
import io.saasforge.workflow.core.runtime.WorkflowNodeAttempt;
import io.saasforge.workflow.core.runtime.WorkflowNodeRun;
import io.saasforge.workflow.core.runtime.WorkflowNodeRunStatus;
import io.saasforge.workflow.core.runtime.WorkflowRunEvent;
import io.saasforge.workflow.core.runtime.WorkflowToken;
import io.saasforge.workflow.core.signal.WorkflowSignalSubscription;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record WorkflowRunRuntime(
        WorkflowInstance run,
        List<WorkflowNodeRun> nodeRuns,
        List<WorkflowNodeAttempt> attempts,
        List<WorkflowToken> tokens,
        List<WorkflowSignalSubscription> signalSubscriptions,
        List<WorkflowRunEvent> events,
        List<WorkflowApprovalTask> approvalTasks,
        List<WorkflowApprovalDecision> approvalDecisions,
        List<WorkflowJoinSnapshot> joinSnapshots,
        List<WorkflowBranchSnapshot> branchSnapshots,
        Summary summary,
        Map<Long, List<String>> allowedApprovalActions,
        boolean nodeRunsTruncated
) {

    public WorkflowRunRuntime {
        Objects.requireNonNull(run, "run must not be null");
        nodeRuns = List.copyOf(Objects.requireNonNull(nodeRuns, "nodeRuns must not be null"));
        attempts = List.copyOf(Objects.requireNonNull(attempts, "attempts must not be null"));
        tokens = List.copyOf(Objects.requireNonNull(tokens, "tokens must not be null"));
        signalSubscriptions = List.copyOf(Objects.requireNonNull(
                signalSubscriptions,
                "signalSubscriptions must not be null"
        ));
        events = List.copyOf(Objects.requireNonNull(events, "events must not be null"));
        approvalTasks = List.copyOf(Objects.requireNonNull(approvalTasks, "approvalTasks must not be null"));
        approvalDecisions = List.copyOf(Objects.requireNonNull(
                approvalDecisions,
                "approvalDecisions must not be null"
        ));
        joinSnapshots = List.copyOf(Objects.requireNonNull(joinSnapshots, "joinSnapshots must not be null"));
        branchSnapshots = List.copyOf(Objects.requireNonNull(
                branchSnapshots,
                "branchSnapshots must not be null"
        ));
        summary = Objects.requireNonNull(summary, "summary must not be null");
    }

    public static WorkflowRunRuntime from(
            WorkflowInstance run,
            List<WorkflowNodeRun> nodeRuns,
            List<WorkflowNodeAttempt> attempts,
            List<WorkflowToken> tokens,
            List<WorkflowSignalSubscription> signalSubscriptions,
            List<WorkflowRunEvent> events
    ) {
        return from(run, nodeRuns, attempts, tokens, signalSubscriptions, events, List.of(), List.of(), List.of());
    }

    public static WorkflowRunRuntime from(
            WorkflowInstance run,
            List<WorkflowNodeRun> nodeRuns,
            List<WorkflowNodeAttempt> attempts,
            List<WorkflowToken> tokens,
            List<WorkflowSignalSubscription> signalSubscriptions,
            List<WorkflowRunEvent> events,
            List<WorkflowApprovalTask> approvalTasks,
            List<WorkflowApprovalDecision> approvalDecisions,
            List<WorkflowJoinSnapshot> joinSnapshots
    ) {
        return from(
                run,
                nodeRuns,
                attempts,
                tokens,
                signalSubscriptions,
                events,
                approvalTasks,
                approvalDecisions,
                joinSnapshots,
                List.of()
        );
    }

    public static WorkflowRunRuntime from(
            WorkflowInstance run,
            List<WorkflowNodeRun> nodeRuns,
            List<WorkflowNodeAttempt> attempts,
            List<WorkflowToken> tokens,
            List<WorkflowSignalSubscription> signalSubscriptions,
            List<WorkflowRunEvent> events,
            List<WorkflowApprovalTask> approvalTasks,
            List<WorkflowApprovalDecision> approvalDecisions,
            List<WorkflowJoinSnapshot> joinSnapshots,
            List<WorkflowBranchSnapshot> branchSnapshots
    ) {
        return new WorkflowRunRuntime(
                run,
                nodeRuns,
                attempts,
                tokens,
                signalSubscriptions,
                events,
                approvalTasks,
                approvalDecisions,
                joinSnapshots,
                branchSnapshots,
                Summary.from(nodeRuns, attempts, tokens, signalSubscriptions), Map.of(), false
        );
    }

    public WorkflowRunRuntime withActions(Map<Long, List<String>> actions, boolean truncated) {
        return new WorkflowRunRuntime(run, nodeRuns, attempts, tokens, signalSubscriptions, events,
                approvalTasks, approvalDecisions, joinSnapshots, branchSnapshots, summary, Map.copyOf(actions), truncated);
    }

    public WorkflowRunRuntime withCounts(Map<String, Map<String, Long>> counts, java.time.Instant nextWakeup) {
        Map<String, Long> nodes = counts.getOrDefault("nodes", Map.of());
        Summary aggregate = new Summary(nodes, counts.getOrDefault("attempts", Map.of()),
                counts.getOrDefault("tokens", Map.of()), counts.getOrDefault("signals", Map.of()),
                nodes.getOrDefault("READY", 0L) > 0, nodes.getOrDefault("RUNNING", 0L) > 0,
                nodes.getOrDefault("WAITING_SIGNAL", 0L) + nodes.getOrDefault("WAITING_TIMER", 0L) + nodes.getOrDefault("WAITING_APPROVAL", 0L) > 0,
                nodes.getOrDefault("RETRY_SCHEDULED", 0L) > 0, nextWakeup);
        return new WorkflowRunRuntime(run, nodeRuns, attempts, tokens, signalSubscriptions, events,
                approvalTasks, approvalDecisions, joinSnapshots, branchSnapshots, aggregate, allowedApprovalActions, nodeRunsTruncated);
    }

    public String waitReason() {
        if (run.status() != io.saasforge.workflow.core.WorkflowInstanceStatus.ACTIVE) { return run.status().name(); }
        if (summary.nodeRunStatusCounts().getOrDefault("FAILED", 0L) > 0) { return "FAILED"; }
        if (summary.nodeRunStatusCounts().getOrDefault("WAITING_APPROVAL", 0L) > 0) { return "WAITING_APPROVAL"; }
        if (summary.nodeRunStatusCounts().getOrDefault("WAITING_TIMER", 0L) > 0) { return "WAITING_TIMER"; }
        if (summary.nodeRunStatusCounts().getOrDefault("WAITING_SIGNAL", 0L) > 0) { return "WAITING_SIGNAL"; }
        if (summary.hasRetryScheduledNode()) { return "RETRY_SCHEDULED"; }
        if (nodeRuns.stream().anyMatch(node -> node.nodeType() == io.saasforge.workflow.core.graph.WorkflowNodeType.FORM
                && node.status() == WorkflowNodeRunStatus.READY)) { return "WAITING_FORM"; }
        if (summary.hasRunningNode()) { return "RUNNING"; }
        return summary.hasReadyNode() ? "READY" : "WAITING_BRANCH";
    }

    public java.time.Instant nextWakeupAt() {
        if (run.status() != io.saasforge.workflow.core.WorkflowInstanceStatus.ACTIVE
                || summary.nodeRunStatusCounts().getOrDefault("FAILED", 0L) > 0) { return null; }
        if (summary.nextWakeupAt() != null) { return summary.nextWakeupAt(); }
        return nodeRuns.stream().filter(node -> node.completedAt() == null).map(node -> {
            if (node.deadlineAt() != null) { return node.deadlineAt(); }
            Object retry = node.error().get("retryAfter");
            return retry instanceof String value ? java.time.Instant.parse(value) : null;
        }).filter(Objects::nonNull).min(java.util.Comparator.naturalOrder()).orElse(null);
    }

    public record Summary(
            Map<String, Long> nodeRunStatusCounts,
            Map<String, Long> attemptStatusCounts,
            Map<String, Long> tokenStatusCounts,
            Map<String, Long> signalSubscriptionStatusCounts,
            boolean hasReadyNode,
            boolean hasRunningNode,
            boolean hasWaitingNode,
            boolean hasRetryScheduledNode,
            java.time.Instant nextWakeupAt
    ) {

        public Summary {
            nodeRunStatusCounts = Map.copyOf(Objects.requireNonNull(
                    nodeRunStatusCounts,
                    "nodeRunStatusCounts must not be null"
            ));
            attemptStatusCounts = Map.copyOf(Objects.requireNonNull(
                    attemptStatusCounts,
                    "attemptStatusCounts must not be null"
            ));
            tokenStatusCounts = Map.copyOf(Objects.requireNonNull(
                    tokenStatusCounts,
                    "tokenStatusCounts must not be null"
            ));
            signalSubscriptionStatusCounts = Map.copyOf(Objects.requireNonNull(
                    signalSubscriptionStatusCounts,
                    "signalSubscriptionStatusCounts must not be null"
            ));
        }

        private static Summary from(
                List<WorkflowNodeRun> nodeRuns,
                List<WorkflowNodeAttempt> attempts,
                List<WorkflowToken> tokens,
                List<WorkflowSignalSubscription> signalSubscriptions
        ) {
            return new Summary(
                    countNodeRunStatuses(nodeRuns),
                    countStrings(attempts.stream()
                            .map(attempt -> attempt.status().name())
                            .toList()),
                    countStrings(tokens.stream()
                            .map(WorkflowToken::status)
                            .toList()),
                    countStrings(signalSubscriptions.stream()
                            .map(WorkflowSignalSubscription::status)
                            .toList()),
                    nodeRuns.stream().anyMatch(nodeRun -> nodeRun.status() == WorkflowNodeRunStatus.READY),
                    nodeRuns.stream().anyMatch(nodeRun -> nodeRun.status() == WorkflowNodeRunStatus.RUNNING),
                    nodeRuns.stream().anyMatch(WorkflowRunRuntime.Summary::waiting),
                    nodeRuns.stream().anyMatch(nodeRun -> nodeRun.status() == WorkflowNodeRunStatus.RETRY_SCHEDULED), null
            );
        }

        private static Map<String, Long> countNodeRunStatuses(List<WorkflowNodeRun> nodeRuns) {
            return countStrings(nodeRuns.stream()
                    .map(nodeRun -> nodeRun.status().name())
                    .toList());
        }

        private static Map<String, Long> countStrings(List<String> values) {
            Map<String, Long> counts = new LinkedHashMap<>();
            for (String value : values) {
                counts.merge(value, 1L, Long::sum);
            }
            return Map.copyOf(counts);
        }

        private static boolean waiting(WorkflowNodeRun nodeRun) {
            return nodeRun.status() == WorkflowNodeRunStatus.WAITING_SIGNAL
                    || nodeRun.status() == WorkflowNodeRunStatus.WAITING_TIMER
                    || nodeRun.status() == WorkflowNodeRunStatus.WAITING_APPROVAL;
        }
    }
}
