package io.saasforge.fileparsing.core.profile;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import tools.jackson.databind.JsonNode;

/** Verifies exact publication content and derives logical portability material. */
public final class FileParseProfileSnapshots {

    private FileParseProfileSnapshots() {
    }

    public static boolean matchesPublishedContent(JsonNode original, String originalHash, JsonNode current) {
        if (original == null || !original.isObject() || originalHash == null || current == null
                || !CanonicalJson.sha256Hex(original).equals(originalHash)) {
            return false;
        }
        return originalHash.equals(CanonicalJson.sha256Hex(current));
    }

    /** Logical portability material; full native publication hashes must be verified before calling. */
    public static java.util.List<FileParseProfileDefinition.StageDefinition> logicalStages(
            java.util.List<FileParseProfileDefinition.StageDefinition> stages) {
        return stages.stream().map(io.saasforge.fileparsing.core.quality.PostQualityConfiguration::logicalStage)
                .map(stage -> stage.frozenFlow() == null ? stage : new FileParseProfileDefinition.StageDefinition(
                stage.stageCode(), stage.processorCode(), stage.processorVersion(), stage.routePolicyCode(), stage.weight(), stage.skipped(),
                stage.safeParameters(), stage.frozenTransform(), null)).toList();
    }

}
