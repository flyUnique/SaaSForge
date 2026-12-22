package io.saasforge.workflow.core.runtime;

import io.saasforge.common.json.JsonValues;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Set;

/** Canonical WAIT definition. Relative times are always measured from the persisted activation. */
public record WorkflowWaitConfig(Mode mode, Long delaySeconds, Instant until, String signalType,
                                 Map<String, Object> inputSchema, Long timeoutSeconds, String timeoutPort) {
    public enum Mode { SIGNAL, DELAY, UNTIL }

    public static WorkflowWaitConfig parse(Map<String, Object> config) {
        if (!(config.get("wait") instanceof Map<?, ?> wait)) { throw new IllegalArgumentException("WAIT wait must be an object"); }
        Mode mode = Mode.valueOf((String) wait.get("mode"));
        Set<String> keys = switch (mode) {
            case DELAY -> Set.of("mode", "delaySeconds");
            case UNTIL -> Set.of("mode", "until");
            case SIGNAL -> Set.of("mode", "signalType", "inputSchema", "timeoutSeconds", "timeoutPort");
        };
        if (!keys.containsAll(wait.keySet())) { throw new IllegalArgumentException("Unknown WAIT configuration field"); }
        Long delay = mode == Mode.DELAY ? seconds(wait.get("delaySeconds")) : null;
        Instant until = mode == Mode.UNTIL ? OffsetDateTime.parse((String) wait.get("until")).toInstant() : null;
        String signal = mode == Mode.SIGNAL ? WorkflowRuntimeContracts.requireText((String) wait.get("signalType"), "signalType") : null;
        Map<String, Object> schema = Map.of();
        if (mode == Mode.SIGNAL) {
            if (!(wait.get("inputSchema") instanceof Map<?, ?> raw)) { throw new IllegalArgumentException("SIGNAL inputSchema must be an object"); }
            schema = JsonValues.immutableJsonMap(raw, "signal input schema");
            WorkflowSignalInputSchema.validateDefinition(schema);
        }
        Long timeout = wait.containsKey("timeoutSeconds") ? seconds(wait.get("timeoutSeconds")) : null;
        String port = wait.get("timeoutPort") == null ? null : WorkflowRuntimeContracts.requireText((String) wait.get("timeoutPort"), "timeoutPort");
        if (port != null && (timeout == null || !port.equals("timeout"))) {
            throw new IllegalArgumentException("WAIT timeoutPort requires signal timeout and must be timeout");
        }
        return new WorkflowWaitConfig(mode, delay, until, signal, schema, timeout, port);
    }

    public Instant resumeAt(Instant activationAt) {
        return switch (mode) {
            case DELAY -> activationAt.plusSeconds(delaySeconds);
            case UNTIL -> until;
            case SIGNAL -> timeoutSeconds == null ? null : activationAt.plusSeconds(timeoutSeconds);
        };
    }

    private static long seconds(Object raw) {
        if (!(raw instanceof Number number)) { throw new IllegalArgumentException("WAIT duration must be an integer"); }
        long seconds = new BigDecimal(number.toString()).longValueExact();
        if (seconds <= 0 || seconds > 31_536_000) { throw new IllegalArgumentException("WAIT duration must be between 1 and 31536000 seconds"); }
        return seconds;
    }
}
