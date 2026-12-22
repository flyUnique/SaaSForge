package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseInitializationContributor;
import io.saasforge.fileparsing.port.FileParseMultimodalAiResult;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.security.SecurityContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParsePreparationStagesTest {
    private final JsonMapper mapper = new JsonMapper();

    @Test void initializationFreezesVersionedBusinessConfigurationOutsideCandidateContent() {
        var dictionary = new LinkedHashMap<String, Object>(); dictionary.put("value", "original");
        var contributor = new FileParseInitializationContributor() {
            @Override public String code() { return "dictionary"; }
            @Override public Map<String, Object> snapshot(FileParseProcessorContext context) {
                return Map.of("version", "dictionary-1", "entries", dictionary);
            }
        };
        var result = new BuiltinInitializationProcessor(List.of(contributor)).execute(context(FileParseStageCode.INITIALIZE));
        dictionary.put("value", "changed");
        var json = mapper.valueToTree(result.safePayload());
        assertThat(json.at("/parseContext/contributions/dictionary/entries/value").asText()).isEqualTo("original");
        assertThat(json.at("/parseContext/profileVersionId").asText()).isEqualTo("31");
        assertThat(json.at("/parseContext/configurationDigest").asText()).hasSize(64);
    }

    @Test void preparseProbesOnlyConfiguredLeadingPagesAndProducesPerGroupRoutingEvidence() {
        var calls = new ArrayList<ExecuteFileParseMultimodalAiCommand>();
        var processor = new DocumentPreparseProcessor(command -> {
            calls.add(command);
            var output = mapper.createObjectNode().put("documentType", "TYPE-A").put("confidence", 0.95);
            return new FileParseMultimodalAiResult(51L, null, output, false, 1, 1, Map.of(), mapper.createObjectNode());
        }, context -> {
            var security = mock(SecurityContext.class); when(security.appId()).thenReturn(11L);
            when(security.tenantId()).thenReturn(7L); return security;
        }, mapper);
        var result = processor.execute(context(FileParseStageCode.PREPARSE));
        assertThat(calls).singleElement().satisfies(command -> {
            assertThat(command.orderedArtifacts()).extracting(FileParseArtifact::artifactId).containsExactly(101L);
            assertThat(command.groupId()).isEqualTo(21L);
        });
        assertThat(mapper.valueToTree(result.safePayload()).at("/documentProbes/21/documentType").asText()).isEqualTo("TYPE-A");
    }

    private FileParseProcessorContext context(FileParseStageCode stage) {
        var request = mock(FileParseRequestSnapshot.class); when(request.profileVersionId()).thenReturn(31L);
        var group = mock(FileParseGroup.class); when(group.groupId()).thenReturn(21L);
        when(group.state()).thenReturn(io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED);
        var first = artifact(101L); var second = artifact(102L);
        var firstItem = mock(FileParseGroupItem.class); when(firstItem.groupId()).thenReturn(21L);
        when(firstItem.artifactId()).thenReturn(101L); when(firstItem.itemOrder()).thenReturn(0);
        var secondItem = mock(FileParseGroupItem.class); when(secondItem.groupId()).thenReturn(21L);
        when(secondItem.artifactId()).thenReturn(102L); when(secondItem.itemOrder()).thenReturn(1);
        var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(request);
        when(workspace.groups()).thenReturn(List.of(group)); when(workspace.artifacts()).thenReturn(List.of(first, second));
        when(workspace.groupItems()).thenReturn(List.of(secondItem, firstItem));
        return new FileParseProcessorContext(7L, 11L, 9L, stage, Map.of(),
                Map.of("aiUseCaseCode", "file-probe", "maxProbePages", 1,
                        "outputSchema", Map.of("type", "object")), workspace, null, 41L);
    }
    private FileParseArtifact artifact(Long id) {
        var value = mock(FileParseArtifact.class); when(value.artifactId()).thenReturn(id);
        when(value.tenantId()).thenReturn(7L); when(value.sourceAppId()).thenReturn(11L); when(value.requestId()).thenReturn(9L);
        when(value.artifactRole()).thenReturn(FileParseArtifactRole.PREPROCESS_PAGE); when(value.checksumSha256()).thenReturn("sha-" + id);
        return value;
    }
}
