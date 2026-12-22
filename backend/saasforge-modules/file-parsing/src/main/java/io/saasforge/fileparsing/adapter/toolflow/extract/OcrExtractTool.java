package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Set;

public final class OcrExtractTool extends AtomicExtractionTool {
    public OcrExtractTool() {super("document.ocr-extract",Kind.OCR,Set.of(),Set.of(FileParseArtifactRole.OCR_RAW,FileParseArtifactRole.EXTRACTED_JSON,FileParseArtifactRole.EVIDENCE));}
}
