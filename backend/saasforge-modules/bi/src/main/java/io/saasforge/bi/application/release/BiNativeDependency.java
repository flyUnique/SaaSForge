package io.saasforge.bi.application.release;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.util.Objects;

/** Exact source selection mapped to a real published native version by the application receipt. */
public record BiNativeDependency(BiPortableContent.Reference source,Long versionId) {
    public BiNativeDependency {
        Objects.requireNonNull(source,"source");
        BiContractSupport.requirePositive(versionId,"versionId");
    }
}
