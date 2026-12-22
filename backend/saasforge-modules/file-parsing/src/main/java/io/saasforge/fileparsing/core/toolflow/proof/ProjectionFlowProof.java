package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;

public record ProjectionFlowProof(int version, Long owningReceiptId, String qualityRoundCode,
        List<Selection> selectedUnits, List<Stage> stages, JsonNode value, String finalDigest) {
    public ProjectionFlowProof {
        if (version != 1) throw new IllegalArgumentException("unsupported quality projection proof");
        owningReceiptId = FileParseFlowContracts.positiveId(owningReceiptId); qualityRoundCode = FileParseFlowContracts.id(qualityRoundCode);
        selectedUnits = List.copyOf(Objects.requireNonNull(selectedUnits)); stages = List.copyOf(Objects.requireNonNull(stages));
        finalDigest = FileParseFlowContracts.digest(finalDigest);
        value = FileParseFlowContracts.json(value, 262144);
        if (!finalDigest.equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(value)))
            throw new IllegalArgumentException("FLOW_PROJECTION_FINAL_DIGEST_INVALID");
    }
    @Override public JsonNode value() { return value.deepCopy(); }
    public record Selection(Long rootUnitId, Long selectedUnitId, long generation, int attempt, String resultDigest) {
        public Selection {
            rootUnitId = FileParseFlowContracts.positiveId(rootUnitId); selectedUnitId = FileParseFlowContracts.positiveId(selectedUnitId);
            if (generation < 0 || attempt < 1) throw new IllegalArgumentException("actual selected execution required");
            resultDigest = FileParseFlowContracts.digest(resultDigest);
        }
    }
    public record Stage(FileParseStageCode stage, String planDigest, String inputDigest, String outputDigest, JsonNode evaluationFacts) {
        public Stage {
            Objects.requireNonNull(stage); planDigest = FileParseFlowContracts.digest(planDigest); inputDigest = FileParseFlowContracts.digest(inputDigest);
            outputDigest = FileParseFlowContracts.digest(outputDigest); evaluationFacts = FileParseFlowContracts.json(evaluationFacts, 20971520);
        }
        @Override public JsonNode evaluationFacts() { return evaluationFacts.deepCopy(); }
    }
}
