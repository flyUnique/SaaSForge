package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/** Internal quality-service result after independent receipt, ROOT/REPAIR, source and round verification. Never a transport command. */
public record VerifiedQualitySelection(FileParseFlowOwner owner, Long owningReceiptId, String qualityRoundCode,
        List<ProjectionFlowProof.Selection> selectedUnits, JsonNode input, FileParseQualityExecutionFence executionFence) {
    public VerifiedQualitySelection(FileParseFlowOwner owner, Long owningReceiptId, String qualityRoundCode,
            List<ProjectionFlowProof.Selection> selectedUnits, JsonNode input) {
        this(owner, owningReceiptId, qualityRoundCode, selectedUnits, input, null);
    }
    public VerifiedQualitySelection {
        Objects.requireNonNull(owner);
        if (owner.owningStage() != FileParseStageCode.BUSINESS_MATCH || owner.kind() == FileParseFlowOwner.Kind.PRODUCTION_UNIT)
            throw new IllegalArgumentException("FLOW_QUALITY_SELECTION_OWNER_INVALID");
        owningReceiptId = FileParseFlowContracts.positiveId(owningReceiptId);
        qualityRoundCode = FileParseFlowContracts.id(qualityRoundCode);
        selectedUnits = List.copyOf(selectedUnits);
        if (selectedUnits.isEmpty() || selectedUnits.size() > 4096
                || selectedUnits.stream().map(ProjectionFlowProof.Selection::rootUnitId).distinct().count() != selectedUnits.size())
            throw new IllegalArgumentException("FLOW_QUALITY_SELECTION_ROOTS_INVALID");
        input = FileParseFlowContracts.json(input, 20971520);
    }
    @Override public JsonNode input() { return input.deepCopy(); }
}
