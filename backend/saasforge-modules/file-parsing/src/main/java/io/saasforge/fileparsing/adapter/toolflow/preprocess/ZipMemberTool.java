package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import io.saasforge.fileparsing.adapter.preprocess.ZipMemberPreprocessOperation;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.Set;

public final class ZipMemberTool extends NativePreprocessTool {
    public ZipMemberTool() {super("zip.member",ZipMemberPreprocessOperation.descriptor(),FileParseArtifactRole.ARCHIVE_MEMBER,Set.of(FileParseStageCode.PREPROCESS),
            FileParsePreprocessToolSchemas.memberSource(),FileParsePreprocessToolSchemas.archiveParameters(),FileParsePreprocessToolSchemas.artifactOutput());}
}
