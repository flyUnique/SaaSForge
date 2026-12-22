package io.saasforge.dataexchange.application.query;

public record QueryPreviewColumn(
        String name,
        String type,
        boolean sensitive
) {

    public QueryPreviewColumn {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("column name is required");
        }
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("column type is required");
        }
        name = name.trim();
        type = type.trim();
    }
}
