package io.saasforge.metadatarelease.port;

import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.List;

/** Native transaction coordinates with each real route authority; unsupported types keep their native selector. */
public interface MetadataApplicationRoutePort {
    record RootVersion(MetadataIdentity identity,long version) { }
    List<RootVersion> versions(ReleaseAccess access,List<ResourceKey> roots);
    void lockRoots(ReleaseAccess access,List<ResourceKey> roots,List<RootVersion> expectedVersions);
    void nativeCurrent(ReleaseAccess access,List<RootVersion> expectedVersions,Long applicationId);
}
