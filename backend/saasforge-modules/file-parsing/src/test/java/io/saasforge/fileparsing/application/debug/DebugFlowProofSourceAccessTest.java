package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import java.util.List;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DebugFlowProofSourceAccessTest {
    @Test void proofSourceMetadataUsesCurrentAuthorizationAndNativeSourceFreshnessWithoutAnyClaimOrFileBody() {
        var fixture=new FileParseDebugFlowFixture();var child=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        var selected=fixture.owners.metadata(child.flowRun());
        var cases=mock(FileParseDebugCaseService.class);var sources=mock(FileParseDebugSourceService.class);var files=mock(FileParseDebugFilePort.class);
        var saved=mock(FileParseVerifiedDebugSource.class);when(cases.frozen(selected.revision())).thenReturn(saved);
        var access=new DebugFlowSourceAccess(fixture.authority,fixture.repository,cases,sources,fixture.authorization,files);
        var expected=List.of(selected.plan().target());
        var metadata=access.sourceMetadata(child.debugRun(),child.runCase(),"actual-proof-read");
        assertThat(metadata.source()).isSameAs(saved);assertThat(metadata.targets()).isEqualTo(expected);
        verify(sources).revalidateExecutionMetadata(child.debugRun().scope(),child.debugRun().requestedBy(),"actual-proof-read",saved,expected);
        verify(fixture.authorization).forExecutionTargets(child.debugRun().scope(),child.debugRun().requestedBy(),"actual-proof-read",400L,expected);
        verifyNoInteractions(fixture.authority,files);
        org.mockito.Mockito.doThrow(new IllegalArgumentException("ACTUAL_SOURCE_UNAVAILABLE")).when(sources)
                .revalidateExecutionMetadata(child.debugRun().scope(),child.debugRun().requestedBy(),"actual-proof-read",saved,expected);
        assertThatThrownBy(()->access.sourceMetadata(child.debugRun(),child.runCase(),"actual-proof-read")).hasMessage("ACTUAL_SOURCE_UNAVAILABLE");
        verifyNoInteractions(fixture.authority,files);
    }
}
