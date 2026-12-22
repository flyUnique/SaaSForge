package io.saasforge.asynctask.core;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record AsyncJobWritebackCommand(
        AsyncJobWritebackContext context,
        Map<String, Object> rawResultPayload,
        String writebackDigest,
        Instant receivedAt
) {

    public AsyncJobWritebackCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(rawResultPayload, "rawResultPayload must not be null");
        LinkedHashMap<String, Object> copiedPayload = new LinkedHashMap<>();
        rawResultPayload.forEach((key, value) -> copiedPayload.put(
                Objects.requireNonNull(key, "rawResultPayload key must not be null"),
                value
        ));
        rawResultPayload = Collections.unmodifiableMap(copiedPayload);
        if (writebackDigest == null || writebackDigest.isBlank()) {
            throw new IllegalArgumentException("writebackDigest must not be blank");
        }
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");
    }
}
