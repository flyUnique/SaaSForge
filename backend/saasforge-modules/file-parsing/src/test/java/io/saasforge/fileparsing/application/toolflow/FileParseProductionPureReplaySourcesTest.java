package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseProductionPureReplaySources;
import io.saasforge.fileparsing.core.toolflow.proof.ProjectionFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseProductionPureReplaySourcesTest {
    private final JsonMapper json = new JsonMapper();
    private final FileParseArtifactRepository artifacts = mock(FileParseArtifactRepository.class);
    private final FileParseGroupRepository groups = mock(FileParseGroupRepository.class);
    @Test void bothAppsResolveOnlyActualSourcesFromTheirVerifiedProjectionWithoutAFlowOrAttempt() {
        var resolver = new FileParseProductionPureReplaySources(artifacts, groups, json);
        for (Long app : List.of(11L, 12L)) {
            var source = json.valueToTree(Map.of("artifactId", "101", "checksumSha256", "a".repeat(64)));
            when(artifacts.findById(7L, app, 9L, 101L)).thenReturn(Optional.of(artifact(app)));
            var selection = selection(app);
            var result = resolver.resolve(selection, json.createArrayNode().add(source));
            assertThat(result).singleElement().satisfies(item -> {
                assertThat(item.sourceId()).isEqualTo(101L); assertThat(item.key()).isEqualTo("artifact:101");
                assertThat(item.sourceDigest()).isEqualTo("a".repeat(64)); assertThat(item.value()).isEqualTo(source);
            });
            var group = new FileParseGroup(21L, 7L, app, 9L, "actual", "DOCUMENT", 0, FileParseGroupState.CONFIRMED,
                    null, Map.of(), 1, "SYSTEM", null, "fixture", Instant.EPOCH, "SYSTEM", null, "fixture", Instant.EPOCH);
            when(groups.findById(7L, app, 9L, 21L)).thenReturn(Optional.of(group));
            var frame = selection.input().path("projection");
            assertThat(resolver.resolve(selection, json.createArrayNode().add(frame))).singleElement().satisfies(item -> {
                assertThat(item.sourceId()).isEqualTo(21L); assertThat(item.key()).isEqualTo("group:21");
            });
        }
    }
    @Test void forgedSourceAndForeignScopedNativeRowsAreRejected() {
        var resolver = new FileParseProductionPureReplaySources(artifacts, groups, json);
        var forged = json.valueToTree(Map.of("artifactId", "999", "checksumSha256", "a".repeat(64)));
        assertThatThrownBy(() -> resolver.resolve(selection(11L), json.createArrayNode().add(forged))).hasMessage("FLOW_PURE_REPLAY_SOURCE_INVALID");
        verifyNoInteractions(artifacts, groups);
        when(artifacts.findById(7L, 11L, 9L, 101L)).thenReturn(Optional.of(artifact(12L)));
        var source = selection(11L).input().at("/projection/source/artifacts");
        assertThatThrownBy(() -> resolver.resolve(selection(11L), source)).hasMessage("FLOW_PURE_REPLAY_SOURCE_INVALID");
    }
    private VerifiedQualitySelection selection(Long app) {
        var frame = json.valueToTree(Map.of("projection", Map.of("source", Map.of("groupId", "21", "rootCodes", List.of("p1"),
                "artifacts", List.of(Map.of("artifactId", "101", "checksumSha256", "a".repeat(64)))))));
        return new VerifiedQualitySelection(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L, app), 9L, FileParseStageCode.BUSINESS_MATCH),
                41L, "repair", List.of(new ProjectionFlowProof.Selection(71L, 71L, 1, 1, "b".repeat(64))), frame);
    }
    private FileParseArtifact artifact(Long app) {
        return new FileParseArtifact(101L, 7L, app, 9L, null, null, FileParseArtifactRole.INPUT, "file", "image/png", 8, "a".repeat(64),
                0, null, 2, 2, true, false, Map.of(), "SYSTEM", null, "fixture", Instant.EPOCH);
    }
}
