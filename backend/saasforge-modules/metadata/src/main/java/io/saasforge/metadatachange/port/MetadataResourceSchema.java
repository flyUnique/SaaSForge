package io.saasforge.metadatachange.port;

import io.saasforge.metadatachange.core.MetadataSnapshot;

public interface MetadataResourceSchema {
    String resourceType();
    io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport();
    MetadataSnapshot encode(int schemaVersion, String json);
    boolean canRestore(int schemaVersion);
}
