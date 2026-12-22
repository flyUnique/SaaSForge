package io.saasforge.file.application;

import java.util.Objects;

public record DescribeInternalFileCommand(
        Long tenantId,
        InternalFileReference reference,
        ExpectedFileBinding expectedBinding,
        io.saasforge.security.AppContext appContext
) {

    public DescribeInternalFileCommand {
        Objects.requireNonNull(appContext, "appContext must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(reference, "reference must not be null");
    }
}
