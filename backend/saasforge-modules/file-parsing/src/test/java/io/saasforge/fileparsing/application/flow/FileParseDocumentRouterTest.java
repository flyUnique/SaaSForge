package io.saasforge.fileparsing.application.flow;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FixedTargetFileParseExecutionPolicy;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseCheckpointRepository;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseProfileRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDocumentRouterTest {
    private final JsonMapper mapper = new JsonMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-23T00:00:00Z"), ZoneOffset.UTC);
    private final FileParseProfileRepository profiles = mock(FileParseProfileRepository.class);
    private final FileParseExecutionUnitRepository units = mock(FileParseExecutionUnitRepository.class);
    private final FileParseBusinessHandler a = handler("handler-a");
    private final FileParseBusinessHandler b = handler("handler-b");

    @Test void businessRoutesDeclareASeparateParameterShapeAndManualCheckpoint() {
        var descriptor = new io.saasforge.fileparsing.adapter.capability.DocumentRouteProcessor(router()).descriptor();
        var schema = com.networknt.schema.SchemaRegistry.withDialect(com.networknt.schema.dialect.Draft202012.getInstance())
                .getSchema(descriptor.safeParameterSchema());
        assertThat(schema.validate(mapper.valueToTree(Map.of("providerCode", "sample", "providerVersion", "1")))).isEmpty();
        assertThat(schema.validate(mapper.valueToTree(Map.of("providerCode", "sample")))).isNotEmpty();
        assertThat(schema.validate(mapper.valueToTree(Map.of("providerCode", "sample", "providerVersion", "1", "routes", List.of())))).isNotEmpty();
        assertThat(descriptor.mayCreateCheckpointTypes()).extracting(Enum::name).contains("ROUTE_CONFIRMATION");
    }

    @Test void mixedDocumentGroupsSelectExactBusinessProfilesAndPageOrGroupUnits() {
        targets();
        var result = router().route(context(11L, "a", BigDecimal.ONE));
        assertThat(result.pending()).isNull();
        var plans = result.plans();
        assertThat(plans).hasSize(3);
        assertThat(plans).extracting(plan -> plan.profileVersionId()).containsExactly(31L, 31L, 32L);
        assertThat(plans).extracting(plan -> plan.artifactIds()).containsExactly(List.of(101L), List.of(102L), List.of(103L));
        assertThat(plans).extracting(plan -> plan.businessHandlerCode()).containsExactly("handler-a", "handler-a", "handler-b");
        assertThat(plans.getFirst().parameters()).containsEntry("ocrProviderCode", "volcengine");
        assertThat(plans).extracting(plan -> plan.inputDigest()).doesNotHaveDuplicates();
    }

    @Test void unknownOrLowConfidenceDocumentsAreNotSilentlyAssignedToABusinessHandler() {
        targets();
        assertThatThrownBy(() -> router().route(context(11L, "unknown", BigDecimal.ONE)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("UNRESOLVED");
        assertThatThrownBy(() -> router().route(context(11L, "a", new BigDecimal("0.3"))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("CONFIDENCE");
    }

    @Test void targetSelectionStaysInsideCurrentAppAndRechecksTargetBusinessAccess() {
        targets();
        assertThatThrownBy(() -> router().route(context(12L, "a", BigDecimal.ONE)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("target profile");
        doThrow(new SecurityException("target business denied")).when(b).requireAccess(any(), any(), any());
        assertThatThrownBy(() -> router().route(context(11L, "a", BigDecimal.ONE)))
                .isInstanceOf(SecurityException.class).hasMessageContaining("target business denied");
    }

    private FileParseDocumentRouter router() {
        org.mockito.Mockito.doAnswer(invocation ->
                new FileParseUnitSnapshot(501L, invocation.getArgument(0), invocation.getArgument(1),
                        FileParseUnitSnapshot.State.PENDING, invocation.getArgument(2), 0, null, null, null,
                        List.of(), null, true)).when(units).freeze(any(), any(), anyLong(), any());
        return new FileParseDocumentRouter(profiles, units, new FileParseBusinessHandlerRegistry(List.of(a, b)),
                context -> {
                    var security = mock(SecurityContext.class);
                    var actor = mock(SecurityActor.class);
                    when(actor.actorId()).thenReturn(5L);
                    when(actor.actorType()).thenReturn(io.saasforge.security.PrincipalType.SYS_USER);
                    when(security.sessionId()).thenReturn(null);
                    when(security.actor()).thenReturn(actor);
                    when(security.appId()).thenReturn(context.sourceAppId());
                    when(security.tenantId()).thenReturn(context.tenantId());
                    return security;
                }, mapper, clock, new FileParseExecutionPolicyRegistry(List.of(
                        new FixedTargetFileParseExecutionPolicy("local-only-v1", FileParseExecutionTarget.IN_PROCESS))),
                mock(FileParseRoutingConfiguration.class), mock(AsyncJobRepository.class),
                mock(FileParseCheckpointRepository.class));
    }

    private void targets() {
        for (String code : List.of("a", "b")) {
            var profile = mock(FileParseProfile.class);
            when(profile.status()).thenReturn(FileParseProfile.Status.ACTIVE);
            when(profiles.findProfile(11L, "doc-" + code)).thenReturn(Optional.of(profile));
            var version = mock(FileParseProfileVersion.class);
            when(version.appId()).thenReturn(11L);
            when(version.profileVersionId()).thenReturn(code.equals("a") ? 31L : 32L);
            when(version.businessHandlerCode()).thenReturn("handler-" + code);
            when(version.status()).thenReturn(FileParseProfileVersion.Status.PUBLISHED);
            when(version.contentHash()).thenReturn("profile-" + code);
            when(version.inputPolicy()).thenReturn(mock(FileParseProfileDefinition.InputPolicy.class));
            when(version.stageConfig()).thenReturn(List.of(new FileParseProfileDefinition.StageDefinition(
                    FileParseStageCode.EXTRACT, "document.ocr-extract", "1", "local-only-v1", 100, false,
                    Map.of("ocrProviderCode", code.equals("a") ? "volcengine" : "tencent"))));
            when(profiles.findVersion(11L, "doc-" + code, 1)).thenReturn(Optional.of(version));
        }
    }

    private FileParseProcessorContext context(Long app, String type, BigDecimal confidence) {
        var request = mock(FileParseRequestSnapshot.class);
        when(request.requestId()).thenReturn(9L); when(request.tenantId()).thenReturn(7L);
        when(request.sourceAppId()).thenReturn(app); when(request.versionNo()).thenReturn(2L);
        when(request.requestedById()).thenReturn(5L);
        when(request.requestedByType()).thenReturn("SYS_USER");
        when(request.bizType()).thenReturn("DOCUMENT"); when(request.bizId()).thenReturn("B-1");
        var workspace = mock(FileParseStageWorkspaceView.class);
        when(workspace.request()).thenReturn(request);
        var groups = List.of(group(21L, type, 0, confidence), group(22L, "b", 1, BigDecimal.ONE));
        var artifacts = List.of(artifact(101L), artifact(102L), artifact(103L));
        var items = List.of(item(21L, 101L, 0), item(21L, 102L, 1), item(22L, 103L, 0));
        when(workspace.groups()).thenReturn(groups);
        when(workspace.artifacts()).thenReturn(artifacts);
        when(workspace.groupItems()).thenReturn(items);
        return new FileParseProcessorContext(7L, app, 9L, FileParseStageCode.ROUTE,
                Map.of("businessHandlerCode", "untrusted", "bizId", "other"),
                Map.of("routes", List.of(route("a", "PAGE"), route("b", "GROUP"))), workspace, null, 41L);
    }
    private Map<String, Object> route(String type, String granularity) {
        return Map.of("routeCode", type, "when", Map.of("pointer", "/groupType", "equals", type),
                "profileCode", "doc-" + type, "profileVersionNo", 1, "granularity", granularity,
                "minimumConfidence", new BigDecimal("0.8"));
    }
    private FileParseBusinessHandler handler(String code) {
        var handler = mock(FileParseBusinessHandler.class); when(handler.handlerCode()).thenReturn(code); return handler;
    }
    private FileParseGroup group(Long id, String type, int order, BigDecimal confidence) {
        var group = mock(FileParseGroup.class); when(group.groupId()).thenReturn(id); when(group.groupType()).thenReturn(type);
        when(group.groupOrder()).thenReturn(order); when(group.state()).thenReturn(FileParseGroupState.CONFIRMED);
        when(group.confidence()).thenReturn(confidence); when(group.safeSummary()).thenReturn(Map.of()); return group;
    }
    private FileParseArtifact artifact(Long id) {
        var artifact = mock(FileParseArtifact.class); when(artifact.artifactId()).thenReturn(id);
        when(artifact.artifactRole()).thenReturn(FileParseArtifactRole.PREPROCESS_PAGE);
        when(artifact.checksumSha256()).thenReturn("sha256-" + id); return artifact;
    }
    private FileParseGroupItem item(Long groupId, Long artifactId, int order) {
        var item = mock(FileParseGroupItem.class); when(item.groupId()).thenReturn(groupId);
        when(item.artifactId()).thenReturn(artifactId); when(item.itemOrder()).thenReturn(order); return item;
    }
}
