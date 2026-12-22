package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowDerivedSources;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowRetainedFileProof;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources.Source;
import io.saasforge.fileparsing.core.debug.FileParseDebugFlowFileMetadata;
import io.saasforge.fileparsing.core.debug.FileParseDebugMedia;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort.Role;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DebugFlowDerivedSourcesTest {
    private static final String HASH="a".repeat(64);
    private static final class Fixture {
        final FileParseFlowRuntimeRecords.FlowRunSnapshot run=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        final DebugFlowRetainedFileProof retained=mock(DebugFlowRetainedFileProof.class);
        final FileParseFlowOwner.DebugOwner owner;
        final FileParseArtifact artifact=mock(FileParseArtifact.class);
        final Source base,first,second;
        final Map<Map<String,Object>,Source> sources=new HashMap<>();
        final tools.jackson.databind.JsonNode page;
        Fixture(Long app) {
            owner=new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(7L,app),100L,101L,FileParseFlowOwner.Side.CANDIDATE,"root-a",FileParseStageCode.EXTRACT,FileParseFlowOwner.Purpose.STAGE,null,HASH,null);
            when(run.owner()).thenReturn(owner);when(run.id()).thenReturn(1000L);when(run.planDigest()).thenReturn(HASH);
            when(artifact.tenantId()).thenReturn(7L);when(artifact.sourceAppId()).thenReturn(app);when(artifact.requestId()).thenReturn(400L);when(artifact.artifactId()).thenReturn(401L);when(artifact.checksumSha256()).thenReturn(HASH);when(artifact.pageIndex()).thenReturn(0);when(artifact.width()).thenReturn(100);when(artifact.height()).thenReturn(100);when(artifact.contentType()).thenReturn("image/png");
            base=new Source(artifact,null,100,100,null);first=source(app,901L,null);second=source(app,902L,901L);
            for(var source:List.of(base,first,second))sources.put(source.reference(),source);
            page=JsonContractSupport.strictMapper().valueToTree(Map.of("source",base.reference(),"pageIndex",0));
            original(first,1000L);original(second,1000L);
        }
        Source source(Long app,Long id,Long parent) {
            var file=mock(FileParseDebugTechnicalFile.class);var geometry=FileParseAffineGeometry.scale(100,100,100,100);
            when(file.id()).thenReturn(id);when(file.fileId()).thenReturn(id+10000);when(file.flowAttemptId()).thenReturn(id+20000);
            when(file.scope()).thenReturn(new FileParseDebugRecords.Scope(7L,app));when(file.runId()).thenReturn(100L);when(file.runCaseId()).thenReturn(101L);when(file.side()).thenReturn(FileParseDebugPlan.Side.CANDIDATE);when(file.rootCode()).thenReturn("root-a");when(file.planDigest()).thenReturn(HASH);when(file.callDigest()).thenReturn(HASH);
            when(file.sourceRequestId()).thenReturn(400L);when(file.sourceArtifactId()).thenReturn(401L);when(file.sourceDigest()).thenReturn(HASH);when(file.digest()).thenReturn(HASH);when(file.inputDigest()).thenReturn(HASH);when(file.parentTechnicalFileId()).thenReturn(parent);when(file.pageIndex()).thenReturn(0);when(file.role()).thenReturn(Role.INPUT_PNG);when(file.geometry()).thenReturn(geometry);
            when(file.media()).thenReturn(new FileParseDebugMedia("image/png",100,100,new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.SOURCE_ARTIFACT,null,null)));
            return new Source(artifact,file,100,100,geometry);
        }
        void original(Source source,Long producerRun) {
            var file=source.derived();var original=mock(DebugFlowRetainedFileProof.Original.class);var snapshot=mock(FileParseFlowProofRepository.Snapshot.class);var producer=mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
            when(producer.id()).thenReturn(producerRun);when(producer.owner()).thenReturn(owner);when(producer.planDigest()).thenReturn(HASH);when(snapshot.run()).thenReturn(producer);when(original.snapshot()).thenReturn(snapshot);
            var metadata=new FileParseDebugFlowFileMetadata(401L,HASH,file.parentTechnicalFileId(),file.geometry(),0,null,Map.of(),file.media());
            when(original.metadata()).thenReturn(metadata);when(retained.original(file)).thenReturn(original);
        }
    }
    @Test void bothAppsFollowActualFileParentsToTheExactFrozenPageWithoutCreatingAProductionIdentity() {
        for(Long app:List.of(21L,22L)) {
            var f=new Fixture(app);
            assertThat(DebugFlowDerivedSources.require(f.run,f.page,f.second.reference(),f.sources::get,f.retained)).isEqualTo(f.second);
            var fromPrepared=JsonContractSupport.strictMapper().valueToTree(Map.of("source",f.first.reference(),"sourceAnchor",f.base.reference(),"pageIndex",0));
            assertThat(DebugFlowDerivedSources.require(f.run,fromPrepared,f.second.reference(),f.sources::get,f.retained)).isEqualTo(f.second);
        }
    }
    @Test void aPreparedSelfFrameUsesTheActualFileAssetIdInsteadOfItsTechnicalId() {
        var f=new Fixture(21L);var actualFileId=f.first.derived().fileId();
        when(f.first.derived().geometry()).thenReturn(null);
        when(f.first.derived().media()).thenReturn(new FileParseDebugMedia("image/png",100,100,new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.SELF_FILE,null,null)));
        when(f.second.derived().media()).thenReturn(new FileParseDebugMedia("image/png",100,100,new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.NATIVE_FILE,actualFileId,null)));
        f.original(f.first,900L);f.original(f.second,1000L);
        var page=JsonContractSupport.strictMapper().valueToTree(Map.of("source",f.first.reference(),"sourceAnchor",f.base.reference(),"pageIndex",0));
        assertThat(DebugFlowDerivedSources.require(f.run,page,f.second.reference(),f.sources::get,f.retained)).isEqualTo(f.second);
    }
    @Test void wrongFlowForeignScopeChangedParentAndWrongFrameCannotAuthorizeBytes() {
        for(String invalid:List.of("flow","scope","parent","frame")) {
            var f=new Fixture(21L);
            if(invalid.equals("flow"))f.original(f.second,1001L);
            if(invalid.equals("scope"))when(f.second.derived().scope()).thenReturn(new FileParseDebugRecords.Scope(7L,22L));
            if(invalid.equals("parent"))when(f.second.derived().parentTechnicalFileId()).thenReturn(902L);
            if(invalid.equals("frame")) {
                when(f.second.derived().media()).thenReturn(new FileParseDebugMedia("image/png",100,100,new FileParseDebugMedia.Frame(FileParseDebugMedia.FrameKind.NATIVE_FILE,777L,null)));
                f.original(f.second,1000L);
            }
            assertThatThrownBy(()->DebugFlowDerivedSources.require(f.run,f.page,f.second.reference(),f.sources::get,f.retained)).hasMessage("DEBUG_FLOW_DERIVED_SOURCE_UNPROVEN");
        }
    }
}
