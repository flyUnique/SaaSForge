package io.saasforge.app.metadatarelease.adapter.file;

import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.util.Objects;

/** Adapters select an exact native version and file role through their owning module's authorized API. */
public interface ReleaseFileSourceProvider {
    String resourceType();
    SourceFile resolveSource(ReleaseAccess access, ArtifactRef source, String logicalKey);

    record SourceFile(Long ownerTenantId, String fileCode, ExpectedFileBinding binding,
            PortableAttachment descriptor, int nativeMaxBytes) {
        public SourceFile {
            if (ownerTenantId == null || ownerTenantId <= 0) throw new IllegalArgumentException("Positive file owner required");
            if (fileCode == null || fileCode.isBlank()) throw new IllegalArgumentException("File code required");
            Objects.requireNonNull(binding, "binding");
            Objects.requireNonNull(descriptor, "descriptor");
            if (nativeMaxBytes < 1 || nativeMaxBytes > 128 * 1024 * 1024 || descriptor.sizeBytes() > nativeMaxBytes)
                throw new IllegalArgumentException("Invalid native file limit");
        }
    }
}
