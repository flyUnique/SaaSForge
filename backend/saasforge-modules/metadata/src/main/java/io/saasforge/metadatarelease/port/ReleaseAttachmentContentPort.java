package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.PortableAttachment;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.io.InputStream;

/** Native module selection plus File authorization must be repeated for each operation. */
public interface ReleaseAttachmentContentPort {
    PortableAttachment describeSource(ReleaseAccess access, ArtifactRef source, String logicalKey);
    InputStream openSource(ReleaseAccess access, ArtifactRef source, PortableAttachment expected, int maxBytes);

    static ReleaseAttachmentContentPort unavailable() {
        return new ReleaseAttachmentContentPort() {
            @Override
            public PortableAttachment describeSource(ReleaseAccess access, ArtifactRef source, String logicalKey) {
                throw new IllegalStateException("RELEASE_ATTACHMENT_CONTENT_UNAVAILABLE");
            }
            @Override
            public InputStream openSource(ReleaseAccess access, ArtifactRef source, PortableAttachment expected, int maxBytes) {
                throw new IllegalStateException("RELEASE_ATTACHMENT_CONTENT_UNAVAILABLE");
            }
        };
    }
}
