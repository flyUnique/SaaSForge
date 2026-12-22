package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.Map;

/** Controlled preceding-item input: deliberately unrelated to the tested native resource. */
final class MetadataPreviousItemsFixture {
    private MetadataPreviousItemsFixture() { }
    static Map<ArtifactRef, NativeVersion> unrelated(ReleaseAccess access) {
        var source = new ArtifactRef(new ArtifactKey("CACHE_POLICY", "APP", access.appCode(), null, "other-resource"),
                "other-domain", "1", "a".repeat(64));
        var version = new NativeVersion(source, new ResourceKey("CACHE_POLICY", new NativeMetadataOwner(MetadataScope.APP, access.appId(), null), "other-resource"),
                901L, 902L, new NativeMetadataRevision.StateDigest("b".repeat(64)), "c".repeat(64), "d".repeat(64), "e".repeat(64));
        return Map.of(source, version);
    }
}
