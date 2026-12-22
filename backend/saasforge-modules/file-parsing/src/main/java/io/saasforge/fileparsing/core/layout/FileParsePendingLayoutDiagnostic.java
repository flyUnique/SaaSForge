package io.saasforge.fileparsing.core.layout;

import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.databind.JsonNode;

/** Data prepared by the real engine; it is not an artifact, accepted result, or replay proof. */
public record FileParsePendingLayoutDiagnostic(Long sourceArtifactId, Long rawArtifactId, JsonNode payload) {
    public FileParsePendingLayoutDiagnostic {
        if (sourceArtifactId == null || sourceArtifactId < 1 || rawArtifactId == null || rawArtifactId < 1
                || payload == null || !"layout-diagnostics-v2".equals(payload.path("schema").asText())
                || !sourceArtifactId.toString().equals(payload.path("sourceArtifactId").asText())
                || !rawArtifactId.toString().equals(payload.path("rawArtifactId").asText()))
            throw new IllegalArgumentException("invalid pending layout diagnostic");
        QualityJsonBounds.requireBounded(payload, 32, 60_000, 2_000_000);
        payload = payload.deepCopy();
    }
    @Override public JsonNode payload() { return payload.deepCopy(); }
}
