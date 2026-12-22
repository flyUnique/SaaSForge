package io.saasforge.fileparsing.application.flow;

import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RegisteredFileParseUnitExecutorTest {
    @Test void dispatchUsesFrozenProviderAndFiltersWorkspaceToTheSelectedGroupAndPages() {
        var descriptor = FileParseProcessorDescriptor.builder("test-extract", "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).build();
        var processor = new FileParseStageProcessor() {
            @Override public FileParseProcessorDescriptor descriptor() { return descriptor; }
            @Override public long maximumInputBytes() { return 1000; }
            @Override public long maximumOutputBytes() { return 1000; }
            @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
                return FileParseProcessorResult.success(Map.of("provider", context.safeParameters().get("ocrProviderCode"),
                        "handler", context.safeInputs().get("businessHandlerCode"),
                        "pages", context.requireWorkspace().artifacts().stream().map(FileParseArtifact::artifactId).toList(),
                        "evidence", context.requireWorkspace().sourceEvidenceArtifacts().stream().map(FileParseArtifact::artifactId).toList(),
                        "groups", context.requireWorkspace().groups().stream().map(FileParseGroup::groupId).toList()));
            }
        };
        var profile = mock(FileParseProfileVersion.class); when(profile.profileVersionId()).thenReturn(31L);
        when(profile.appId()).thenReturn(11L); when(profile.businessHandlerCode()).thenReturn("target");
        var handler = mock(FileParseBusinessHandler.class); when(handler.handlerCode()).thenReturn("target");
        var security = mock(SecurityContext.class); when(security.appId()).thenReturn(11L); when(security.tenantId()).thenReturn(7L);
        when(security.actor()).thenReturn(new SecurityActor(PrincipalType.SYS_USER, 5L, "test", "STAFF"));
        when(security.sessionId()).thenReturn(null);
        var executor = new RegisteredFileParseUnitExecutor(
                () -> new FileParseProcessorRegistry(List.of(processor), Optional.empty()),
                (scope, group, fallback) -> profile, new FileParseBusinessHandlerRegistry(List.of(handler)), context -> security);
        var request = mock(FileParseRequestSnapshot.class); when(request.profileVersionId()).thenReturn(30L);
        when(request.requestedByType()).thenReturn("SYS_USER"); when(request.requestedById()).thenReturn(5L); when(request.bizType()).thenReturn("DOCUMENT"); when(request.bizId()).thenReturn("B1");
        var selected = artifact(101L); var other = artifact(102L);
        var group = mock(FileParseGroup.class); when(group.groupId()).thenReturn(21L);
        var otherGroup = mock(FileParseGroup.class); when(otherGroup.groupId()).thenReturn(22L);
        var item = mock(FileParseGroupItem.class); when(item.groupId()).thenReturn(21L); when(item.artifactId()).thenReturn(101L);
        var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(request);
        when(workspace.artifacts()).thenReturn(List.of(selected, other)); when(workspace.groups()).thenReturn(List.of(group, otherGroup));
        when(workspace.sourceEvidenceArtifacts()).thenReturn(List.of(selected, other));
        when(workspace.groupItems()).thenReturn(List.of(item));
        var plan = new FileParseUnitPlan("p1", 21L, List.of(101L), 31L, "target", "test-extract", "1",
                Map.of("ocrProviderCode", "volcengine"), "input-digest", null, FileParseUnitKind.ROOT, null);
        var context = new FileParseProcessorContext(7L, 11L, 9L, FileParseStageCode.EXTRACT,
                Map.of("businessHandlerCode", "root"), Map.of(), workspace, null, 41L);
        var result = ((io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete) executor.execute(plan, context)).result();
        assertThat(result.safePayload()).containsEntry("provider", "volcengine").containsEntry("handler", "target")
                .containsEntry("pages", List.of(101L)).containsEntry("groups", List.of(21L))
                .containsEntry("evidence", List.of(101L, 102L));
        var foreign = artifact(103L);
        when(foreign.sourceAppId()).thenReturn(12L);
        when(workspace.sourceEvidenceArtifacts()).thenReturn(List.of(selected, foreign));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> executor.execute(plan, context))
                .isInstanceOf(IllegalArgumentException.class);
    }
    private FileParseArtifact artifact(Long id) {
        var artifact = mock(FileParseArtifact.class); when(artifact.artifactId()).thenReturn(id);
        when(artifact.tenantId()).thenReturn(7L); when(artifact.sourceAppId()).thenReturn(11L); when(artifact.requestId()).thenReturn(9L);
        return artifact;
    }
}
