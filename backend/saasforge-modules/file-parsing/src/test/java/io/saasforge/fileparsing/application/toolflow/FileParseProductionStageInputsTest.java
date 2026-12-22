package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionStageInputs;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseProductionStageInputsTest {
    @Test void sourceFactsAreTypedStableAndScopedWithoutExposingExecutionIdentity() {
        for(Long app:List.of(21L,22L)) {
            var request=mock(FileParseRequestSnapshot.class);when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(app);when(request.requestId()).thenReturn(10L);
            var workspace=mock(FileParseStageWorkspaceView.class);when(workspace.request()).thenReturn(request);
            var first=artifact(app,31L,"application/pdf");var second=artifact(app,32L,"image/png");when(workspace.artifacts()).thenReturn(List.of(second,first));
            var context=new FileParseProcessorContext(7L,app,10L,FileParseStageCode.PREPROCESS,Map.of(),Map.of(),workspace,null,40L);
            var inputs=new FileParseProductionStageInputs(new JsonMapper(),new FileParseFlowStageSchemas());var result=inputs.build(context);
            assertThat(result.path("sources").get(0).path("source").path("artifactId").asString()).isEqualTo("31");
            assertThat(result.path("sources").get(0).path("contentType").asString()).isEqualTo("application/pdf");
            assertThat(result.path("sources").get(1).path("order").intValue()).isEqualTo(1);
            assertThat(result.has("tenantId") || result.has("requestId") || result.has("asyncJobId")).isFalse();
            when(workspace.artifacts()).thenReturn(List.of(artifact(app+1,33L,"application/pdf")));
            assertThatThrownBy(()->inputs.build(context)).hasMessage("FLOW_STAGE_INPUT_SCOPE_INVALID");
        }
    }
    @Test void laterStagesExposeOnlyOriginalInputsAndAcceptedPriorStageExportsInBothApps() {
        for (Long app : List.of(21L, 22L)) {
            var request = mock(FileParseRequestSnapshot.class); when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(app);
            when(request.requestId()).thenReturn(10L); when(request.versionNo()).thenReturn(3L);
            var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(request);
            var original = artifact(app, 31L, "application/pdf");
            var accepted = derived(app, 32L); var discarded = derived(app, 33L);
            when(workspace.artifacts()).thenReturn(List.of(discarded, accepted, original));
            var receipts = mock(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class);
            var receipt = mock(io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot.class);
            when(receipt.tenantId()).thenReturn(7L); when(receipt.sourceAppId()).thenReturn(app); when(receipt.requestId()).thenReturn(10L);
            when(receipt.receiptId()).thenReturn(40L); when(receipt.stageCode()).thenReturn(FileParseStageCode.PREPROCESS);
            when(receipt.stageAttempt()).thenReturn(1); when(receipt.requestGeneration()).thenReturn(2L);
            when(receipt.status()).thenReturn(io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.SUCCEEDED);
            when(receipt.outputArtifactRefs()).thenReturn(Map.of("createdArtifactIds", List.of("32")));
            when(receipts.findByRequestId(7L, app, 10L)).thenReturn(List.of(receipt));
            var context = new FileParseProcessorContext(7L, app, 10L, FileParseStageCode.PREPARSE, Map.of(), Map.of(), workspace, null, 50L);
            var inputs = new FileParseProductionStageInputs(new JsonMapper(), new FileParseFlowStageSchemas(), receipts);
            assertThat(inputs.build(context).path("sources")).extracting(row -> row.at("/source/artifactId").asString()).containsExactly("31", "32");
            when(receipt.status()).thenReturn(io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus.FAILED);
            assertThatThrownBy(() -> inputs.build(context)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    private static FileParseArtifact derived(Long app, Long id) {
        return new FileParseArtifact(id, 7L, app, 10L, 100L, 40L, FileParseArtifactRole.PREPROCESS_PAGE, "derived-" + id,
                "image/png", 10L, "b".repeat(64), 0, null, 2, 2, true, false, Map.of(), "SYSTEM", null, "test-source", java.time.Instant.EPOCH);
    }
    private static FileParseArtifact artifact(Long app,Long id,String contentType) {
        return new FileParseArtifact(id,7L,app,10L,100L,40L,FileParseArtifactRole.INPUT,"source-"+id,contentType,123L,
                "a".repeat(64),null,null,null,null,false,false,Map.of(),"SYSTEM",null,"test-source",java.time.Instant.parse("2026-11-01T00:00:00Z"));
    }
}
