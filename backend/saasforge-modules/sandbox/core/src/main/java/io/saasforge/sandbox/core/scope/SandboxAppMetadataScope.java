package io.saasforge.sandbox.core.scope;

import io.saasforge.metadata.MetadataOwner;

public record SandboxAppMetadataScope(Long appId) implements SandboxMetadataScope {
    public SandboxAppMetadataScope { MetadataOwner.app(appId); }
    @Override public MetadataOwner owner() { return MetadataOwner.app(appId); }
}
