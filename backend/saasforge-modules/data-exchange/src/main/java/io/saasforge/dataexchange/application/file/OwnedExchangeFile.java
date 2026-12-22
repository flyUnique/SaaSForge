package io.saasforge.dataexchange.application.file;

import java.util.Objects;

/** Authorized physical storage identity, separate from the metadata owner and original entry tenant. */
public record OwnedExchangeFile(Long fileTenantId, ArchivedExchangeFile file) {
    public OwnedExchangeFile {
        if (fileTenantId == null || fileTenantId <= 0) throw new IllegalArgumentException("Positive physical file tenant required");
        Objects.requireNonNull(file, "file");
    }
}
