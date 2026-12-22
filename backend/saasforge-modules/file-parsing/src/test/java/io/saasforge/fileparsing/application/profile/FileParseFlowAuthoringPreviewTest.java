package io.saasforge.fileparsing.application.profile;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.application.toolflow.query.FileParseFlowAuthoringService;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseFlowAuthoringPreviewTest {
    final FileParseProfileManagementApplicationService profiles = mock(FileParseProfileManagementApplicationService.class);
    SecurityContext context(long app) {
        return new SecurityContext(new TenantContext(7L, "tenant", "PLATFORM", "Tenant", 1L), new AppContext(app, "app-" + app, "App", 0L),
                Set.of(7L), new SecurityActor(PrincipalType.SYS_USER, 501L, "Test", "INTERNAL"), Set.of(), Set.of(), List.of(), null,
                Set.of(), Set.of(), "preview", AuthenticationMethod.BEARER, 901L);
    }
    void draft() {
        var detail = mock(FileParseProfileDetailView.class);
        var draft = mock(FileParseProfileVersionView.class);
        when(detail.profileCode()).thenReturn("parse"); when(detail.profileId()).thenReturn(12L); when(detail.draftVersion()).thenReturn(Optional.of(draft));
        when(draft.profileCode()).thenReturn("parse"); when(draft.profileId()).thenReturn(12L); when(draft.profileVersionId()).thenReturn(500L);
        when(draft.versionNo()).thenReturn(1); when(draft.status()).thenReturn(FileParseProfileVersion.Status.DRAFT);
        when(profiles.get(any(), eq("parse"))).thenReturn(detail);
    }
    @Test void realValidationCompilationHasNoToolEvaluationOrHostReadinessSideEffects() {
        draft();
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var schema = new FileParseFlowPortSchema(JsonContractSupport.strictMapper().readTree(FileParseToolFlowTestRuntime.EMPTY));
            var contract = new FileParseFlowStageSchema("controlled.extract", "1", "a".repeat(64), FileParseStageCode.EXTRACT, schema, new FileParseFlowPortSchema(JsonContractSupport.strictMapper().readTree("{\"type\":\"boolean\"}")));
            var admission = new FileParseFlowPublicationAdmission(runtime.compiler, stage -> contract,
                    (stage, target, plan) -> {throw new AssertionError("preview cannot grant or require Host publication");},
                    new ExpressionImplementationManifest(Map.of("preview-fixture", "sha256:" + "a".repeat(64)), Map.of(), Map.of()));
            var service = new FileParseFlowAuthoringService(profiles, () -> admission);
            var flow = FileParseFlowDefinition.parse(FileParseToolFlowTestRuntime.request(FileParseToolFlowTestRuntime.sequence(
                    FileParseToolFlowTestRuntime.node("inspect", "inspect", "{}"),
                    FileParseToolFlowTestRuntime.node("decide", "decide", "{\"accepted\":" + FileParseToolFlowTestRuntime.EVAL + "}"))).definition().toJson());
            var result = service.preview(context(2), "parse", FileParseStageCode.EXTRACT, flow);
            assertThat(result.profileVersionId()).isEqualTo(500L);
            assertThat(result.preview().plan().expressions()).hasSize(1);
            assertThat(result.preview().plan().expressions().values().iterator().next().identity().appId()).isEqualTo(2L);
            assertThat(runtime.evaluations).hasValue(0);
            verify(profiles).get(any(), eq("parse"));
        }
    }
    @Test void noServerCompilerIsExplicitlyUnavailableAndDoesNotCreateADraft() {
        var service = new FileParseFlowAuthoringService(profiles, () -> null);
        assertThatThrownBy(() -> service.preview(context(1), "parse", FileParseStageCode.EXTRACT,
                FileParseToolFlowTestRuntime.request(FileParseToolFlowTestRuntime.node("inspect", "inspect", "{}")).definition()))
                .hasMessage("FILE_PARSE_FLOW_PREVIEW_UNAVAILABLE");
        verifyNoInteractions(profiles);
    }
}
