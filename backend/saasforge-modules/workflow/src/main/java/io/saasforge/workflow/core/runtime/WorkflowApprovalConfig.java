package io.saasforge.workflow.core.runtime;

import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.condition.WorkflowConditionValues;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** One approval definition consumed by publishing, activation and action presentation. */
public record WorkflowApprovalConfig(Map<String, Object> policy, Map<String, Object> assigneePolicy,
                                     DeadlineMode deadlineMode, Long seconds, Instant at, String timeoutPort) {
    public enum DeadlineMode { RELATIVE, ABSOLUTE }
    public static final List<String> DECISION_PORTS = List.of("approved", "rejected");

    public static WorkflowApprovalConfig parse(Map<String, Object> config) {
        if (!Set.of("policy", "assigneePolicy", "deadline", "timeoutPort").containsAll(config.keySet())) {
            throw new IllegalArgumentException("Unknown APPROVAL configuration field");
        }
        Map<String, Object> policy = object(config.get("policy"), "policy");
        Map<String, Object> assignee = object(config.get("assigneePolicy"), "assigneePolicy");
        WorkflowApprovalPolicy.resolve(policy, assignee);
        Map<String, Object> deadline = object(config.get("deadline"), "deadline");
        DeadlineMode mode;
        try {
            mode = DeadlineMode.valueOf((String) deadline.get("mode"));
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("APPROVAL deadline mode must be RELATIVE or ABSOLUTE", ex);
        }
        Set<String> deadlineKeys = mode == DeadlineMode.RELATIVE ? Set.of("mode", "seconds") : Set.of("mode", "at");
        if (!deadline.keySet().equals(deadlineKeys)) {
            throw new IllegalArgumentException("APPROVAL deadline fields must match its mode");
        }
        Long seconds = null;
        Instant at = null;
        if (mode == DeadlineMode.RELATIVE) {
            seconds = WorkflowConditionValues.integer(deadline.get("seconds"));
            if (seconds < 1 || seconds > 31_536_000) {
                throw new IllegalArgumentException("APPROVAL deadline seconds must be between 1 and 31536000");
            }
        } else {
            try {
                at = OffsetDateTime.parse((String) deadline.get("at")).toInstant();
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException("APPROVAL absolute deadline must include a UTC offset", ex);
            }
        }
        String timeoutPort = null;
        if (config.containsKey("timeoutPort")) {
            if (!"timeout".equals(config.get("timeoutPort"))) {
                throw new IllegalArgumentException("APPROVAL timeoutPort must be timeout");
            }
            timeoutPort = "timeout";
        }
        return new WorkflowApprovalConfig(policy, assignee, mode, seconds, at, timeoutPort);
    }

    public Instant deadlineAt(Instant activatedAt) {
        return deadlineMode == DeadlineMode.RELATIVE ? activatedAt.plusSeconds(seconds) : at;
    }

    public Map<String, Object> decisionSchema() { return Map.of("ports", DECISION_PORTS); }

    private static Map<String, Object> object(Object value, String field) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("APPROVAL " + field + " must be an object");
        }
        return JsonValues.immutableJsonMap(map, field);
    }
}
