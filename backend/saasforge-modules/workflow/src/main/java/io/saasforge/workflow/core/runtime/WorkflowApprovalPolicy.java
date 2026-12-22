package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.condition.WorkflowConditionValues;
import io.saasforge.workflow.port.approval.WorkflowApprovalCandidateSet;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Canonical GRAPH approval policy. Votes and routing share this single decision rule. */
public final class WorkflowApprovalPolicy {
    private WorkflowApprovalPolicy() { }

    public static Settings resolve(Map<String, Object> policy, Map<String, Object> assigneePolicy) {
        Objects.requireNonNull(policy, "policy must not be null");
        Objects.requireNonNull(assigneePolicy, "assigneePolicy must not be null");
        Mode mode;
        try {
            mode = Mode.valueOf((String) policy.get("mode"));
        } catch (RuntimeException ex) {
            throw new IllegalStateException("APPROVAL policy mode must be FIRST_DECISION, ALL_APPROVE or APPROVE_QUORUM", ex);
        }
        Set<String> policyKeys = mode == Mode.APPROVE_QUORUM
                ? Set.of("mode", "requiredApprovals") : Set.of("mode");
        if (!policy.keySet().equals(policyKeys)) {
            throw new IllegalStateException("APPROVAL policy fields do not match its mode");
        }
        if (!assigneePolicy.keySet().equals(Set.of("userIds"))
                || !(assigneePolicy.get("userIds") instanceof List<?> rawIds) || rawIds.isEmpty()) {
            throw new IllegalStateException("APPROVAL requires explicit candidate userIds");
        }
        Set<String> candidates = new LinkedHashSet<>();
        for (Object rawId : rawIds) {
            if (!(rawId instanceof String id) || !id.matches("[1-9][0-9]{0,18}")) {
                throw new IllegalStateException("APPROVAL candidate userId must be a positive Long string");
            }
            try {
                Long.parseLong(id);
            } catch (NumberFormatException ex) {
                throw new IllegalStateException("APPROVAL candidate userId exceeds Long range", ex);
            }
            candidates.add("SYS_USER:" + id);
        }
        int required;
        try {
            required = switch (mode) {
                case FIRST_DECISION -> 1;
                case ALL_APPROVE -> candidates.size();
                case APPROVE_QUORUM -> WorkflowConditionValues.integer32(policy.get("requiredApprovals"));
            };
        } catch (RuntimeException ex) {
            throw new IllegalStateException("APPROVAL requiredApprovals must be an integer", ex);
        }
        if (required < 1 || required > candidates.size()) {
            throw new IllegalStateException("APPROVAL requiredApprovals must be between one and candidate count");
        }
        return new Settings(mode, required, List.copyOf(candidates));
    }

    public static boolean completed(WorkflowApprovalTask task, List<WorkflowApprovalDecision> decisions) {
        return outcome(task, decisions) != Outcome.PENDING;
    }

    public static Settings resolveCandidates(Map<String, Object> policy, List<String> candidateKeys) {
        if (candidateKeys == null || candidateKeys.stream().anyMatch(key -> key == null || !key.startsWith("SYS_USER:"))) {
            throw new IllegalStateException("APPROVAL candidates must be explicit SYS_USER identities");
        }
        return resolve(policy, Map.of("userIds", candidateKeys.stream().map(key -> key.substring(9)).toList()));
    }

    public static Outcome outcome(WorkflowApprovalTask task, List<WorkflowApprovalDecision> decisions) {
        Objects.requireNonNull(task, "task must not be null");
        Map<String, String> votes = new LinkedHashMap<>();
        decisions.stream().sorted(Comparator.comparing(WorkflowApprovalDecision::decidedAt)
                .thenComparing(WorkflowApprovalDecision::id)).forEach(decision -> {
                    if (!task.id().equals(decision.approvalTaskId())
                            || !task.tenantId().equals(decision.tenantId())
                            || !task.candidateKeys().contains(decision.deciderKey())) {
                        throw new IllegalStateException("APPROVAL vote must belong to the task and its candidates");
                    }
                    votes.putIfAbsent(decision.deciderKey(), decisionValue(decision.selectedPorts()));
                });
        if (votes.isEmpty()) { return Outcome.PENDING; }
        if (task.policyMode() == Mode.FIRST_DECISION) {
            return "approved".equals(votes.values().iterator().next()) ? Outcome.APPROVED : Outcome.REJECTED;
        }
        long approved = votes.values().stream().filter("approved"::equals).count();
        int remaining = task.candidateKeys().size() - votes.size();
        if (approved >= task.requiredApprovals()) { return Outcome.APPROVED; }
        if (approved + remaining < task.requiredApprovals()) { return Outcome.REJECTED; }
        return Outcome.PENDING;
    }

    public static void requireDecisionPorts(List<String> selectedPorts) {
        if (selectedPorts == null || selectedPorts.size() != 1
                || !("approved".equals(selectedPorts.getFirst()) || "rejected".equals(selectedPorts.getFirst()))) {
            throw new IllegalArgumentException("APPROVAL decision must select exactly approved or rejected");
        }
    }

    public static String decisionValue(List<String> selectedPorts) {
        requireDecisionPorts(selectedPorts);
        return selectedPorts.getFirst();
    }

    public static void requireCandidateAllowed(WorkflowApprovalTask task, String deciderType, String deciderId) {
        requireCandidateAllowed(task, List.of(key(deciderType, deciderId)));
    }

    public static void requireCandidateAllowed(WorkflowApprovalTask task, List<String> actorCandidateKeys) {
        if (!new WorkflowApprovalCandidateSet(task.candidateKeys()).allowsAny(actorCandidateKeys)) {
            throw new IllegalStateException("APPROVAL decider is not a configured candidate");
        }
    }

    public static String key(String deciderType, String deciderId) {
        return WorkflowRuntimeContracts.requireText(deciderType, "deciderType") + ":"
                + WorkflowRuntimeContracts.requireText(deciderId, "deciderId");
    }

    public enum Mode { FIRST_DECISION, ALL_APPROVE, APPROVE_QUORUM }

    public enum Outcome {
        PENDING, APPROVED, REJECTED;

        public List<String> selectedPorts() {
            return switch (this) {
                case PENDING -> List.of();
                case APPROVED -> List.of("approved");
                case REJECTED -> List.of("rejected");
            };
        }
    }

    public record Settings(Mode mode, int requiredApprovals, List<String> candidateKeys) {
        public Settings {
            Objects.requireNonNull(mode, "mode must not be null");
            requiredApprovals = WorkflowRuntimeContracts.requirePositive(requiredApprovals, "requiredApprovals");
            candidateKeys = WorkflowRuntimeContracts.copyList(candidateKeys, "candidateKeys");
        }
    }
}
