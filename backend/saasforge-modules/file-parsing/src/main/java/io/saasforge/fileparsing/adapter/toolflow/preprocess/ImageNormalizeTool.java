package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Set;

public final class ImageNormalizeTool extends NativePreprocessTool {
    public ImageNormalizeTool() {super("image.normalize",LocalImagePreprocessOperation.descriptor(),FileParseArtifactRole.PREPROCESS_PAGE,Set.of(FileParseStageCode.PREPROCESS),
            FileParsePreprocessToolSchemas.source(),FileParsePreprocessToolSchemas.imageParameters(),FileParsePreprocessToolSchemas.artifactOutput());}
}
