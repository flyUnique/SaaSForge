package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstallInput;
import io.saasforge.metadatarelease.core.model.PreparedArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;

public interface MetadataContributor {

    MetadataTypeDescriptor descriptor();

    String resourceType();

    PortableArtifact export(ReleaseAccess access, ExportRequest request);

    default PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        throw new IllegalArgumentException("RELEASE_DEPENDENCY_EXPORT_UNSUPPORTED");
    }

    ValidationReport validate(InstallScope scope, MetadataValidationInput input);

    PreparedArtifact prepare(InstallScope scope, InstallInput input);

    ValidationReport verify(InstallScope scope, PreparedArtifact artifact);
}
