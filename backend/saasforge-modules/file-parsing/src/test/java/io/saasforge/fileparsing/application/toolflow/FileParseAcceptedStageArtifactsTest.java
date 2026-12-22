package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.stage.FileParseAcceptedStageArtifacts;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseAcceptedStageArtifactsTest {
    @Test void acceptedExportsAreNotAnIndividualForeachManifestAndKeepTheExistingReceiptContract() {
        var repository = mock(FileParseStageReceiptRepository.class);
        var receipt = mock(FileParseStageReceiptSnapshot.class);
        when(receipt.tenantId()).thenReturn(7L); when(receipt.sourceAppId()).thenReturn(21L); when(receipt.requestId()).thenReturn(10L);
        when(receipt.stageCode()).thenReturn(FileParseStageCode.PREPROCESS); when(receipt.stageAttempt()).thenReturn(1);
        when(receipt.requestGeneration()).thenReturn(1L); when(receipt.status()).thenReturn(FileParseStageReceiptStatus.SUCCEEDED);
        var ids = java.util.stream.LongStream.rangeClosed(1, 10001).mapToObj(Long::toString).toList();
        when(receipt.outputArtifactRefs()).thenReturn(Map.of("createdArtifactIds", ids));
        when(repository.findByRequestId(7L, 21L, 10L)).thenReturn(List.of(receipt));
        assertThat(new FileParseAcceptedStageArtifacts(repository, new JsonMapper()).preprocess(new FileParseExecutionScope(7L, 21L, 10L), 1).artifactIds()).hasSize(10001);
    }
}
