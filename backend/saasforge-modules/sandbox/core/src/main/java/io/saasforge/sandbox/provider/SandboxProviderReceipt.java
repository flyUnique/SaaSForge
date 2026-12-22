package io.saasforge.sandbox.provider;

import java.time.Instant;
import java.util.Objects;

public record SandboxProviderReceipt(String receiptId, Instant receivedAt) {

    public SandboxProviderReceipt {
        if (receiptId == null || receiptId.isBlank()) {
            throw new IllegalArgumentException("receiptId must not be blank");
        }
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");
    }
}
