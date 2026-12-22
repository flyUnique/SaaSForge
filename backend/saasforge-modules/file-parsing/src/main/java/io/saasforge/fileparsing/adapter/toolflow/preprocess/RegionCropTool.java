package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Set;

public final class RegionCropTool extends NativePreprocessTool {
    public RegionCropTool() {super("region.crop",LocalCropPreprocessOperation.descriptor(),FileParseArtifactRole.PREPROCESS_PAGE,Set.of(FileParseStageCode.PREPROCESS,FileParseStageCode.EXTRACT),
            FileParsePreprocessToolSchemas.regionSource(),FileParsePreprocessToolSchemas.cropParameters(),FileParsePreprocessToolSchemas.artifactOutput());}
}
