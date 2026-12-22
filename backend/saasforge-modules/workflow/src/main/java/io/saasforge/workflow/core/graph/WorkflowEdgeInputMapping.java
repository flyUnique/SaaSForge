package io.saasforge.workflow.core.graph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record WorkflowEdgeInputMapping(Mode mode, List<Entry> entries) {

    public enum Mode {
        PASSTHROUGH,
        MAPPED
    }

    public WorkflowEdgeInputMapping {
        Objects.requireNonNull(mode, "mode must not be null");
        Objects.requireNonNull(entries, "entries must not be null");
        List<Entry> immutable = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            immutable.add(Objects.requireNonNull(entry, "entries must not contain null"));
        }
        immutable.sort(Comparator.comparing(Entry::targetSegments, WorkflowEdgeInputMapping::compare));
        for (int index = 1; index < immutable.size(); index++) {
            List<String> previous = immutable.get(index - 1).targetSegments();
            List<String> current = immutable.get(index).targetSegments();
            if (previous.equals(current) || WorkflowDataPathSupport.overlaps(previous, current)) {
                throw new IllegalArgumentException("mapping target segments must not overlap");
            }
        }
        if (mode == Mode.PASSTHROUGH && !immutable.isEmpty()) {
            throw new IllegalArgumentException("PASSTHROUGH requires empty entries");
        }
        if (mode == Mode.MAPPED && immutable.isEmpty()) {
            throw new IllegalArgumentException("MAPPED requires entries");
        }
        entries = List.copyOf(immutable);
    }

    public static WorkflowEdgeInputMapping passthrough() {
        return new WorkflowEdgeInputMapping(Mode.PASSTHROUGH, List.of());
    }

    private static int compare(List<String> left, List<String> right) {
        int shared = Math.min(left.size(), right.size());
        for (int index = 0; index < shared; index++) {
            int value = left.get(index).compareTo(right.get(index));
            if (value != 0) {
                return value;
            }
        }
        return Integer.compare(left.size(), right.size());
    }

    public record Entry(
            List<String> targetSegments,
            List<String> sourceSegments,
            boolean required,
            WorkflowDataType sourceType,
            WorkflowDataType sourceElementType,
            boolean sourceNullable,
            WorkflowDataType targetType,
            WorkflowDataType targetElementType,
            boolean targetNullable
    ) {

        public Entry {
            targetSegments = segments(targetSegments, "targetSegments", false);
            sourceSegments = segments(sourceSegments, "sourceSegments", true);
            Objects.requireNonNull(sourceType, "sourceType must not be null");
            Objects.requireNonNull(targetType, "targetType must not be null");
            element(sourceType, sourceElementType, "source");
            element(targetType, targetElementType, "target");
            if (sourceType != targetType || sourceElementType != targetElementType) {
                throw new IllegalArgumentException("source and target types must match");
            }
            if (!targetNullable && (!required || sourceNullable)) {
                throw new IllegalArgumentException("non-null target requires required non-null source");
            }
            if (sourceSegments.isEmpty()
                    && (sourceType != WorkflowDataType.OBJECT || sourceElementType != null || sourceNullable)) {
                throw new IllegalArgumentException("root source must be a non-null OBJECT");
            }
        }

        private static List<String> segments(List<String> segments, String name, boolean allowEmpty) {
            Objects.requireNonNull(segments, name + " must not be null");
            if (!allowEmpty && segments.isEmpty()) {
                throw new IllegalArgumentException(name + " must not be empty");
            }
            List<String> copy = new ArrayList<>(segments.size());
            for (String segment : segments) {
                WorkflowDataPathSupport.validateSegment(segment, name);
                copy.add(segment);
            }
            return List.copyOf(copy);
        }

        private static void element(WorkflowDataType type, WorkflowDataType elementType, String name) {
            if (type == WorkflowDataType.LIST && elementType == null) {
                throw new IllegalArgumentException(name + " LIST requires element type");
            }
            if (type != WorkflowDataType.LIST && elementType != null) {
                throw new IllegalArgumentException(name + " element type requires LIST");
            }
        }
    }
}
