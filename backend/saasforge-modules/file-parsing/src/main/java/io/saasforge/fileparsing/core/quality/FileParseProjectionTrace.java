package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import java.util.List;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Identical provenance for an initial unit transform and its independent quality reconstruction. */
public final class FileParseProjectionTrace {
    private FileParseProjectionTrace() { }

    public static ObjectNode qualify(ObjectMapper mapper, FileParseTransformEngine.Trace trace, Long groupId,
            FileParseStageCode stage, String rootCode, String selectedUnitCode, List<String> sourceRefs,
            String sourceView, String targetView) {
        ObjectNode value = mapper.valueToTree(trace);
        value.put("groupId", groupId.toString()).put("stageCode", stage.name()).put("sourceView", sourceView).put("targetView", targetView);
        if (selectedUnitCode != null) value.put("unitCode", rootCode).put("selectedUnitCode", selectedUnitCode);
        value.set("sourceRefs", mapper.valueToTree(sourceRefs));
        return value;
    }
}
