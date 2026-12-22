package io.saasforge.reporting.domain.execution;

import java.util.Objects;

public record ReportSnapshotExternalPayload(
        String slotKey,
        ReportSnapshotExternalPayloadKind kind,
        String fileCode,
        String contentType,
        long rowCount,
        long byteSize,
        String checksumSha256,
        Long rowOffset
) {

    public ReportSnapshotExternalPayload {
        requireText(slotKey, "slotKey");
        Objects.requireNonNull(kind, "kind");
        requireText(fileCode, "fileCode");
        requireText(contentType, "contentType");
        if (rowCount < 0) throw new IllegalArgumentException("rowCount must not be negative");
        if (byteSize < 0) throw new IllegalArgumentException("byteSize must not be negative");
        requireText(checksumSha256, "checksumSha256");
        if (rowOffset == null) throw new IllegalArgumentException("rowOffset is required");
        if (rowOffset < 0 || rowOffset > Long.MAX_VALUE - rowCount) {
            throw new IllegalArgumentException("rowOffset is invalid");
        }
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
    }
}
