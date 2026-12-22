package io.saasforge.app.ocr;

import io.saasforge.fileparsing.adapter.capability.BusinessHandlerMatchProcessor;
import io.saasforge.fileparsing.adapter.capability.BusinessHandlerValidateProcessor;
import io.saasforge.fileparsing.adapter.capability.FileParsePostQualityService;
import io.saasforge.fileparsing.adapter.toolflow.stage.BusinessStageContract;
import io.saasforge.fileparsing.core.business.BusinessMatchResult;
import io.saasforge.fileparsing.core.business.BusinessValidationResult;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.FileParseQualityAssessment;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageAdmissionPort;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Composes actual StageContracts, quality preparation and formal business processors with controlled metadata ports. */
class FileParseToolFlowStageIntegrationTest {
    private static final JsonMapper JSON = new JsonMapper();

    @Test void bothAppsRunAssessmentThenFormalMatchAndValidateOnceWithoutAdoption() {
        for (long app : List.of(10L, 20L)) {
            var handler = mock(FileParseBusinessHandler.class);
            when(handler.handlerCode()).thenReturn("handler");
            when(handler.assessQuality(any(), any(), any())).thenReturn(FileParseQualityAssessment.accepted());
            when(handler.match(any(), any(), any())).thenReturn(BusinessMatchResult.matched());
            when(handler.validate(any(), any(), any())).thenReturn(BusinessValidationResult.valid());
            var handlers = new FileParseBusinessHandlerRegistry(List.of(handler));
            var profiles = mock(FileParseDocumentProfilePort.class);
            var profile = mock(FileParseProfileVersion.class);
            when(profile.appId()).thenReturn(app); when(profile.profileVersionId()).thenReturn(31L);
            when(profile.businessHandlerCode()).thenReturn("handler");
            when(profile.qualityPolicy()).thenReturn(new FileParseProfileDefinition.QualityPolicy(0));
            when(profile.outputSchema()).thenReturn(JSON.readTree("{\"type\":\"object\"}"));
            var scope = new FileParseExecutionScope(7L, app, 9L);
            when(profiles.resolve(scope, null, 31L)).thenReturn(profile);
            var units = mock(FileParseExecutionUnitRepository.class);
            var quality = new FileParsePostQualityService(() -> units, () -> null, profiles, () -> null, () -> null, JSON);
            var match = new BusinessHandlerMatchProcessor(handlers, JSON, profiles, null, quality);
            var validate = new BusinessHandlerValidateProcessor(handlers, JSON, profiles);
            var admission = mock(FileParseFlowStageAdmissionPort.class);
            var graph = FileParseToolResult.success(JSON.readTree("{\"businessValidationPassed\":true,\"candidate\":{\"value\":999}}"));
            var matched = new BusinessStageContract(FileParseStageCode.BUSINESS_MATCH, admission, match)
                    .finish(context(app, FileParseStageCode.BUSINESS_MATCH, Map.of("candidate", Map.of("value", 10))), null, graph);
            var result = new BusinessStageContract(FileParseStageCode.BUSINESS_VALIDATE, admission, validate)
                    .finish(context(app, FileParseStageCode.BUSINESS_VALIDATE, matched.safePayload()), null, graph);
            assertThat(JSON.valueToTree(result.safePayload().get("candidate")).path("value").asInt()).isEqualTo(10);
            var order = inOrder(handler);
            order.verify(handler).assessQuality(any(), any(), any());
            order.verify(handler).match(any(), any(), any());
            order.verify(handler).validate(any(), any(), any());
            verify(handler, never()).adopt(any(), any(), any());
            when(handler.assessQuality(any(), any(), any())).thenReturn(new FileParseQualityAssessment(FileParseQualityAssessment.Decision.REJECT, List.of()));
            assertThatThrownBy(() -> new BusinessStageContract(FileParseStageCode.BUSINESS_MATCH, admission, match)
                    .finish(context(app, FileParseStageCode.BUSINESS_MATCH, Map.of("candidate", Map.of("value", 10))), null, graph))
                    .hasMessageContaining("POST_QUALITY_REJECTED");
            // The rejected second assessment must not create a second formal match.
            verify(handler).match(any(), any(), any());
        }
    }

    private static FileParseProcessorContext context(long app, FileParseStageCode stage, Map<String, Object> payload) {
        var workspace = mock(FileParseStageWorkspaceView.class);
        var request = mock(FileParseRequestSnapshot.class);
        when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(app); when(request.requestId()).thenReturn(9L);
        when(request.profileVersionId()).thenReturn(31L); when(request.requestedById()).thenReturn(8L);
        when(request.businessHandlerCode()).thenReturn("handler"); when(request.bizType()).thenReturn("TEST");
        when(request.bizId()).thenReturn("source"); when(request.inputFileCode()).thenReturn("actual-source");
        when(workspace.request()).thenReturn(request);
        return new FileParseProcessorContext(7L, app, 9L, stage, payload, Map.of(), workspace, mock(FileParseWorkspaceWriter.class), 51L);
    }
}
