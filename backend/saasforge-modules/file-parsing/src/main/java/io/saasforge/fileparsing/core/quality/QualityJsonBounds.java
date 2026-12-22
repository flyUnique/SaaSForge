package io.saasforge.fileparsing.core.quality;

import tools.jackson.databind.JsonNode;

import java.util.Set;

public final class QualityJsonBounds {
    private QualityJsonBounds() { }

    public static void requireObject(JsonNode node, Set<String> keys) {
        if (node == null || !node.isObject() || node.properties().stream().anyMatch(entry -> !keys.contains(entry.getKey()))) {
            throw new IllegalArgumentException("quality configuration contains unknown fields or must be an object");
        }
    }

    public static void requireBounded(JsonNode node, int maximumDepth, int maximumNodes, int maximumChars) {
        new Budget(maximumDepth, maximumNodes, maximumChars).add(node, 0);
    }

    /** One cumulative traversal budget, including children added by saasforge normalization. */
    public static final class Budget {
        private final int maximumDepth;
        private final long[] remaining;
        public Budget(int maximumDepth, int maximumNodes, int maximumChars) {
            this.maximumDepth = maximumDepth;
            this.remaining = new long[]{maximumNodes, maximumChars};
        }
        public void add(JsonNode node, int depth) {
            if (node == null) throw new IllegalArgumentException("quality JSON must be present");
            visit(node, depth, maximumDepth, remaining);
        }
    }

    private static void visit(JsonNode node, int depth, int maximumDepth, long[] remaining) {
        if (depth > maximumDepth || --remaining[0] < 0) throw new IllegalArgumentException("quality JSON node or depth budget exceeded");
        if (node.isTextual()) remaining[1] -= node.textValue().length();
        if (node.isObject()) for (var entry : node.properties()) {
            remaining[1] -= entry.getKey().length();
            visit(entry.getValue(), depth + 1, maximumDepth, remaining);
        }
        else if (node.isArray()) for (JsonNode child : node) visit(child, depth + 1, maximumDepth, remaining);
        if (remaining[1] < 0) throw new IllegalArgumentException("quality JSON text budget exceeded");
    }
}
