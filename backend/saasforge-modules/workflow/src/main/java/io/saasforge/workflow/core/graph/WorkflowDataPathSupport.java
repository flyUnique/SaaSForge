package io.saasforge.workflow.core.graph;

import java.util.List;
import java.util.Set;

final class WorkflowDataPathSupport {

    private static final Set<String> FORBIDDEN_SEGMENTS = Set.of("__proto__", "prototype", "constructor");

    private WorkflowDataPathSupport() {
    }

    static List<String> parseRelative(String path, String name) {
        if (path == null || path.isBlank() || !path.equals(path.trim())) {
            throw new IllegalArgumentException(name + " must be a valid data path");
        }
        String[] rawSegments = path.split("\\.", -1);
        for (String segment : rawSegments) {
            validateSegment(segment, name);
        }
        return List.of(rawSegments);
    }

    static List<String> parseSource(String path) {
        if ("$".equals(path)) {
            return List.of();
        }
        if (path == null || !path.startsWith("$.")) {
            throw new IllegalArgumentException("source must be a valid data path");
        }
        return parseRelative(path.substring(2), "source");
    }

    static void validateSegment(String segment, String name) {
        if (segment == null || segment.isEmpty() || FORBIDDEN_SEGMENTS.contains(segment)) {
            throw new IllegalArgumentException(name + " must be a valid data path");
        }
        char first = segment.charAt(0);
        if (!(first == '_' || first >= 'A' && first <= 'Z' || first >= 'a' && first <= 'z')) {
            throw new IllegalArgumentException(name + " must be a valid data path");
        }
        for (int index = 1; index < segment.length(); index++) {
            char value = segment.charAt(index);
            if (!(value == '_' || value >= 'A' && value <= 'Z' || value >= 'a' && value <= 'z'
                    || value >= '0' && value <= '9')) {
                throw new IllegalArgumentException(name + " must be a valid data path");
            }
        }
    }

    static boolean overlaps(List<String> left, List<String> right) {
        int common = Math.min(left.size(), right.size());
        return left.size() != right.size()
                && left.subList(0, common).equals(right.subList(0, common));
    }
}
