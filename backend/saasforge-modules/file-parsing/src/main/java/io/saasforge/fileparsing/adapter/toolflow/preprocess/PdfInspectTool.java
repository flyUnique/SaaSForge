package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.fileparsing.adapter.preprocess.PdfInspectPreprocessOperation;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Map;
import java.util.Set;

public final class PdfInspectTool extends NativePreprocessTool {
    public PdfInspectTool() {super("pdf.inspect",PdfInspectPreprocessOperation.descriptor(),FileParseArtifactRole.EVIDENCE,Set.of(FileParseStageCode.PREPROCESS),
            FileParsePreprocessToolSchemas.source(),FileParsePreprocessToolSchemas.object(Map.of("maxPages",FileParsePreprocessToolSchemas.number(1,10000)),Set.of()),FileParsePreprocessToolSchemas.inspectionOutput());}
}
