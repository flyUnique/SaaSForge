package io.saasforge.file.application;

import java.util.Objects;

/** Authorized exact binding discovery result; physical ownership remains distinct from original caller context. */
public record OwnedFileContentSource(ReadOwnedFileContentCommand command, FileAccessMetadata metadata) {
    public OwnedFileContentSource {
        Objects.requireNonNull(command); Objects.requireNonNull(metadata);
        if (!command.fileCode().equals(metadata.fileCode())) throw new IllegalArgumentException("Owned file source mismatch");
    }
}
