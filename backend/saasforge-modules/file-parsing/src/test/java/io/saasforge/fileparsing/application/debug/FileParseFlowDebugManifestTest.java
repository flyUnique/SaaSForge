package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeManifestResolver;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalFile;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.core.debug.FileParseVerifiedDebugSource;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugOutputFilePort;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.HASH;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.JSON;
import static io.saasforge.fileparsing.application.debug.FileParseDebugCasePlanTest.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseFlowDebugManifestTest {
    private final java.util.List<FileParseDebugTechnicalFile> verifiedOriginals=new java.util.ArrayList<>();
    private final FileParseDebugFlowFixture fixture=new FileParseDebugFlowFixture();
    private final FileParseArtifact original=new FileParseArtifact(401L,7L,10L,400L,null,300L,FileParseArtifactRole.PREPROCESS_PAGE,
            "original","image/png",1,HASH,0,null,10,20,true,false,Map.of(),"SYSTEM",null,"source",NOW);
    private record Context(FileParseFlowRuntimeRecords.FlowRunSnapshot flow,FileParseFlowRuntimeRecords.NodeSnapshot node,
            io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan plan,FileParseFlowProofRepository proofs) { }
    private Context context(FileParseToolFlowTestRuntime runtime,boolean derived) {
        var child=fixture.child("root-a",HASH,FileParseDebugRecords.Mode.PARSE_COMPARE);
        var scope=child.debugRun().scope();var selection=new FileParseDebugSourceSelection(400L,List.of(new FileParseDebugSourceSelection.Root(21L,"root-a",List.of(401L),List.of())));
        var pin=new FileParseDebugRecords.Dependency(400L,null,null,FileParseDebugRecords.DependencyKind.ARTIFACT,401L,CanonicalJson.sha256Hex(JSON.valueToTree(original)),original.fileCode(),0);
        var manifest=JSON.valueToTree(Map.of("selection",selection,"dependencies",List.of(pin),"roots",List.of(),"preprocess",List.of(),"media",List.of()));
        var source=new FileParseVerifiedDebugSource(scope,selection,FileParseDebugRecords.Mode.PARSE_COMPARE,"FULL","PINNED",List.of(original),List.of(),List.of(),List.of(),List.of(),List.of(pin),manifest,CanonicalJson.sha256Hex(manifest));
        var oldRevision=fixture.repository.findRevision(scope,300L).orElseThrow();
        var oldSide=FileParseDebugPlan.frozenCase(child.debugRun(),child.runCase(),oldRevision).plans().getFirst();var oldTechnical=FileParseDebugTechnicalPlan.parse(oldSide);
        var technical=new FileParseDebugTechnicalPlan(1,oldTechnical.mode(),source.sourceDigest(),oldTechnical.targetDigest(),oldTechnical.implementationDigest(),oldTechnical.limits(),oldTechnical.outputSchema(),oldTechnical.stages(),oldTechnical.roots());
        var side=new FileParseDebugPlan(oldSide.side(),400L,source.sourceDigest(),oldSide.artifactIds(),oldSide.target(),JSON.createObjectNode().set(FileParseDebugTechnicalPlan.KEY,JSON.valueToTree(technical)),oldSide.routes());
        var frozen=JSON.valueToTree(Map.of("cases",List.of(new FileParseDebugPlan.Case(0,300L,List.of(side)))));
        var runJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(child.debugRun());runJson.set("frozenDefinition",frozen);runJson.put("frozenDigest",CanonicalJson.sha256Hex(frozen));
        var run=JSON.treeToValue(runJson,FileParseDebugRecords.Run.class);
        var revision=new FileParseDebugRecords.Revision(300L,scope,20L,1,null,400L,JSON.valueToTree(source),source.sourceDigest(),"expected",HASH,oldRevision.assertions(),9L,NOW);
        when(fixture.repository.findRun(scope,100L)).thenReturn(Optional.of(run));when(fixture.repository.pageRunCases(scope,100L,0,100)).thenReturn(List.of(child.runCase()));
        when(fixture.repository.findRevision(scope,300L)).thenReturn(Optional.of(revision));when(fixture.repository.pinnedDependencies(scope,FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.of(pin));
        String body="{\"type\":\"FOREACH\",\"id\":\"pages\",\"items\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"},\"parallelism\":2,\"failurePolicy\":\"REQUIRE_ALL\",\"body\":"+FileParseToolFlowTestRuntime.node("inspect","inspect","{}")+"}";
        String schema="{\"type\":\"object\",\"properties\":{\"pages\":{\"type\":\"array\",\"maxItems\":3,\"x-flow-port\":\"PAGE_MANIFEST\",\"items\":{\"type\":\"object\",\"additionalProperties\":true}}},\"required\":[\"pages\"],\"additionalProperties\":false}";
        var plan=runtime.compiler.compile(FileParseToolFlowTestRuntime.request(body,schema));
        var input=JSON.valueToTree(Map.of("pages",List.of(Map.of("source",Map.of(derived?"debugTechnicalFileId":"artifactId",derived?"901":"401","checksumSha256",HASH),"pageIndex",0))));
        var flowJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(child.flowRun());
        ((tools.jackson.databind.node.ObjectNode)flowJson.path("owner")).put("sidePlanDigest",side.digest());
        ((tools.jackson.databind.node.ObjectNode)flowJson.path("definition")).put("debugSnapshotDigest",run.frozenDigest());
        flowJson.put("planDigest",plan.digest());flowJson.put("inputDigest",CanonicalJson.sha256Hex(input));
        flowJson.set("inputPayload",JSON.valueToTree(new FileParseFlowRuntimeRecords.Payload(input,262144)));
        var flow=JSON.treeToValue(flowJson,FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        var key=FileParseFlowNodeIdentity.key(plan.digest(),"body",Map.of());
        var node=new FileParseFlowRuntimeRecords.NodeSnapshot(1001L,flow.owner().scope(),flow.id(),"body",key,null,null,null,FileParseFlowNodeDefinition.Kind.FOREACH,FileParseFlowNodeState.READY,0,1,null,null,null,null,null,null,null,"job:200",NOW,NOW,0);
        var facts=new FileParseFlowRuntimeRecords.FlowRuntimeSnapshot(0,NOW,Map.of(key,new FileParseFlowRuntimeRecords.NodeFact(node,null,null,null,null,false,null)),Map.of(),Map.of(),Map.of(),false,false,java.util.Set.of());
        var proofs=mock(FileParseFlowProofRepository.class);when(proofs.read(any(),any())).thenReturn(new FileParseFlowProofRepository.Snapshot(flow,facts,List.of(),List.of(),List.of()));
        return new Context(flow,node,plan,proofs);
    }
    private FileParseDebugTechnicalFile file(Context c,String originalDigest) {
        return new FileParseDebugTechnicalFile(901L,childScope(),100L,101L,FileParseDebugPlan.Side.CANDIDATE,
                ((io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner)c.flow().owner()).sidePlanDigest(),"root-a","page",HASH,HASH,400L,401L,originalDigest,HASH,
                FileParseDebugOutputFilePort.Role.INPUT_PNG,null,902L,"technical",HASH,20,io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(10,20,10,20),"job:201",NOW,0,null,1002L);
    }
    private static FileParseDebugRecords.Scope childScope() {return new FileParseDebugRecords.Scope(7L,10L);}
    private FileParseFlowNativeManifestResolver resolver(Context c) {
        var artifacts=mock(FileParseArtifactRepository.class);when(artifacts.findById(7L,10L,400L,401L)).thenReturn(Optional.of(original));
        return new FileParseFlowNativeManifestResolver(run->new FileParseFlowPlanResolver.Resolved(c.plan(),false,false),c.proofs(),artifacts,mock(FileParseGroupRepository.class),fixture.repository,()->700L,Clock.fixed(NOW,ZoneOffset.UTC),verifiedOriginals::add);
    }
    @Test void originalCapturedArtifactUsesItsOwnSourceKindAndActualPin() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var c=context(runtime,false);var items=resolver(c).resolve(c.flow(),c.node(),c.flow().inputPayload().json().path("pages"));
            assertThat(items.getFirst().sourceKind()).isEqualTo(FileParseFlowRuntimeRecords.SourceKind.DEBUG_SOURCE);
            assertThat(items.getFirst().sourceId()).isEqualTo(401L);
            when(fixture.repository.pinnedDependencies(childScope(),FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.of());
            assertThatThrownBy(()->resolver(c).resolve(c.flow(),c.node(),c.flow().inputPayload().json().path("pages"))).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void currentTechnicalFileKeepsItsIndependentIdentityAndOriginalSource() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var c=context(runtime,true);var file=file(c,HASH);
            when(fixture.repository.findTechnicalFile(childScope(),100L,101L,901L)).thenReturn(Optional.of(file));
            var pins=new java.util.ArrayList<>(fixture.repository.pinnedDependencies(childScope(),FileParseDebugRecords.OwnerType.RUN,100L));pins.addAll(file.dependencies());
            when(fixture.repository.pinnedDependencies(childScope(),FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.copyOf(pins));
            var result=resolver(c).resolve(c.flow(),c.node(),c.flow().inputPayload().json().path("pages"));
            assertThat(result.getFirst().sourceKind()).isEqualTo(FileParseFlowRuntimeRecords.SourceKind.DEBUG_TECHNICAL_FILE);
            assertThat(result.getFirst().sourceId()).isEqualTo(901L);
            assertThat(result.getFirst().itemKey()).isEqualTo("debug-file:901/page:0");
        }
    }
    @Test void inheritedTechnicalFileRequiresItsApprovedCasePinAndIndependentOriginalProof() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var c=context(runtime,true);var scope=childScope();var run=fixture.repository.findRun(scope,100L).orElseThrow();
            var item=fixture.repository.pageRunCases(scope,100L,0,100).getFirst();
            var currentJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(run);currentJson.put("resumeFromRunId",50L);currentJson.put("reuseDepth",1);
            var current=JSON.treeToValue(currentJson,FileParseDebugRecords.Run.class);
            var oldJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(run);oldJson.put("runId",50L);oldJson.put("asyncJobId",71L);oldJson.put("state","COMPLETED");oldJson.put("errorCount",1);oldJson.put("outputBytes",1);
            var old=JSON.treeToValue(oldJson,FileParseDebugRecords.Run.class);
            var oldCaseJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(item);oldCaseJson.put("runCaseId",51L);oldCaseJson.put("runId",50L);oldCaseJson.put("state","ERROR");oldCaseJson.put("errorCode","TEST_ERROR");oldCaseJson.put("outputBytes",1);oldCaseJson.putNull("nextRunAt");
            var oldCase=JSON.treeToValue(oldCaseJson,FileParseDebugRecords.RunCase.class);
            var oldFileJson=(tools.jackson.databind.node.ObjectNode)JSON.valueToTree(file(c,HASH));oldFileJson.put("runId",50L);oldFileJson.put("runCaseId",51L);oldFileJson.put("executionReference","job:71");
            var oldFile=JSON.treeToValue(oldFileJson,FileParseDebugTechnicalFile.class);
            when(fixture.repository.findRun(scope,100L)).thenReturn(Optional.of(current));when(fixture.repository.findRun(scope,50L)).thenReturn(Optional.of(old));
            when(fixture.repository.pageRunCases(scope,50L,0,100)).thenReturn(List.of(oldCase));when(fixture.repository.findTechnicalFile(scope,50L,51L,901L)).thenReturn(Optional.of(oldFile));
            var pins=new java.util.ArrayList<>(fixture.repository.pinnedDependencies(scope,FileParseDebugRecords.OwnerType.RUN,100L));pins.addAll(oldFile.dependencies());pins.add(FileParseDebugResumeChain.caseDependency(400L,oldCase));
            when(fixture.repository.pinnedDependencies(scope,FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.copyOf(pins));
            var result=resolver(c).resolve(c.flow(),c.node(),c.flow().inputPayload().json().path("pages"));
            assertThat(result.getFirst().sourceId()).isEqualTo(901L);
            assertThat(verifiedOriginals).containsExactly(oldFile);
            pins.removeIf(pin->pin.kind()==FileParseDebugRecords.DependencyKind.REUSED_RUN_CASE);
            when(fixture.repository.pinnedDependencies(scope,FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.copyOf(pins));
            assertThatThrownBy(()->resolver(c).resolve(c.flow(),c.node(),c.flow().inputPayload().json().path("pages"))).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void technicalFileCannotChangeItsCapturedOriginalSourceDigest() {
        try(var runtime=new FileParseToolFlowTestRuntime()) {
            var c=context(runtime,true);var file=file(c,"b".repeat(64));
            when(fixture.repository.findTechnicalFile(childScope(),100L,101L,901L)).thenReturn(Optional.of(file));
            var pins=new java.util.ArrayList<>(fixture.repository.pinnedDependencies(childScope(),FileParseDebugRecords.OwnerType.RUN,100L));pins.addAll(file.dependencies());
            when(fixture.repository.pinnedDependencies(childScope(),FileParseDebugRecords.OwnerType.RUN,100L)).thenReturn(List.copyOf(pins));
            assertThatThrownBy(()->resolver(c).resolve(c.flow(),c.node(),c.flow().inputPayload().json().path("pages")))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_MANIFEST_NATIVE_SOURCE_INVALID");
        }
    }
}
