package io.saasforge.fileparsing.adapter.toolflow.stage;

import io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import java.util.Objects;

/** Actual published outputs feed the same native grouping and checkpoint action as ordinary preprocessing. */
public final class PreprocessStageContract extends AbstractStageContract {
    private final BuiltinDocumentPreprocessProcessor preprocess;
    private final FileParseStageWorkspaceLoader workspaces;
    private final io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExports exports;
    public PreprocessStageContract(FileParseFlowStageAdmissionPort admission, BuiltinDocumentPreprocessProcessor preprocess,
            FileParseStageWorkspaceLoader workspaces,io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExports exports) {
        super(FileParseStageCode.PREPROCESS, admission); this.preprocess = Objects.requireNonNull(preprocess);
        this.workspaces = Objects.requireNonNull(workspaces);this.exports=Objects.requireNonNull(exports);
    }
    @Override void validateConfiguration(FileParseProcessorContext context) {
        preprocess.validatePublishedParameters(nativeContext(context));
    }
    @Override public FileParseProcessorResult finish(FileParseProcessorContext context, FileParseFlowProof proof, FileParseToolResult output) {
        requireContext(context); Objects.requireNonNull(proof);
        var workspace = workspaces.load(new FileParseStageWorkspaceLoader.RequestScope(context.tenantId(), context.sourceAppId(), context.requestId()));
        var refreshed = new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(), stageCode(),
                context.safeInputs(), context.safeParameters(), workspace, context.workspaceWriter(), context.stageReceiptId());
        var producedIds = exports.selectedArtifacts(proof,output);
        var produced = workspace.artifacts().stream().filter(a -> producedIds.contains(a.artifactId())).toList();
        if (produced.size() != producedIds.size()) throw new IllegalArgumentException("FLOW_PUBLISHED_OUTPUT_MISSING");
        return preprocess.finishPublished(nativeContext(refreshed), produced.stream().filter(a -> java.util.Set.of(
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.PREPROCESS_PAGE,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.NATIVE_TEXT,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRole.ARCHIVE_MEMBER).contains(a.artifactRole())).toList());
    }
}
