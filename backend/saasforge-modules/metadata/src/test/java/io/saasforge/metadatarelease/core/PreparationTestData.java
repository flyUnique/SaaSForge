package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode;
import io.saasforge.metadatarelease.core.model.NativeCandidateRef;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;

/** Explicit unit-test native identities, unrelated to production candidate creation or admission. */
public final class PreparationTestData {
    private PreparationTestData() { }
    public static InstalledArtifact installed(Long appId,Long installationId,long planRevision,ArtifactRef source,
            Long resourceId,Long versionId,String nativeDigest) {
        long materialId = 90000L+versionId;
        var owner = new NativeMetadataOwner(MetadataScope.APP,appId,null);
        var candidate = new NativeCandidateRef(materialId,installationId,planRevision,source,owner,"e".repeat(64),
                resourceId,versionId,new NativeMetadataRevision.Counter(1),nativeDigest);
        return new InstalledArtifact(new PreparedArtifact.Reference(materialId,installationId,planRevision,source,owner,
                candidate.materialDigest(),PreparationMode.NATIVE_CANDIDATE,candidate));
    }
}
