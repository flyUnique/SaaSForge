package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Set;

public final class MultimodalExtractTool extends AtomicExtractionTool {
    public MultimodalExtractTool() {super("document.ai-extract",Kind.MULTIMODAL,Set.of(),Set.of(FileParseArtifactRole.AI_RAW,FileParseArtifactRole.EXTRACTED_JSON,FileParseArtifactRole.EVIDENCE));}
}
