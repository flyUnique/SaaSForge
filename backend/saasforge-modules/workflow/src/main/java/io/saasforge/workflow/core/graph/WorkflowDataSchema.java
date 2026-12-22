package io.saasforge.workflow.core.graph;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public record WorkflowDataSchema(
        String contractKey,
        String contractVersion,
        WorkflowDataClassification rootClassification,
        boolean rootExposable,
        List<WorkflowDataField> fields
) {

    public WorkflowDataSchema {
        requireNonblank(contractKey, "contractKey");
        requireNonblank(contractVersion, "contractVersion");
        Objects.requireNonNull(rootClassification, "rootClassification must not be null");
        Objects.requireNonNull(fields, "fields must not be null");
        List<WorkflowDataField> sorted = new ArrayList<>(fields.size());
        for (WorkflowDataField field : fields) {
            sorted.add(Objects.requireNonNull(field, "fields must not contain null"));
        }
        sorted.sort(Comparator.comparing(WorkflowDataField::path));
        for (int index = 1; index < sorted.size(); index++) {
            List<String> previous = WorkflowDataPathSupport.parseRelative(sorted.get(index - 1).path(), "path");
            List<String> current = WorkflowDataPathSupport.parseRelative(sorted.get(index).path(), "path");
            if (previous.equals(current) || WorkflowDataPathSupport.overlaps(previous, current)) {
                throw new IllegalArgumentException("schema field paths must be unique non-overlapping leaves");
            }
        }
        fields = List.copyOf(sorted);
    }

    private static void requireNonblank(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
    }
}
