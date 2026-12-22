package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public final class WorkflowLoopOutputConfig {

    private static final String OUTPUT_STRATEGY_CAMEL = "outputStrategy";
    private static final String OUTPUT_STRATEGY_SNAKE = "output_strategy";
    private static final String REDUCER_KEY_CAMEL = "reducerKey";
    private static final String REDUCER_KEY_SNAKE = "reducer_key";
    private static final String REDUCER_CONFIG_CAMEL = "reducerConfig";
    private static final String REDUCER_CONFIG_SNAKE = "reducer_config";

    private WorkflowLoopOutputConfig() {
    }

    public static OutputStrategy resolve(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        Object value = value(node.config(), OUTPUT_STRATEGY_CAMEL, OUTPUT_STRATEGY_SNAKE);
        if (value == null) {
            return OutputStrategy.LAST;
        }
        if (!(value instanceof String text) || text.isBlank()) {
            throw unsupported(node.nodeKey());
        }
        try {
            return OutputStrategy.valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw unsupported(node.nodeKey());
        }
    }

    public static String reducerKey(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        Object value = value(node.config(), REDUCER_KEY_CAMEL, REDUCER_KEY_SNAKE);
        if (!(value instanceof String text) || text.isBlank()) {
            return null;
        }
        return text.trim();
    }

    public static Map<String, Object> reducerConfig(WorkflowNodeTemplate node) {
        Objects.requireNonNull(node, "node must not be null");
        Object value = value(node.config(), REDUCER_CONFIG_CAMEL, REDUCER_CONFIG_SNAKE);
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> rawMap)) {
            throw new IllegalArgumentException("LOOP reducerConfig must be an object: " + node.nodeKey());
        }
        Map<String, Object> copied = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new IllegalArgumentException("LOOP reducerConfig key must be a string: " + node.nodeKey());
            }
            copied.put(key, entry.getValue());
        }
        return Map.copyOf(copied);
    }

    private static IllegalArgumentException unsupported(String nodeKey) {
        return new IllegalArgumentException("LOOP outputStrategy must be one of LAST, COLLECT or REDUCE: " + nodeKey);
    }

    private static Object value(Map<String, Object> config, String camelKey, String snakeKey) {
        if (config.containsKey(snakeKey)) {
            throw new IllegalArgumentException("GRAPH LOOP uses canonical field " + camelKey);
        }
        return config.get(camelKey);
    }

    public enum OutputStrategy {
        LAST,
        COLLECT,
        REDUCE
    }
}
