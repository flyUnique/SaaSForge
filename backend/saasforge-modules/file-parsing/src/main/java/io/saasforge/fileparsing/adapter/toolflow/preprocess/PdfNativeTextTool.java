package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Set;

public final class PdfNativeTextTool extends NativePreprocessTool {
    public PdfNativeTextTool() {super("pdf.native-text",PdfBoxNativeTextPreprocessOperation.descriptor(),FileParseArtifactRole.NATIVE_TEXT,Set.of(FileParseStageCode.PREPROCESS),
            FileParsePreprocessToolSchemas.pageSource(false),FileParsePreprocessToolSchemas.empty(),FileParsePreprocessToolSchemas.textOutput());}
}
