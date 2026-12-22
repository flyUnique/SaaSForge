package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeManifestResolver;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParseDebugRepository;
import io.saasforge.fileparsing.port.FileParseGroupRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseFlowNativeManifestResolverTest {
    private static final String HASH="a".repeat(64);
    private static final String SCHEMA="{\"type\":\"object\",\"properties\":{\"pages\":{\"type\":\"array\",\"maxItems\":3,\"x-flow-port\":\"PAGE_MANIFEST\",\"items\":{\"type\":\"object\",\"properties\":{\"source\":{\"type\":\"object\",\"additionalProperties\":true},\"pageIndex\":{\"type\":\"integer\"}},\"required\":[\"source\",\"pageIndex\"],\"additionalProperties\":false}}},\"required\":[\"pages\"],\"additionalProperties\":false}";
    private static FileParseFlowControlHarness fixture() {
        var f=new FileParseFlowControlHarness(FileParseFlowManifestTest.body("REQUIRE_ALL"),SCHEMA,"{\"pages\":[{\"source\":{\"artifactId\":\"61\",\"checksumSha256\":\""+HASH+"\"},\"pageIndex\":0}]}");
        f.manifest("pages",List.of("artifact:61/page:0"),List.of(f.run.inputPayload().json().path("pages").get(0).toString()));f.tick();return f;
    }
    private static FileParseArtifact artifact(Long tenant,Long app,Long request,String digest) {
        return new FileParseArtifact(61L,tenant,app,request,31L,40L,FileParseArtifactRole.PREPROCESS_PAGE,"page-file","image/png",20,digest,0,null,10,10,true,false,Map.of(),"SYSTEM",null,"job:90",FileParseFlowControlHarness.NOW);
    }
    private static FileParseFlowNativeManifestResolver resolver(FileParseFlowControlHarness f,FileParseArtifactRepository artifacts) {
        return resolver(f,artifacts,mock(FileParseGroupRepository.class));
    }
    private static FileParseFlowNativeManifestResolver resolver(FileParseFlowControlHarness f,FileParseArtifactRepository artifacts,FileParseGroupRepository groups) {
        var facts=mock(FileParseFlowProofRepository.class);when(facts.read(any(),any())).thenAnswer(call->new FileParseFlowProofRepository.Snapshot(f.run,f.facts(),List.of(),List.of(),List.of()));
        var ids=new AtomicLong(700);
        return new FileParseFlowNativeManifestResolver(run->new FileParseFlowPlanResolver.Resolved(f.plan,false,false),facts,artifacts,
                groups,mock(FileParseDebugRepository.class),ids::incrementAndGet,Clock.fixed(FileParseFlowControlHarness.NOW,ZoneOffset.UTC),file->{throw new AssertionError("no inherited Debug source");});
    }
    @Test void resolvesOnlyActualScopedSourcesAndKeepsThePhysicalPageStable() {
        try(var f=fixture()) {
            var artifacts=mock(FileParseArtifactRepository.class);when(artifacts.findByIds(7L,21L,10L,List.of(61L))).thenReturn(List.of(artifact(7L,21L,10L,HASH)));
            var node=f.nodes.values().iterator().next().node();var source=f.run.inputPayload().json().path("pages");
            var items=resolver(f,artifacts).resolve(f.run,node,source);
            assertThat(items).hasSize(1);var item=items.getFirst();
            assertThat(item.sourceKind()).isEqualTo(FileParseFlowRuntimeRecords.SourceKind.ARTIFACT);
            assertThat(item.itemKey()).isEqualTo("artifact:61/page:0");assertThat(item.stableOrder()).isZero();
            assertThat(item.sourceId()).isEqualTo(61L);assertThat(item.sourceDigest()).isEqualTo(HASH);
            assertThat(item.inputPayload().json()).isEqualTo(source.get(0));
        }
    }
    @Test void manyPagesOfOneFileReadItsNativeMetadataOncePerExpansion() {
        String first="{\"source\":{\"artifactId\":\"61\",\"checksumSha256\":\""+HASH+"\"},\"pageIndex\":0}";
        String second=first.replace("pageIndex\":0","pageIndex\":1");
        try(var f=new FileParseFlowControlHarness(FileParseFlowManifestTest.body("REQUIRE_ALL"),SCHEMA,"{\"pages\":["+first+","+second+"]}")) {
            f.manifest("pages",List.of("artifact:61/page:0","artifact:61/page:1"),List.of(first,second));f.tick();
            var pdf=new FileParseArtifact(61L,7L,21L,10L,31L,40L,FileParseArtifactRole.INPUT,"pdf-file","application/pdf",20,HASH,null,null,null,null,true,false,Map.of(),"SYSTEM",null,"job:90",FileParseFlowControlHarness.NOW);
            var artifacts=mock(FileParseArtifactRepository.class);when(artifacts.findByIds(7L,21L,10L,List.of(61L))).thenReturn(List.of(pdf));
            var items=resolver(f,artifacts).resolve(f.run,f.nodes.values().iterator().next().node(),f.run.inputPayload().json().path("pages"));
            assertThat(items).extracting(FileParseFlowRuntimeRecords.ManifestItem::itemKey).containsExactly("artifact:61/page:0","artifact:61/page:1");
            org.mockito.Mockito.verify(artifacts,org.mockito.Mockito.times(1)).findByIds(7L,21L,10L,List.of(61L));
        }
    }
    @Test void differentFilesFreezeTheirExactDistinctMetadataInOneScopedBatch() {
        String first="{\"source\":{\"artifactId\":\"61\",\"checksumSha256\":\""+HASH+"\"},\"pageIndex\":0}";
        String second=first.replace("\"61\"","\"62\"");
        try(var f=new FileParseFlowControlHarness(FileParseFlowManifestTest.body("REQUIRE_ALL"),SCHEMA,"{\"pages\":["+first+","+second+"]}")) {
            f.manifest("pages",List.of("artifact:61/page:0","artifact:62/page:0"),List.of(first,second));f.tick();
            var one=artifact(7L,21L,10L,HASH);
            var two=new FileParseArtifact(62L,7L,21L,10L,31L,40L,one.artifactRole(),"second-file",one.contentType(),one.sizeBytes(),HASH,0,null,10,10,true,false,Map.of(),"SYSTEM",null,"job:90",one.createdAt());
            var artifacts=mock(FileParseArtifactRepository.class,call->{
                if(call.getMethod().getName().equals("findByIds")) {
                    assertThat(call.getArguments()).containsExactly(7L,21L,10L,List.of(61L,62L));return List.of(one,two);
                }
                if(call.getMethod().getName().equals("findById"))return Optional.of(call.getArgument(3).equals(61L)?one:two);
                return org.mockito.Answers.RETURNS_DEFAULTS.answer(call);
            });
            assertThat(resolver(f,artifacts).resolve(f.run,f.nodes.values().iterator().next().node(),f.run.inputPayload().json().path("pages"))).hasSize(2);
            assertThat(org.mockito.Mockito.mockingDetails(artifacts).getInvocations()).extracting(call->call.getMethod().getName()).containsExactly("findByIds");
        }
    }
    @Test void aMissingDuplicateOrUnrequestedBatchRowNeverFallsBackToIndividualReads() {
        var actual=artifact(7L,21L,10L,HASH);
        var extra=new FileParseArtifact(62L,7L,21L,10L,31L,40L,actual.artifactRole(),"extra",actual.contentType(),20,HASH,0,null,10,10,true,false,Map.of(),"SYSTEM",null,"job:90",actual.createdAt());
        for(List<FileParseArtifact> rows:List.of(List.<FileParseArtifact>of(),List.of(actual,actual),List.of(actual,extra))) {
            try(var f=fixture()) {
                var artifacts=mock(FileParseArtifactRepository.class);when(artifacts.findByIds(7L,21L,10L,List.of(61L))).thenReturn(rows);
                assertThatThrownBy(()->resolver(f,artifacts).resolve(f.run,f.nodes.values().iterator().next().node(),f.run.inputPayload().json().path("pages"))).isInstanceOf(IllegalArgumentException.class);
                assertThat(org.mockito.Mockito.mockingDetails(artifacts).getInvocations()).extracting(call->call.getMethod().getName()).containsExactly("findByIds");
            }
        }
    }
    private static FileParseFlowControlHarness groupFixture() {
        var types=io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.object(Map.of("pages",
                io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.array(io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema.projection(),3,"GROUP_MANIFEST")),java.util.Set.of("pages"));
        var frame=Map.of("source",Map.of("groupId","41","rootCodes",List.of(),"artifacts",List.of()),"candidates",List.of(),"retainedProblems",List.of(),"transformations",List.of(),"executions",List.of());
        String value=FileParseFlowControlHarness.JSON.writeValueAsString(frame);
        var f=new FileParseFlowControlHarness(FileParseFlowManifestTest.body("REQUIRE_ALL"),types.toString(),"{\"pages\":["+value+"]}");
        f.manifest("pages",List.of("group:41"),List.of(value));f.tick();return f;
    }
    private static io.saasforge.fileparsing.core.workspace.FileParseGroup group(io.saasforge.fileparsing.core.workspace.FileParseGroupState state) {
        return new io.saasforge.fileparsing.core.workspace.FileParseGroup(41L,7L,21L,10L,"actual-group","DOCUMENT",0,state,null,Map.of(),1,
                "SYSTEM",null,"job:90",FileParseFlowControlHarness.NOW,"SYSTEM",null,"job:90",FileParseFlowControlHarness.NOW);
    }
    @Test void extractionCannotExpandAnUnconfirmedRejectedCancelledOrCompletedGroup() {
        for(var state:List.of(io.saasforge.fileparsing.core.workspace.FileParseGroupState.DRAFT,
                io.saasforge.fileparsing.core.workspace.FileParseGroupState.REJECTED,io.saasforge.fileparsing.core.workspace.FileParseGroupState.CANCELLED,
                io.saasforge.fileparsing.core.workspace.FileParseGroupState.CANDIDATE_READY)) {
            try(var f=groupFixture()) {
                var groups=mock(FileParseGroupRepository.class);when(groups.findById(7L,21L,10L,41L)).thenReturn(Optional.of(group(state)));
                assertThatThrownBy(()->resolver(f,mock(FileParseArtifactRepository.class),groups).resolve(f.run,f.nodes.values().iterator().next().node(),f.run.inputPayload().json().path("pages")))
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }
    @Test void aConfirmedGroupUsesTheRealNativeGroupDigest() {
        try(var f=groupFixture()) {
            var groups=mock(FileParseGroupRepository.class);var group=group(io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED);
            when(groups.findById(7L,21L,10L,41L)).thenReturn(Optional.of(group));
            assertThat(resolver(f,mock(FileParseArtifactRepository.class),groups).resolve(f.run,f.nodes.values().iterator().next().node(),f.run.inputPayload().json().path("pages")))
                    .singleElement().satisfies(item->{assertThat(item.sourceKind()).isEqualTo(FileParseFlowRuntimeRecords.SourceKind.GROUP);assertThat(item.sourceId()).isEqualTo(41L);
                        assertThat(item.sourceDigest()).isEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(FileParseFlowControlHarness.JSON.valueToTree(group)));});
        }
    }
    @Test void foreignRequestAppTenantOrChangedChecksumCanNeverBecomeAManifest() {
        for(var invalid:List.of(artifact(7L,21L,11L,HASH),artifact(8L,21L,10L,HASH),artifact(7L,22L,10L,HASH),artifact(7L,21L,10L,"b".repeat(64)))) {
            try(var f=fixture()) {
                var artifacts=mock(FileParseArtifactRepository.class);when(artifacts.findByIds(7L,21L,10L,List.of(61L))).thenReturn(List.of(invalid));
                assertThatThrownBy(()->resolver(f,artifacts).resolve(f.run,f.nodes.values().iterator().next().node(),f.run.inputPayload().json().path("pages")))
                        .isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_MANIFEST_NATIVE_SOURCE_INVALID");
            }
        }
    }
    @Test void callerCannotSubstituteAnotherCollectionWithAnIdenticalPageNumber() {
        try(var f=fixture()) {
            var substituted=f.run.inputPayload().json().path("pages").deepCopy();
            ((tools.jackson.databind.node.ObjectNode)substituted.get(0).path("source")).put("artifactId","62");
            assertThatThrownBy(()->resolver(f,mock(FileParseArtifactRepository.class)).resolve(f.run,f.nodes.values().iterator().next().node(),substituted))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("FLOW_MANIFEST_NATIVE_SOURCE_INVALID");
        }
    }
}
