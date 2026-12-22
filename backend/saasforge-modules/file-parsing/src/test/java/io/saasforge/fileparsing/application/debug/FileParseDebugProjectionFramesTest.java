package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseDebugProjectionFramesTest {
    @Test void actualGoldenFrameHasNoGroupAndMetadataExpansionRetainsOriginalArtifact() {
        var fixture=new FileParseDebugFlowFixture();var child=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        var selected=fixture.owners.metadata(child.flowRun());
        var source=mock(FileParseVerifiedDebugSource.class);when(source.scope()).thenReturn(child.debugRun().scope());when(source.sourceDigest()).thenReturn(HASH);
        var artifact=new FileParseArtifact(401L,7L,10L,400L,null,null,FileParseArtifactRole.INPUT,"actual","image/png",100,HASH,0,null,10,20,true,false,Map.of(),"SYSTEM",null,"actual-source",NOW);
        when(source.artifacts()).thenReturn(List.of(artifact));
        var candidate=new FileParseDebugOutcome.Candidate("root-a",21L,List.of("artifact:401"),JSON.readTree("{\"field\":\"value\"}"),JSON.createArrayNode());
        var frame=FileParseDebugProjectionFrames.build(child.owner(),selected.plan(),source,List.of(candidate));
        assertThat(frame.path("source").has("groupId")).isFalse();assertThat(frame.at("/source/debugSource/artifactId").asString()).isEqualTo("401");
        assertThat(FileParseDebugProjectionFrames.verify(child.owner(),selected.plan(),source,frame,id->artifact)).isEqualTo(artifact);
        var forged=frame.deepCopy();((tools.jackson.databind.node.ObjectNode)forged.path("source")).put("runCaseId","999");
        assertThatThrownBy(()->FileParseDebugProjectionFrames.verify(child.owner(),selected.plan(),source,forged,id->artifact)).isInstanceOf(IllegalArgumentException.class);
        var wrong=new FileParseArtifact(401L,7L,11L,400L,null,null,artifact.artifactRole(),artifact.fileCode(),artifact.contentType(),100,HASH,0,null,10,20,true,false,Map.of(),"SYSTEM",null,"actual-source",NOW);
        assertThatThrownBy(()->FileParseDebugProjectionFrames.verify(child.owner(),selected.plan(),source,frame,id->wrong)).isInstanceOf(IllegalArgumentException.class);
        var unknown=new FileParseDebugOutcome.Candidate("other",21L,List.of("artifact:401"),candidate.value(),candidate.evidence());
        assertThatThrownBy(()->FileParseDebugProjectionFrames.build(child.owner(),selected.plan(),source,List.of(unknown))).isInstanceOf(IllegalArgumentException.class);
    }
}
