package io.saasforge.fileparsing.adapter.region;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import tools.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;

/** Writes only validated credential-free protocol/selection payloads, always restricted and source-linked. */
final class RegionDetectionEvidence {
    private RegionDetectionEvidence() { }

    static void store(FileParseRegionDetectionCommand command, String detector, Map<String, Object> details,
            ObjectMapper mapper, FileParseArtifactPort artifacts) {
        var context = command.context();
        var writer = context.requireWorkspaceWriter();
        var source = command.sourceArtifact();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("version", 1);
        payload.put("detectorCode", detector);
        payload.put("detectorVersion", "1");
        payload.put("sourceArtifactId", source.artifactId().toString());
        payload.put("width", source.width());
        payload.put("height", source.height());
        payload.putAll(details);
        var node = mapper.valueToTree(payload);
        String digest = CanonicalJson.sha256Hex(node);
        byte[] bytes = mapper.writeValueAsBytes(node);
        if (bytes.length > 3 * 1024 * 1024) throw new IllegalArgumentException("region evidence byte budget exceeded");
        var stored = artifacts.storeArtifact(new StoreFileParseArtifactCommand(context.tenantId(), context.sourceAppId(), context.requestId(),
                FileParseArtifactRole.EVIDENCE, "application/json", bytes, "region:" + context.tenantId() + ":" + context.sourceAppId()
                + ":" + context.requestId() + ":" + source.artifactId() + ":" + digest));
        String actor = "file-parse-region:" + context.stageReceiptId();
        var evidence = writer.addArtifact(new FileParseArtifactWrite(context.tenantId(), context.sourceAppId(), context.requestId(),
                source.inputItemId(), context.stageReceiptId(), FileParseArtifactRole.EVIDENCE, stored.fileCode(), stored.contentType(),
                stored.sizeBytes(), stored.checksumSha256(), source.pageIndex(), source.pageLabel(), null, null, false, true,
                Map.of("sourceArtifactId", source.artifactId().toString(), "detectorCode", detector, "detectorVersion", "1", "canonicalDigest", digest),
                "SYSTEM", null, actor));
        writer.addArtifactRelation(new FileParseArtifactRelationWrite(context.tenantId(), context.sourceAppId(), context.requestId(),
                source.artifactId(), evidence.artifactId(), FileParseArtifactRelationType.EVIDENCE_OF, 0, "SYSTEM", null, actor));
    }
}
