package io.saasforge.bi.application.release;

import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.metadata.installation.NativeInstallationReference;

import java.util.Objects;

/** Exact source identity and owned target preparation; no type-only or latest-version lookup. */
public record BiPreparedDependency(BiPortableContent.Reference source, NativeInstallationReference preparation, Long versionId) {
    public BiPreparedDependency {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(preparation, "preparation");
        BiContractSupport.requirePositive(versionId, "versionId");
    }
}
