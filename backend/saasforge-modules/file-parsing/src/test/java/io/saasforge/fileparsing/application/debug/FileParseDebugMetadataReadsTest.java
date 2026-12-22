package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseDebugFilePort;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import io.saasforge.fileparsing.port.FileParseDebugSourceContentPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseDebugMetadataReadsTest {
    private final JsonMapper json = new JsonMapper();
    private final FileParseDebugRecords.Scope scope = new FileParseDebugRecords.Scope(7L,10L);
    private final SecurityContext current = new SecurityContext(new TenantContext(7L,"tenant","GENERIC","Tenant",0L),
            new AppContext(10L,"app","App",0L),new SecurityActor(PrincipalType.SYS_USER,9L,"User","INTERNAL"),
            Set.of(),Set.of(),List.of(),"trace").withSessionId(90L);
    private final io.saasforge.fileparsing.port.FileParseRequestRepository requests=mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class);
    private final io.saasforge.fileparsing.port.FileParseArtifactRepository artifacts=mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class);
    private final FileParseDebugRepository repository = mock(FileParseDebugRepository.class);
    private final FileParseDebugAuthorization authorization = mock(FileParseDebugAuthorization.class);
    private final FileParseDebugSourceContentPort content = mock(FileParseDebugSourceContentPort.class);
    private final FileParseDebugSourceService sources = spy(new FileParseDebugSourceService(
            requests,
            mock(io.saasforge.fileparsing.port.FileParseInputItemRepository.class),
            artifacts,
            mock(io.saasforge.fileparsing.port.FileParseGroupRepository.class),
            mock(io.saasforge.fileparsing.port.FileParseArtifactRelationRepository.class),
            mock(io.saasforge.fileparsing.port.FileParseStageReceiptRepository.class),
            mock(io.saasforge.fileparsing.port.FileParseExecutionUnitRepository.class),
            mock(io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository.class),content,
            mock(io.saasforge.fileparsing.port.FileParseDebugAiSourceEvidencePort.class),
            mock(FileParseDebugTargetService.class),authorization,mock(io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.class)));
    private final FileParseDebugCaseService cases = new FileParseDebugCaseService(repository,sources,
            mock(FileParseDebugFilePort.class),mock(FileParseGoldenComparator.class),mock(TransactionTemplate.class),json,Clock.systemUTC(),() -> 1000L);
    private final FileParseDebugOutputService outputs = mock(FileParseDebugOutputService.class);
    private final FileParseDebugRunService runs = new FileParseDebugRunService(repository,cases,null,sources,null,null,outputs,null,null,null,json,Clock.systemUTC(),() -> 1000L);
    private final FileParseVerifiedDebugSource source = source();
    private final FileParseDebugRecords.Revision revision = new FileParseDebugRecords.Revision(11L,scope,20L,1,null,100L,
            json.valueToTree(source),source.sourceDigest(),"expected","a".repeat(64),FileParseGoldenAssertions.exact(),9L,Instant.EPOCH);
    private FileParseVerifiedDebugSource source() { return source(100L); }
    private FileParseVerifiedDebugSource source(long requestId) {
        var selection = new FileParseDebugSourceSelection(requestId,List.of(new FileParseDebugSourceSelection.Root(null,null,List.of(101L),List.of())));
        var artifact = new FileParseArtifact(101L,7L,10L,requestId,102L,null,FileParseArtifactRole.INPUT,"input","image/png",12,
                "a".repeat(64),null,null,null,null,false,true,Map.of(),"SYS_USER",9L,null,Instant.EPOCH);
        var profile=FileParseDebugCasePlanTest.target(FileParseDebugCasePlanTest.PROFILE);
        var pins = List.of(new FileParseDebugRecords.Dependency(requestId,null,null,FileParseDebugRecords.DependencyKind.ARTIFACT,101L,
                CanonicalJson.sha256Hex(json.valueToTree(artifact)),"input",null),
                new FileParseDebugRecords.Dependency(requestId,null,null,FileParseDebugRecords.DependencyKind.PROFILE_VERSION,profile.versionId(),profile.digest(),null,null));
        var manifest = json.createObjectNode();
        manifest.set("selection",json.valueToTree(selection)); manifest.set("dependencies",json.valueToTree(pins));
        manifest.set("scope",json.valueToTree(scope)); manifest.put("mode","PARSE_COMPARE");
        manifest.set("request",json.valueToTree(Map.of("id",requestId,"profileId",30L,"profileVersionId",31L,
                "handler","target","bizType","GENERIC","bizId","source-"+requestId,"inputDigest","a".repeat(64))));
        for (var field:List.of("roots","preprocess","media")) manifest.putArray(field);
        var request=mock(io.saasforge.fileparsing.port.FileParseRequestSnapshot.class);
        when(request.requestId()).thenReturn(requestId); when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(10L);
        when(request.profileId()).thenReturn(30L); when(request.profileVersionId()).thenReturn(31L); when(request.businessHandlerCode()).thenReturn("target");
        when(request.bizType()).thenReturn("GENERIC"); when(request.bizId()).thenReturn("source-"+requestId); when(request.inputDigest()).thenReturn("a".repeat(64));
        when(requests.findSnapshotById(7L,10L,requestId)).thenReturn(Optional.of(request));
        when(artifacts.findByRequestId(7L,10L,requestId)).thenReturn(List.of(artifact));
        return new FileParseVerifiedDebugSource(scope,selection,FileParseDebugRecords.Mode.PARSE_COMPARE,"FULL","RETAIN",
                List.of(artifact),List.of(profile),List.of(),List.of(),List.of(),pins,manifest,CanonicalJson.sha256Hex(manifest));
    }
    private FileParseDebugRecords.Run run(long id) {
        var plan = new FileParseDebugPlan(FileParseDebugPlan.Side.CANDIDATE,100L,source.sourceDigest(),List.of(101L),
                source.sourceProfiles().getFirst(),json.createObjectNode(),List.of());
        var frozen = json.createObjectNode(); frozen.set("cases",json.valueToTree(List.of(new FileParseDebugPlan.Case(0,11L,List.of(plan)))));
        return new FileParseDebugRecords.Run(id,scope,FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.RunState.COMPLETED,
                "key-"+id,CanonicalJson.sha256Hex(frozen),frozen,9L,90L,null,0,0,1,1,0,0,0,0,Instant.EPOCH,Instant.EPOCH.plusSeconds(60),Instant.EPOCH.plusSeconds(1),null,null);
    }
    private FileParseDebugRecords.RunCase item(long runId) {
        return new FileParseDebugRecords.RunCase(runId+1,scope,runId,0,11L,FileParseDebugRecords.CaseState.PASS,1,null,null,null,null,"output","a".repeat(64),"diff",1,"a".repeat(64),null);
    }
    private void seedRun(FileParseDebugRecords.Run run) {
        when(repository.findRun(scope,run.runId())).thenReturn(Optional.of(run));
        when(repository.findRevision(scope,11L)).thenReturn(Optional.of(revision));
        when(repository.pageRunCases(scope,run.runId(),0,100)).thenReturn(List.of(item(run.runId())));
        when(outputs.material(run,run.runId()+1)).thenReturn(new FileParseDebugOutputService.Material(run,item(run.runId()),revision,source,source.sourceProfiles()));
    }
    @Test void runPageAuthorizesSharedSourcesOnceWithoutExecutionClosureOrBodyReads() {
        var first=run(30L); var second=run(40L); seedRun(first); seedRun(second);
        when(repository.pageRuns(scope,0,20)).thenReturn(List.of(first,second));
        doThrow(new AssertionError("metadata listing must not rebuild execution source closure")).when(sources).revalidateHistoricalHttp(any(),any(),any());
        assertThat(runs.page(current,0,20)).containsExactly(first,second);
        verify(repository,times(1)).findRevision(scope,11L);
        verify(content,times(1)).requireAvailable(any());
        verify(content,never()).read(any());
        verifyNoInteractions(outputs);
    }
    @Test void revisionListDoesNotReloadEachAlreadyLoadedRevisionOrRepeatCurrentAuthorization() {
        var owner=new FileParseDebugRecords.CaseRecord(20L,scope,"case","Case",List.of(),11L,false,9L,9L,0,Instant.EPOCH,Instant.EPOCH);
        when(repository.findCase(scope,20L)).thenReturn(Optional.of(owner));
        when(repository.findRevision(scope,11L)).thenReturn(Optional.of(revision));
        when(repository.caseRevisions(scope,20L)).thenReturn(List.of(revision));
        assertThat(cases.revisions(current,20L)).containsExactly(revision);
        verify(repository,never()).findRevision(any(),any());
        verify(authorization,times(1)).forHttpHistoricalTargets(any(),any(),any());
        verifyNoInteractions(content);
    }
    @Test void metadataSnapshotChecksNativeBindingButNeverDownloadsSourceBodies() {
        var run=run(30L); seedRun(run);
        assertThat(runs.metadataSnapshot(current,30L).cases()).containsExactly(item(30L));
        verify(content).requireAvailable(any()); verify(content,never()).read(any()); verifyNoInteractions(outputs);
        doThrow(new IllegalArgumentException("native binding revoked")).when(content).requireAvailable(any());
        assertThatThrownBy(() -> runs.metadataSnapshot(current,30L)).hasMessageContaining("binding revoked");
    }
    @Test void completeQueryRemainsASeparateContentAndCommandGuard() {
        var run=run(30L); seedRun(run);
        doThrow(new IllegalArgumentException("complete source proof required")).when(sources).revalidateHistoricalHttp(any(),any(),any());
        assertThatThrownBy(() -> runs.query(current,30L)).hasMessageContaining("complete source proof");
        verify(outputs).material(run,31L);
    }
    @Test void requestAndExpectedBindingArePartOfTheLocalDeduplicationIdentity() {
        var read=sources.metadataRead(current);
        read.authorize(source,List.of(),true);
        read.authorize(source(200L),List.of(),true);
        verify(authorization).forHttpHistoricalTargets(current,100L,source.sourceProfiles());
        verify(authorization).forHttpHistoricalTargets(current,200L,source.sourceProfiles());
        verify(content,times(2)).requireAvailable(any());
    }
    @Test void failedAuthorityNeverPoisonsALaterRowInTheSameFilteredPage() {
        var first=run(30L); var second=run(40L); seedRun(first); seedRun(second);
        when(repository.pageRuns(scope,0,20)).thenReturn(List.of(first,second));
        doThrow(new SecurityException("revoked")).when(authorization).forHttpHistoricalTargets(any(),any(),any());
        assertThat(runs.page(current,0,20)).isEmpty();
        verify(authorization,times(2)).forHttpHistoricalTargets(any(),any(),any());
        verifyNoInteractions(content);
    }
    @Test void metadataScopesRejectAnotherAppTenantOrSessionBeforeReusingAnyAuthority() {
        for (long[] owner:List.of(new long[]{8,10},new long[]{7,11})) {
            var foreign=new SecurityContext(new TenantContext(owner[0],"tenant","GENERIC","Tenant",0L),
                    new AppContext(owner[1],"app","App",0L),current.actor(),Set.of(),Set.of(),List.of(),"trace").withSessionId(90L);
            assertThatThrownBy(() -> sources.metadataRead(foreign).authorize(source,List.of(),true)).hasMessageContaining("SCOPE");
        }
        assertThatThrownBy(() -> sources.metadataRead(current.withSessionId(null))).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(authorization,content);
    }

    private FileParseVerifiedDebugSource omitArtifacts() {
        return new FileParseVerifiedDebugSource(source.scope(),source.selection(),source.mode(),source.completeness(),source.retentionImpact(),
                List.of(),source.sourceProfiles(),source.roots(),source.preprocess(),source.media(),source.pinDependencies(),source.canonicalManifest(),source.sourceDigest());
    }
    @Test void runMetadataRejectsDeletedFrozenArtifactArraysEvenWithTheSameManifestDigest() {
        var changed=omitArtifacts();
        assertThat(changed.sourceDigest()).isEqualTo(source.sourceDigest());
        assertThatThrownBy(() -> sources.metadataRead(current).authorize(changed,List.of(),true)).hasMessageContaining("ARTIFACT");
    }
    @Test void runMetadataRejectsReboundBusinessIdentityBeforeUsingNewObjectAuthority() {
        var request=requests.findSnapshotById(7L,10L,100L).orElseThrow();
        when(request.bizId()).thenReturn("another-business-object");
        assertThatThrownBy(() -> sources.metadataRead(current).authorize(source,List.of(),true)).hasMessageContaining("REQUEST");
        verifyNoInteractions(authorization,content);
    }
    @Test void runMetadataRejectsAnOmittedProducerProfileEvenWithTheSameManifestDigest() {
        var producer=new io.saasforge.fileparsing.core.debug.FileParseDebugTarget(
                io.saasforge.fileparsing.core.debug.FileParseDebugTarget.Kind.PUBLISHED,30L,32L,1,null,
                "a".repeat(64),source.sourceProfiles().getFirst().definition());
        var pins=new java.util.ArrayList<>(source.pinDependencies());
        pins.add(new FileParseDebugRecords.Dependency(100L,null,null,FileParseDebugRecords.DependencyKind.PROFILE_VERSION,32L,producer.digest(),null,null));
        var manifest=(tools.jackson.databind.node.ObjectNode)source.canonicalManifest(); manifest.set("dependencies",json.valueToTree(pins));
        var changed=new FileParseVerifiedDebugSource(source.scope(),source.selection(),source.mode(),source.completeness(),source.retentionImpact(),
                source.artifacts(),source.sourceProfiles(),source.roots(),source.preprocess(),source.media(),pins,manifest,CanonicalJson.sha256Hex(manifest));
        assertThatThrownBy(() -> sources.metadataRead(current).authorize(changed,List.of(),true)).hasMessageContaining("PROFILE");
    }

    @Test void revisionsLargerThanTheMemoBudgetAreConvertedOnlyOnceIncludingTheCurrentOwner() {
        var manifest=(tools.jackson.databind.node.ObjectNode)source.canonicalManifest();
        manifest.put("padding","x".repeat(2_000_001));
        var largeSource=new FileParseVerifiedDebugSource(source.scope(),source.selection(),source.mode(),source.completeness(),source.retentionImpact(),
                source.artifacts(),source.sourceProfiles(),source.roots(),source.preprocess(),source.media(),source.pinDependencies(),manifest,CanonicalJson.sha256Hex(manifest));
        var large=new FileParseDebugRecords.Revision(12L,scope,20L,1,null,100L,json.valueToTree(largeSource),largeSource.sourceDigest(),
                "expected","a".repeat(64),FileParseGoldenAssertions.exact(),9L,Instant.EPOCH);
        var owner=new FileParseDebugRecords.CaseRecord(20L,scope,"case","Case",List.of(),12L,false,9L,9L,0,Instant.EPOCH,Instant.EPOCH);
        when(repository.findCase(scope,20L)).thenReturn(Optional.of(owner));
        when(repository.findRevision(scope,12L)).thenReturn(Optional.of(large));
        when(repository.caseRevisions(scope,20L)).thenReturn(List.of(large));
        var observed=spy(cases);
        assertThat(observed.revisionDetails(current,20L)).extracting(FileParseDebugCaseService.RevisionDetail::revision).containsExactly(large);
        verify(observed,times(1)).frozen(large);
    }

}
