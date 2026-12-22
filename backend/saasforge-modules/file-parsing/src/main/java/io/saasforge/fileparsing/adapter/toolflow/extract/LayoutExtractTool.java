package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Set;

public final class LayoutExtractTool extends AtomicExtractionTool {
    public LayoutExtractTool() {super("document.layout-extract",Kind.LAYOUT,Set.of(FileParseContentFailureReason.FIELD_MISSING,FileParseContentFailureReason.AMBIGUOUS_LAYOUT),
            Set.of(FileParseArtifactRole.OCR_RAW,FileParseArtifactRole.EXTRACTED_JSON,FileParseArtifactRole.EVIDENCE));}
}
