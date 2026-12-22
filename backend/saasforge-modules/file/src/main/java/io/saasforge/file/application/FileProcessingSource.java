package io.saasforge.file.application;

import java.util.Objects;

/** The exact original business binding retained for an asynchronous file processing request. */
public record FileProcessingSource(InternalFileDescriptor descriptor, Long bindingId, ExpectedFileBinding binding) {
    public FileProcessingSource {
        Objects.requireNonNull(descriptor, "descriptor must not be null");
        if (bindingId == null || bindingId <= 0) throw new IllegalArgumentException("bindingId must be positive");
        Objects.requireNonNull(binding, "binding must not be null");
    }
}
