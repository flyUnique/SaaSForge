package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofMetadataRegistry;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseFlowProofMetadataRegistryTest {
    @Test void onlyAnExplicitOwningMetadataSourceCanGrantQualification() {
        var source = mock(FileParseFlowProofMetadataPort.class);
        var registry = new FileParseFlowProofMetadataRegistry(List.of(new FileParseFlowProofMetadataPort.Registration(
                Set.of(FileParseFlowOwner.Kind.PRODUCTION_STAGE), source)));
        var run = mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L, 21L), 10L, FileParseStageCode.PREPROCESS));
        registry.verifyOwner(run);
        verify(source).verifyOwner(run);
        assertThat(registry.supports(FileParseFlowOwner.Kind.PRODUCTION_STAGE)).isTrue();
        assertThat(registry.supports(FileParseFlowOwner.Kind.DEBUG_CASE)).isFalse();
        assertThatThrownBy(() -> new FileParseFlowProofMetadataRegistry(List.of()).verifyOwner(run))
                .hasMessage("FLOW_OWNER_PROOF_UNAVAILABLE");
    }

    @Test void competingSourcesAreAnAssemblyError() {
        var registration = new FileParseFlowProofMetadataPort.Registration(Set.of(FileParseFlowOwner.Kind.PRODUCTION_STAGE), mock(FileParseFlowProofMetadataPort.class));
        assertThatThrownBy(() -> new FileParseFlowProofMetadataRegistry(List.of(registration, registration)))
                .hasMessage("FLOW_OWNER_PROOF_AMBIGUOUS");
    }
}
