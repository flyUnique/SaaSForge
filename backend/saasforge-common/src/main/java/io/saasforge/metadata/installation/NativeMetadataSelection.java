package io.saasforge.metadata.installation;

import java.util.Objects;

public record NativeMetadataSelection(NativeMetadataOwner owner, String resourceCode, Long versionId) {
    public NativeMetadataSelection {
        Objects.requireNonNull(owner, "owner");
        resourceCode = NativeMetadataRules.text(resourceCode, "resourceCode");
        versionId = NativeMetadataRules.positive(versionId, "versionId");
    }
}
