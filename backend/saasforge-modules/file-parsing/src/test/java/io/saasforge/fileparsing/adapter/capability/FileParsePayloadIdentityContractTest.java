package io.saasforge.fileparsing.adapter.capability;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParsePayloadIdentityContractTest {

    @ParameterizedTest
    @MethodSource("invalidIds")
    void candidateGroupIdsMustBeCanonicalStrings(Object id) {
        assertThatThrownBy(() -> FileParseCandidateGroupPayloads.read(new tools.jackson.databind.json.JsonMapper(),
                Map.of(FileParseCandidateGroupPayloads.NORMALIZED,
                        List.of(Map.of("groupId", id, "candidate", Map.of("number", "1")))),
                FileParseCandidateGroupPayloads.NORMALIZED)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @MethodSource("invalidIds")
    void explicitPrincipalIdsMustBeCanonicalStrings(Object id) {
        var support = support();
        var context = new FileParseProcessorContext(7L, 11L, 301L, FileParseStageCode.BUSINESS_VALIDATE, Map.of());

        assertThatThrownBy(() -> support.businessContext(context,
                Map.of("principalId", id, "sessionId", "execution-1")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workspaceRestoresTheTrustedRequesterWithoutAnInputPrincipalOverride() {
        var context = workspaceContext(11L);

        assertThat(support().businessContext(context, Map.of()).principalId()).isEqualTo(501L);
        assertThatThrownBy(() -> support().businessContext(context, Map.of("principalId", "502")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> support().businessContext(context, Map.of("principalId", 501L)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workspaceCannotSupplyARequesterFromAnotherApp() {
        assertThatThrownBy(() -> support().businessContext(workspaceContext(12L), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void currentGroupWriterRoundTripsTheMaximumLongIdentityWithoutPrecisionLoss() {
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var group = new FileParseCandidateGroupPayloads.GroupCandidate(Long.MAX_VALUE,
                mapper.valueToTree(Map.of("number", "1")));

        var decoded = FileParseCandidateGroupPayloads.read(mapper,
                Map.of(FileParseCandidateGroupPayloads.NORMALIZED, FileParseCandidateGroupPayloads.write(List.of(group))),
                FileParseCandidateGroupPayloads.NORMALIZED);

        assertThat(decoded).extracting(FileParseCandidateGroupPayloads.GroupCandidate::groupId)
                .containsExactly(Long.MAX_VALUE);
    }

    private static Stream<Object> invalidIds() {
        return Stream.of(501L, 501.9, new BigInteger("9223372036854775808"), "0501", "+501", "0", "-1");
    }

    private static BusinessHandlerProcessorSupport support() {
        return new BusinessHandlerProcessorSupport(mock(FileParseBusinessHandlerRegistry.class), new tools.jackson.databind.json.JsonMapper());
    }

    private static FileParseProcessorContext workspaceContext(Long workspaceAppId) {
        var request = mock(FileParseRequestSnapshot.class);
        when(request.tenantId()).thenReturn(7L);
        when(request.sourceAppId()).thenReturn(workspaceAppId);
        when(request.requestId()).thenReturn(301L);
        when(request.requestedByType()).thenReturn("SYS_USER");
        when(request.requestedById()).thenReturn(501L);
        var workspace = mock(FileParseStageWorkspaceView.class);
        when(workspace.request()).thenReturn(request);
        return new FileParseProcessorContext(7L, 11L, 301L, FileParseStageCode.BUSINESS_VALIDATE, Map.of(),
                workspace, mock(FileParseWorkspaceWriter.class));
    }
}
