package io.saasforge.metadatachange.port;

import io.saasforge.metadata.MetadataScope;
import java.util.Set;

/** Explicit opt-in to fresh owner authorization; ordinary editing policies remain session-scoped. */
public interface MetadataOwnedResourceAccessPolicy extends MetadataResourceAccessPolicy {
    Set<MetadataScope> ownedScopes();
    String ownedReadPermission();
    String ownedWritePermission();
}
