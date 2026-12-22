package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Set;

public final class NativeExtractTool extends AtomicExtractionTool {
    public NativeExtractTool() {super("document.native-extract",Kind.NATIVE,Set.of(),Set.of(FileParseArtifactRole.EXTRACTED_JSON,FileParseArtifactRole.EVIDENCE));}
}
