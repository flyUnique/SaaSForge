package io.saasforge.ai.port;

import java.net.URI;
import java.time.Instant;
import java.util.Set;

public interface FileModelInputPort {

    ModelFileInput createTemporaryUrl(Long sourceAppId, Long tenantId, String fileCode, Set<String> allowedContentTypes);

    record ModelFileInput(URI url, String filename, String contentType, Instant expiresAt) {
    }
}
