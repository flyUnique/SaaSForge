package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.adapter.capability.FileParseTransformationProcessor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseAggregateReceiptReplayTest {

    @Test
    void persistedRootKeyOrderCannotInvalidateARealAggregateReceiptAtBuildOrAdoption() throws Exception {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        var aggregate = FileParseQualityProofVerifierTest.Fixture.stage(
                FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", Map.of());
        f.target = f.profile(List.of(aggregate));
        when(f.profiles.resolve(f.scope, null, 31L)).thenReturn(f.target);
        when(f.profiles.resolve(f.scope, 21L, 31L)).thenReturn(f.target);

        // A persisted JSONB ROOT and the prior stage envelope have identical values but different key order.
        JsonNode incoming = f.mapper.readTree("{\"pages\":[{\"text\":\"first\"},{\"text\":\"second\"}],\"tables\":[],\"textBlocks\":[],\"warnings\":[]}");
        JsonNode persisted = f.mapper.readTree("{\"pages\":[{\"text\":\"first\"},{\"text\":\"second\"}],\"tables\":[],\"warnings\":[],\"textBlocks\":[]}");
        var root = f.unit(f.plan("p1", 21L, null, null), f.scope,
                f.mapper.valueToTree(Map.of("extractedCandidate", persisted)), null, 2, null);
        when(f.units.findByRequest(f.scope)).thenReturn(List.of(root));
        var workspace = mock(FileParseStageWorkspaceView.class);
        when(workspace.request()).thenReturn(f.request);
        when(workspace.issues()).thenReturn(List.of());
        FileParseDocumentProfilePort boundProfiles = (scope, groupId, rootVersion) -> f.target;
        var context = new FileParseProcessorContext(7L, 1L, 9L, FileParseStageCode.AGGREGATE,
                Map.of("extractedUnitCandidates", List.of(Map.of("unitCode", "p1", "groupId", "21", "candidate", incoming))),
                Map.of(), workspace, null, 45L);
        var produced = new FileParseTransformationProcessor("builtin.aggregate", "1",
                FileParseProjectionTransformRegistry.builtins(f.mapper), boundProfiles, f.units, f.mapper)
                .execute(context);
        f.persistStage(aggregate, produced.safePayload(), 4, "previous-stage-output");
        JsonNode candidate = f.payload.path("normalizedCandidateGroups").get(0).path("candidate");

        assertThatCode(() -> f.build(candidate)).doesNotThrowAnyException();
        assertThatCode(f::adopt).doesNotThrowAnyException();
        assertThatThrownBy(() -> f.build(f.mapper.readTree("{\"pages\":[{\"text\":\"forged\"}]}")))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("quality proof");
    }
}
