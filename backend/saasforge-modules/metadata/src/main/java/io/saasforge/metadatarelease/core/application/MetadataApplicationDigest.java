package io.saasforge.metadatarelease.core.application;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Confirm;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;

import java.util.Map;

public final class MetadataApplicationDigest {
    private final ObjectMapper mapper = tools.jackson.databind.json.JsonMapper.builder()
            .addModule(new io.saasforge.metadata.json.NativeMetadataRevisionJsonModule()).build();
    private final PortableArtifactJson canonical = new PortableArtifactJson();

    public String of(Object value) {
        try { return canonical.digest(mapper.writeValueAsString(value)); }
        catch (JacksonException exception) { throw new IllegalArgumentException("METADATA_APPLICATION_DIGEST_FAILED", exception); }
    }

    public String request(Operation operation, Long targetId, Confirm command) {
        return of(Map.of("operation", operation, "targetId", targetId, "previewId", command.previewId(),
                "previewDigest", command.digest(), "reason", command.reason(),
                "replacements", command.confirmedReplacements().stream().sorted(ResourceKey.ORDER).toList()));
    }
}
