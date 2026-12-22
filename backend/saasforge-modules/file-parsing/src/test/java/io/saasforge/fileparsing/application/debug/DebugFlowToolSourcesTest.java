package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowSourceAccess;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.adapter.toolflow.owner.DebugFlowOwnerAdapter;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.VerifiedDebugFlowPreclaim;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Metadata source binding only; body reads and provider calls are separate claimed capabilities. */
class DebugFlowToolSourcesTest {
    final FileParseDebugFlowFixture fixture=new FileParseDebugFlowFixture();
    final FileParseDebugOutputFilePort files=mock(FileParseDebugOutputFilePort.class);
    final DebugFlowToolSources sources=new DebugFlowToolSources(fixture.repository,files);
    final FileParseArtifact original=new FileParseArtifact(401L,7L,10L,400L,null,300L,FileParseArtifactRole.PREPROCESS_PAGE,
            "actual-original","image/png",1,HASH,0,null,10,20,true,false,Map.of(),"SYSTEM",null,"source-fixture",NOW);
    @Test void originalAndDebugReferencesRetainTheirActualIndependentIdentities() {
        var context=context(); var file=file(context,FileParseDebugPlan.Side.CANDIDATE);
        bind(context,file);
        var originalResult=sources.resolve(context.material(),context.selected(),Map.of("artifactId","401","checksumSha256",HASH));
        assertThat(originalResult.original()).isEqualTo(original); assertThat(originalResult.derived()).isNull();
        assertThat(originalResult.fileCode()).isEqualTo(original.fileCode());
        var derived=sources.resolve(context.material(),context.selected(),Map.of("debugTechnicalFileId","901","checksumSha256",file.digest()));
        assertThat(derived.original()).isEqualTo(original); assertThat(derived.derived()).isEqualTo(file);
        assertThat(derived.fileCode()).isEqualTo(file.fileCode()); assertThat(derived.geometry()).isEqualTo(file.geometry());
        verify(fixture.repository).findTechnicalFile(context.material().current().debugRun().scope(),100L,101L,901L);
        verify(files).requireTechnicalAvailable(context.material().requester(),file);
    }
    @Test void anotherSideOrWrongChecksumCannotBecomeAnInput() {
        var context=context(); var file=file(context,FileParseDebugPlan.Side.BASELINE); bind(context,file);
        assertThatThrownBy(() -> sources.resolve(context.material(),context.selected(),Map.of("debugTechnicalFileId","901","checksumSha256",file.digest())))
                .hasMessage("DEBUG_FLOW_SOURCE_REFERENCE_UNAVAILABLE");
        assertThatThrownBy(() -> sources.resolve(context.material(),context.selected(),Map.of("artifactId","401","checksumSha256","b".repeat(64))))
                .hasMessage("DEBUG_FLOW_SOURCE_REFERENCE_UNAVAILABLE");
        verifyNoInteractions(files);
    }
    @Test void aMissingPinOrUnownedTechnicalIdIsRejectedBeforeFileAccess() {
        var context=context(); var file=file(context,FileParseDebugPlan.Side.CANDIDATE); bind(context,file);
        when(fixture.repository.pinnedDependencies(context.material().current().debugRun().scope(),FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.of());
        assertThatThrownBy(() -> sources.resolve(context.material(),context.selected(),Map.of("debugTechnicalFileId","901","checksumSha256",file.digest())))
                .hasMessage("DEBUG_FLOW_SOURCE_REFERENCE_UNAVAILABLE");
        assertThatThrownBy(() -> sources.resolve(context.material(),context.selected(),Map.of("debugTechnicalFileId","999","checksumSha256",file.digest())))
                .hasMessage("DEBUG_FLOW_SOURCE_REFERENCE_UNAVAILABLE");
        verifyNoInteractions(files);
    }
    @Test void referenceUnionAndCanonicalIdStringsAreClosed() {
        var context=context();
        for(var reference:List.<Map<String,Object>>of(Map.of("artifactId","401","debugTechnicalFileId","901","checksumSha256",HASH),
                Map.of("artifactId",401L,"checksumSha256",HASH),Map.of("artifactId","0401","checksumSha256",HASH),
                Map.of("artifactId","401","checksumSha256",HASH,"appId","20")))
            assertThatThrownBy(() -> sources.resolve(context.material(),context.selected(),reference)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(files);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void inheritedTechnicalFilesKeepOriginalOwnershipAndRequireTheExactApprovedAncestorPin(boolean siblingPublished) {
        var originalContext=context();var originalCurrent=originalContext.material().current();
        var currentJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(originalCurrent.debugRun());
        currentJson.put("resumeFromRunId",50L);currentJson.put("reuseDepth",1);
        var currentRun=JSON.treeToValue(currentJson,FileParseDebugRecords.Run.class);
        var oldJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(currentRun);
        oldJson.put("runId",50L);oldJson.put("asyncJobId",71L);oldJson.put("state","COMPLETED");oldJson.put("errorCount",1);oldJson.put("outputBytes",1);oldJson.putNull("resumeFromRunId");oldJson.put("reuseDepth",0);
        var oldRun=JSON.treeToValue(oldJson,FileParseDebugRecords.Run.class);
        var oldCaseJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(originalCurrent.runCase());
        oldCaseJson.put("runCaseId",51L);oldCaseJson.put("runId",50L);oldCaseJson.put("state","ERROR");oldCaseJson.put("errorCode","TEST_ERROR");oldCaseJson.put("outputBytes",1);oldCaseJson.putNull("nextRunAt");
        var oldCase=JSON.treeToValue(oldCaseJson,FileParseDebugRecords.RunCase.class);
        var current=new VerifiedDebugFlowPreclaim(originalCurrent.flowRun(),originalCurrent.node(),currentRun,originalCurrent.runCase(),201L,1,originalCurrent.executionRef());
        var context=new Context(new DebugFlowSourceAccess.Preflight(current,originalContext.material().revision(),originalContext.material().source(),
                originalContext.material().targets(),originalContext.material().requester()),originalContext.selected());
        var fileJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(file(context,FileParseDebugPlan.Side.CANDIDATE));
        fileJson.put("runId",50L);fileJson.put("runCaseId",51L);fileJson.put("executionReference","async-job:71/attempt:1");
        var oldFile=JSON.treeToValue(fileJson,FileParseDebugTechnicalFile.class);
        when(fixture.repository.findRun(currentRun.scope(),100L)).thenReturn(Optional.of(currentRun));
        when(fixture.repository.findRun(currentRun.scope(),50L)).thenReturn(Optional.of(oldRun));
        when(fixture.repository.pageRunCases(currentRun.scope(),100L,0,100)).thenReturn(List.of(current.runCase()));
        if(siblingPublished) {
            var latestJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(current.runCase());latestJson.put("outputBytes",5L);
            when(fixture.repository.pageRunCases(currentRun.scope(),100L,0,100)).thenReturn(List.of(JSON.treeToValue(latestJson,FileParseDebugRecords.RunCase.class)));
        }
        when(fixture.repository.pageRunCases(currentRun.scope(),50L,0,100)).thenReturn(List.of(oldCase));
        when(fixture.repository.findTechnicalFile(currentRun.scope(),50L,51L,901L)).thenReturn(Optional.of(oldFile));
        var sourcePin=new FileParseDebugRecords.Dependency(400L,null,null,FileParseDebugRecords.DependencyKind.ARTIFACT,401L,
                CanonicalJson.sha256Hex(JSON.valueToTree(original)),original.fileCode(),0);
        when(context.material().source().pinDependencies()).thenReturn(List.of(sourcePin));
        var ancestorPin=FileParseDebugResumeChain.caseDependency(400L,oldCase);
        when(fixture.repository.pinnedDependencies(currentRun.scope(),FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.of(sourcePin,oldFile.dependency(),ancestorPin));
        var reference=Map.<String,Object>of("debugTechnicalFileId","901","checksumSha256",oldFile.digest());
        assertThatThrownBy(() -> sources.resolve(context.material(),context.selected(),reference)).hasMessage("DEBUG_REUSE_PROOF_UNAVAILABLE");
        verifyNoInteractions(files);
        var proof=mock(io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof.class);
        var qualifiedSources=new DebugFlowToolSources(fixture.repository,files,proof);
        var resolved=qualifiedSources.resolve(context.material(),context.selected(),reference);
        verify(proof).verify(oldFile);
        assertThat(resolved.derived()).isEqualTo(oldFile);assertThat(resolved.derived().runId()).isEqualTo(50L);
        assertThat(resolved.derived().executionReference()).isEqualTo("async-job:71/attempt:1");
        verify(files).requireTechnicalAvailable(context.material().requester(),oldFile);
        org.mockito.Mockito.clearInvocations(files);
        when(fixture.repository.pinnedDependencies(currentRun.scope(),FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.of(sourcePin,oldFile.dependency()));
        assertThatThrownBy(() -> qualifiedSources.resolve(context.material(),context.selected(),reference)).hasMessage("DEBUG_FLOW_SOURCE_REFERENCE_UNAVAILABLE");
        verifyNoInteractions(files);
        when(fixture.repository.findTechnicalFile(currentRun.scope(),100L,101L,901L)).thenReturn(Optional.of(oldFile));
        assertThatThrownBy(() -> qualifiedSources.resolve(context.material(),context.selected(),reference)).hasMessage("DEBUG_FLOW_SOURCE_REFERENCE_UNAVAILABLE");
        verifyNoInteractions(files);
    }
    @Test void ruleReplayCanReadAnIndependentlyParseCapturedSource() {
        var context=context(FileParseDebugRecords.Mode.RULE_REPLAY,FileParseDebugRecords.Mode.PARSE_COMPARE);
        var file=file(context,FileParseDebugPlan.Side.CANDIDATE);bind(context,file);
        var source=sources.resolve(context.material(),context.selected(),Map.of("artifactId","401","checksumSha256",HASH));
        assertThat(source.original()).isEqualTo(original);
        assertThat(context.material().current().debugRun().mode()).isEqualTo(FileParseDebugRecords.Mode.RULE_REPLAY);
        assertThat(context.material().source().mode()).isEqualTo(FileParseDebugRecords.Mode.PARSE_COMPARE);
        verifyNoInteractions(files);
    }
    private record Context(DebugFlowSourceAccess.Preflight material,DebugFlowOwnerAdapter.Selected selected) { }
    private Context context() {return context(FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.Mode.PARSE_COMPARE);}
    private Context context(FileParseDebugRecords.Mode runMode,FileParseDebugRecords.Mode captureMode) {
        var child=fixture.child("root-a",HASH,runMode);
        var node=mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);
        when(node.scope()).thenReturn(child.owner().scope()); when(node.flowRunId()).thenReturn(child.flowRun().id());
        when(node.currentJobId()).thenReturn(201L);
        var current=new VerifiedDebugFlowPreclaim(child.flowRun(),node,child.debugRun(),child.runCase(),201L,1,"async-job:201/attempt:1");
        var job=mock(io.saasforge.asynctask.core.AsyncJob.class);
        when(fixture.authority.requirePreclaim(child.lease().node(),job)).thenReturn(current);
        var selected=fixture.owners.prepare(child.lease().node(),job).selected();
        var source=mock(FileParseVerifiedDebugSource.class);
        when(source.artifacts()).thenReturn(List.of(original));
        when(source.scope()).thenReturn(child.debugRun().scope()); when(source.sourceDigest()).thenReturn(HASH);
        when(source.mode()).thenReturn(captureMode);
        when(source.media()).thenReturn(List.of(new FileParseVerifiedDebugSource.Media(401L,HASH,"image/png",10,20,null)));
        var requester=new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),new AppContext(10L,"app","App",0L),
                new SecurityActor(PrincipalType.SYS_USER,9L,"User","INTERNAL"),Set.of(),Set.of(),List.of(),"trace");
        return new Context(new DebugFlowSourceAccess.Preflight(current,selected.revision(),source,selected.targets(),requester),selected);
    }
    private void bind(Context context,FileParseDebugTechnicalFile file) {
        when(fixture.repository.findTechnicalFile(context.material().current().debugRun().scope(),100L,101L,901L)).thenReturn(Optional.of(file));
        var pin=new FileParseDebugRecords.Dependency(400L,null,null,FileParseDebugRecords.DependencyKind.ARTIFACT,401L,
                CanonicalJson.sha256Hex(JSON.valueToTree(original)),original.fileCode(),0);
        when(context.material().source().pinDependencies()).thenReturn(List.of(pin));
        when(fixture.repository.pinnedDependencies(context.material().current().debugRun().scope(),FileParseDebugRecords.OwnerType.RUN,100L))
                .thenReturn(List.of(pin,file.dependency()));
    }
    private FileParseDebugTechnicalFile file(Context context,FileParseDebugPlan.Side side) {
        return new FileParseDebugTechnicalFile(901L,context.material().current().debugRun().scope(),100L,101L,side,
                context.material().current().owner().sidePlanDigest(),"root-a","flow:1",HASH,HASH,400L,401L,HASH,HASH,
                FileParseDebugOutputFilePort.Role.INPUT_PNG,null,1901L,"actual-debug","c".repeat(64),1,
                new FileParseAffineGeometry(10,20,5,10,2,0,0,2,0,0),"async-job:201/attempt:1",NOW,0,null,301L);
    }
}
