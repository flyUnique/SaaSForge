package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.capability.BuiltinDocumentPreprocessProcessor;
import io.saasforge.fileparsing.adapter.toolflow.stage.PreprocessStageContract;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspaceLoader;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageExports;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The mandatory native finish consumes selected exports, while discarded files stay retained audit facts. */
class PreprocessStageExportsTest {
    @Test void finalSelectionRatherThanAllAttemptedOutputDependenciesFeedsMandatoryGrouping() {
        var request=mock(FileParseRequestSnapshot.class);when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(21L);when(request.requestId()).thenReturn(10L);
        var first=artifact(11L);var discarded=artifact(12L);
        var workspace=mock(FileParseStageWorkspace.class);when(workspace.request()).thenReturn(request);when(workspace.artifacts()).thenReturn(List.of(first,discarded));
        var loader=mock(FileParseStageWorkspaceLoader.class);when(loader.load(any())).thenReturn(workspace);
        var proof=mock(FileParseFlowProof.class);when(proof.dependencies()).thenReturn(List.of(new FileParseFlowProof.Dependency("ARTIFACT",11L,"OUTPUT","a".repeat(64)),new FileParseFlowProof.Dependency("ARTIFACT",12L,"OUTPUT","b".repeat(64))));
        var output=FileParseToolResult.success(JsonContractSupport.strictMapper().createObjectNode());
        var exports=mock(FileParseFlowStageExports.class);when(exports.selectedArtifacts(proof,output)).thenReturn(Set.of(11L));
        var mandatory=mock(BuiltinDocumentPreprocessProcessor.class);when(mandatory.finishPublished(any(),any())).thenReturn(FileParseProcessorResult.success(Map.of()));
        var context=new FileParseProcessorContext(7L,21L,10L,FileParseStageCode.PREPROCESS,Map.of(),Map.of("flow",Map.of()),workspace,mock(FileParseWorkspaceWriter.class),40L);
        new PreprocessStageContract(mock(FileParseFlowStageAdmissionPort.class),mandatory,loader,exports).finish(context,proof,output);
        verify(exports).selectedArtifacts(proof,output);
        verify(mandatory).finishPublished(any(),argThat(values->values.stream().map(FileParseArtifact::artifactId).toList().equals(List.of(11L))));
    }
    private static FileParseArtifact artifact(Long id) {
        var value=mock(FileParseArtifact.class);when(value.artifactId()).thenReturn(id);when(value.tenantId()).thenReturn(7L);when(value.sourceAppId()).thenReturn(21L);when(value.requestId()).thenReturn(10L);when(value.artifactRole()).thenReturn(FileParseArtifactRole.PREPROCESS_PAGE);return value;
    }
}
