package io.saasforge.file.application;

import java.time.Instant;
import java.util.Objects;

public record TemporaryFileBindingCandidate(Long bindingId, Instant boundAt) {

    public TemporaryFileBindingCandidate {
        Objects.requireNonNull(bindingId, "bindingId must not be null");
        Objects.requireNonNull(boundAt, "boundAt must not be null");
    }
}
