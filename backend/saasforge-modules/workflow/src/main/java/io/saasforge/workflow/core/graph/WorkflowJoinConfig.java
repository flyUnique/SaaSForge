package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;

import java.math.BigInteger;
import java.util.Locale;
import java.util.Objects;

public final class WorkflowJoinConfig {

    private static final String JOIN_MODE_CAMEL = "joinMode";
    private static final String JOIN_MODE_SNAKE = "join_mode";
    private static final String REQUIRED_ARRIVALS_CAMEL = "requiredArrivals";
    private static final String REQUIRED_ARRIVALS_SNAKE = "required_arrivals";

    private WorkflowJoinConfig() {
    }

    public static Settings resolve(WorkflowNodeTemplate node, int incomingEdgeCount) {
        Objects.requireNonNull(node, "node must not be null");
        if (node.config().containsKey(JOIN_MODE_SNAKE) || node.config().containsKey(REQUIRED_ARRIVALS_SNAKE)) {
            throw new IllegalArgumentException("JOIN uses joinMode and requiredArrivals only: " + node.nodeKey());
        }
        if (incomingEdgeCount < 1) {
            throw new IllegalArgumentException("JOIN must have incoming edges: " + node.nodeKey());
        }
        JoinMode joinMode = parseJoinMode(node);
        int requiredArrivals = switch (joinMode) {
            case ALL -> incomingEdgeCount;
            case ANY -> 1;
            case N_OF -> requireRequiredArrivals(node);
        };
        if (requiredArrivals > incomingEdgeCount) {
            throw new IllegalArgumentException(
                    "JOIN requiredArrivals cannot exceed incoming edges: " + node.nodeKey()
            );
        }
        return new Settings(joinMode, requiredArrivals);
    }

    private static JoinMode parseJoinMode(WorkflowNodeTemplate node) {
        Object value = node.config().get(JOIN_MODE_CAMEL);
        if (value == null) {
            return JoinMode.ALL;
        }
        if (!(value instanceof String text) || text.isBlank()) {
            throw unsupportedJoinMode(node.nodeKey());
        }
        try {
            return JoinMode.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw unsupportedJoinMode(node.nodeKey());
        }
    }

    private static IllegalArgumentException unsupportedJoinMode(String nodeKey) {
        return new IllegalArgumentException("JOIN joinMode must be one of ALL, ANY or N_OF: " + nodeKey);
    }

    private static int requireRequiredArrivals(WorkflowNodeTemplate node) {
        Object value = node.config().get(REQUIRED_ARRIVALS_CAMEL);
        if (value == null) {
            throw new IllegalArgumentException("JOIN requiredArrivals must be configured: " + node.nodeKey());
        }
        return parsePositiveInt(value, node.nodeKey());
    }

    private static int parsePositiveInt(Object value, String nodeKey) {
        if (value instanceof Integer integer) {
            return requirePositive(integer, nodeKey);
        }
        if (value instanceof Long longValue) {
            return requirePositiveIntRange(longValue, nodeKey);
        }
        if (value instanceof Short shortValue) {
            return requirePositive(shortValue.intValue(), nodeKey);
        }
        if (value instanceof Byte byteValue) {
            return requirePositive(byteValue.intValue(), nodeKey);
        }
        if (value instanceof BigInteger bigInteger) {
            try {
                return requirePositive(bigInteger.intValueExact(), nodeKey);
            } catch (ArithmeticException ex) {
                throw new IllegalArgumentException("JOIN requiredArrivals exceeds platform limit: " + nodeKey, ex);
            }
        }
        if (value instanceof Number) {
            throw new IllegalArgumentException("JOIN requiredArrivals must be an integer: " + nodeKey);
        }
        throw new IllegalArgumentException("JOIN requiredArrivals must be an integer: " + nodeKey);
    }

    private static int requirePositiveIntRange(long value, String nodeKey) {
        if (value < 1) {
            throw new IllegalArgumentException("JOIN requiredArrivals must be positive: " + nodeKey);
        }
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("JOIN requiredArrivals exceeds platform limit: " + nodeKey);
        }
        return requirePositive((int) value, nodeKey);
    }

    private static int requirePositive(int value, String nodeKey) {
        if (value < 1) {
            throw new IllegalArgumentException("JOIN requiredArrivals must be positive: " + nodeKey);
        }
        return value;
    }

    public enum JoinMode {
        ALL,
        ANY,
        N_OF
    }

    public record Settings(
            JoinMode joinMode,
            int requiredArrivals
    ) {
        public Settings {
            Objects.requireNonNull(joinMode, "joinMode must not be null");
            if (requiredArrivals < 1) {
                throw new IllegalArgumentException("requiredArrivals must be positive");
            }
        }
    }
}
