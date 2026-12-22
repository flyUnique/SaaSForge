package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;

import java.math.BigInteger;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

public final class WorkflowLoopConfig {

    public static final int PLATFORM_MAX_ITERATIONS = 10_000;
    public static final int PLATFORM_MAX_NODE_EXECUTIONS = 100_000;
    public static final int PLATFORM_MAX_ELAPSED_TIME_SECONDS = 31_536_000;
    private static final String MAX_ITERATIONS_CAMEL = "maxIterations";
    private static final String MAX_ITERATIONS_SNAKE = "max_iterations";
    private static final String MAX_NODE_EXECUTIONS_CAMEL = "maxNodeExecutions";
    private static final String MAX_NODE_EXECUTIONS_SNAKE = "max_node_executions";
    private static final String MAX_ELAPSED_TIME_SECONDS_CAMEL = "maxElapsedTimeSeconds";
    private static final String MAX_ELAPSED_TIME_SECONDS_SNAKE = "max_elapsed_time_seconds";

    private WorkflowLoopConfig() {
    }

    public static int requireMaxIterations(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        Object value = value(node.config(), MAX_ITERATIONS_CAMEL, MAX_ITERATIONS_SNAKE);
        if (value == null) {
            throw new IllegalArgumentException("LOOP maxIterations must be configured: " + node.nodeKey());
        }
        return parsePositiveInt(value, node.nodeKey(), "maxIterations", PLATFORM_MAX_ITERATIONS);
    }

    public static OptionalInt maxNodeExecutions(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        Object value = value(node.config(), MAX_NODE_EXECUTIONS_CAMEL, MAX_NODE_EXECUTIONS_SNAKE);
        if (value == null) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(parsePositiveInt(
                value,
                node.nodeKey(),
                "maxNodeExecutions",
                PLATFORM_MAX_NODE_EXECUTIONS
        ));
    }

    public static OptionalInt maxElapsedTimeSeconds(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        Object value = value(node.config(), MAX_ELAPSED_TIME_SECONDS_CAMEL, MAX_ELAPSED_TIME_SECONDS_SNAKE);
        if (value == null) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(parsePositiveInt(
                value,
                node.nodeKey(),
                "maxElapsedTimeSeconds",
                PLATFORM_MAX_ELAPSED_TIME_SECONDS
        ));
    }

    private static Object value(Map<String, Object> config, String camelKey, String snakeKey) {
        if (config.containsKey(snakeKey)) {
            throw new IllegalArgumentException("GRAPH LOOP uses canonical field " + camelKey);
        }
        return config.get(camelKey);
    }

    private static int parsePositiveInt(Object value, String nodeKey, String configName, int platformMax) {
        if (value instanceof Integer integer) {
            return requirePlatformLimit(requirePositive(integer, nodeKey, configName), nodeKey, configName, platformMax);
        }
        if (value instanceof Long longValue) {
            return requirePositiveIntRange(longValue, nodeKey, configName, platformMax);
        }
        if (value instanceof Short shortValue) {
            return requirePlatformLimit(
                    requirePositive(shortValue.intValue(), nodeKey, configName),
                    nodeKey,
                    configName,
                    platformMax
            );
        }
        if (value instanceof Byte byteValue) {
            return requirePlatformLimit(
                    requirePositive(byteValue.intValue(), nodeKey, configName),
                    nodeKey,
                    configName,
                    platformMax
            );
        }
        if (value instanceof BigInteger bigInteger) {
            try {
                return requirePlatformLimit(
                        requirePositive(bigInteger.intValueExact(), nodeKey, configName),
                        nodeKey,
                        configName,
                        platformMax
                );
            } catch (ArithmeticException ex) {
                throw new IllegalArgumentException("LOOP " + configName + " exceeds platform limit: " + nodeKey, ex);
            }
        }
        if (value instanceof Number) {
            throw new IllegalArgumentException("LOOP " + configName + " must be an integer: " + nodeKey);
        }
        throw new IllegalArgumentException("LOOP " + configName + " must be an integer: " + nodeKey);
    }

    private static int requirePositiveIntRange(long value, String nodeKey, String configName, int platformMax) {
        if (value < 1) {
            throw new IllegalArgumentException("LOOP " + configName + " must be positive: " + nodeKey);
        }
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("LOOP " + configName + " exceeds platform limit: " + nodeKey);
        }
        return requirePlatformLimit(
                requirePositive((int) value, nodeKey, configName),
                nodeKey,
                configName,
                platformMax
        );
    }

    private static int requirePositive(int value, String nodeKey, String configName) {
        if (value < 1) {
            throw new IllegalArgumentException("LOOP " + configName + " must be positive: " + nodeKey);
        }
        return value;
    }

    private static int requirePlatformLimit(int value, String nodeKey, String configName, int platformMax) {
        if (value > platformMax) {
            throw new IllegalArgumentException("LOOP " + configName + " exceeds platform limit: " + nodeKey);
        }
        return value;
    }
}
