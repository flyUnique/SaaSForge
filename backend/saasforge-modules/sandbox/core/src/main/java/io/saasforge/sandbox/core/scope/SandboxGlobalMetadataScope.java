package io.saasforge.sandbox.core.scope;

import io.saasforge.metadata.MetadataOwner;

public record SandboxGlobalMetadataScope() implements SandboxMetadataScope {
    @Override public MetadataOwner owner() { return MetadataOwner.global(); }
}
