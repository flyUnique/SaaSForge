package io.saasforge.fileparsing.port.toolflow;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Resolves actual bounded native source metadata; no manufactured FlowRun, node or attempt is needed for a projection. */
@FunctionalInterface
public interface FileParseFlowPureReplaySources {
    List<Item> resolve(VerifiedQualitySelection selection, JsonNode source);
    record Item(String key, int order, FileParseFlowRuntimeRecords.SourceKind sourceKind, Long sourceId, String sourceDigest, JsonNode value) {
        public Item {
            key = FileParseFlowContracts.text(key, "pure source key"); sourceId = FileParseFlowContracts.positiveId(sourceId);
            sourceDigest = FileParseFlowContracts.digest(sourceDigest); java.util.Objects.requireNonNull(sourceKind);
            value = FileParseFlowContracts.json(value, 262144);
            if (order < 0 || order > 9999 || key.length() > 256) throw new IllegalArgumentException("FLOW_PURE_SOURCE_INVALID");
        }
        @Override public JsonNode value() { return value.deepCopy(); }
    }
}
