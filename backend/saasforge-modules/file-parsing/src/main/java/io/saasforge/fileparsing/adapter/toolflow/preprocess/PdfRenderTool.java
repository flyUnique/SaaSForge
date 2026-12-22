package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Set;

public final class PdfRenderTool extends NativePreprocessTool {
    public PdfRenderTool() {super("pdf.render",PdfBoxPreprocessOperation.descriptor(false),FileParseArtifactRole.PREPROCESS_PAGE,Set.of(FileParseStageCode.PREPROCESS),
            FileParsePreprocessToolSchemas.pageSource(true),FileParsePreprocessToolSchemas.renderParameters(),FileParsePreprocessToolSchemas.artifactOutput());}
}
