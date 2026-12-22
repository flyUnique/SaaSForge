package io.saasforge.sandbox.core.scope;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;

public sealed interface SandboxMetadataScope permits SandboxGlobalMetadataScope, SandboxAppMetadataScope {
    MetadataOwner owner();
    default MetadataScope type() { return owner().scope(); }
}
