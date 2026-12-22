package io.saasforge.metadatachange.core;

import java.util.Objects;

public record MetadataChangeCommand(MetadataIdentity identity, long expectedVersion, MetadataOperation operation,
                                    MetadataSnapshot snapshot, Long restoredFromRevisionId) {
    public MetadataChangeCommand {
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(operation, "operation");
        if (operation == MetadataOperation.BASELINE) {
            throw new IllegalArgumentException("Technical baselines can only be created by a migration");
        }
        if (expectedVersion < 0 || (operation == MetadataOperation.DELETE) != (snapshot == null)
                || (operation == MetadataOperation.RESTORE) != (restoredFromRevisionId != null)
                || restoredFromRevisionId != null && restoredFromRevisionId <= 0) {
            throw new IllegalArgumentException("Invalid metadata change");
        }
    }
}
