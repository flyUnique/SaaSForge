package io.saasforge.fileparsing.application.quality;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseProjectionFlowReplayer;
import io.saasforge.fileparsing.core.quality.PostQualityProjection;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.proof.ProjectionFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.support.FileParsePureFlowFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static io.saasforge.fileparsing.application.quality.FileParseQualityProofVerifierTest.Fixture.stage;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseQualityFlowProjectionTest {
    @Test void durableAndReplayAcceptanceShareDeferredRootAndTraceSemantics() {
        var f=new FileParseQualityProofVerifierTest.Fixture();
        try(var installed=new FileParsePureFlowFixtures()) {
            var rules=Map.<String,Object>of("rules",Map.of("version","1","fields",List.of(Map.of("source","/textBlocks/0","target","/amount","type","decimal","repairOnInvalid",true))));
            var stage=installed.stage(FileParseStageCode.MAP,rules,1L,"profile");
            var root=f.unit(f.plan("p1",21L,null,null),f.scope,f.mapper.readTree("{\"extractedCandidate\":{\"textBlocks\":[\"bad\"]}}"),null,2,null);
            var candidates=List.of(new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate("p1",List.of("artifact:101"),f.mapper.readTree("{\"textBlocks\":[\"bad\"]}")));
            var input=new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Input(21L,stage,candidates,Map.of("p1",root),List.of(),List.of(),List.of(),List.of());
            var frame=f.mapper.createObjectNode();frame.set("source",f.mapper.valueToTree(Map.of("groupId","21","rootCodes",List.of("p1"),"artifacts",List.of(Map.of("artifactId","101","checksumSha256","a".repeat(64))))));
            frame.set("candidates",f.mapper.valueToTree(candidates));frame.putArray("retainedProblems");frame.putArray("transformations");frame.putArray("executions");
            var tool=installed.tools.require("projection.map","1");
            var result=tool.execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("projection",frame),rules,List.of()),
                    new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
            var output=new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(result.value().path("projection"),f.mapper.createObjectNode());
            var acceptance=new PostQualityProjection(f.mapper,installed.transforms).acceptFlow(input,output,"cleanedUnitCandidates");
            assertThat(acceptance.candidates()).hasSize(1);assertThat(acceptance.candidates().getFirst().value()).isEmpty();
            assertThat(acceptance.pending()).singleElement().satisfies(pending->{assertThat(pending.unitCode()).isEqualTo("p1");assertThat(pending.sourceResultDigest()).isEqualTo(root.resultDigest());});
            assertThat(acceptance.executions()).hasSize(1);assertThat(acceptance.problems()).isEmpty();
            var changed=result.value().path("projection").deepCopy();((tools.jackson.databind.node.ObjectNode)changed.path("source")).put("groupId","22");
            org.assertj.core.api.Assertions.assertThatThrownBy(()->new PostQualityProjection(f.mapper,installed.transforms).acceptFlow(input,
                new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(changed,f.mapper.createObjectNode()),"cleanedUnitCandidates")).hasMessage("FLOW_PROJECTION_GROUP_DRIFT");
        }
    }
    @Test void aggregateAcceptanceKeepsTheUnionOfAllActualRootSourceReferences() {
        var f=new FileParseQualityProofVerifierTest.Fixture();
        try(var installed=new FileParsePureFlowFixtures()) {
            var stage=installed.stage(FileParseStageCode.AGGREGATE,Map.of(),1L,"profile");
            var first=f.unit(f.plan("p1",21L,null,null),f.scope,f.mapper.readTree("{\"extractedCandidate\":{\"amount\":10}}"),null,2,null);
            var secondPlan=new io.saasforge.fileparsing.core.flow.FileParseUnitPlan("p2",21L,List.of(102L),31L,"handler","document.ocr-extract","1",Map.of(),"a".repeat(64),null,io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT,null);
            var secondRaw=f.mapper.readTree("{\"extractedCandidate\":{\"amount\":20}}");
            var second=new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(72L,f.scope,secondPlan,io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot.State.SUCCEEDED,2,1,null,secondRaw,
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(secondRaw),List.of(),null,false);
            var candidates=List.of(new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate("p1",List.of("artifact:101"),first.result().path("extractedCandidate")),
                new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate("p2",List.of("artifact:102"),second.result().path("extractedCandidate")));
            var input=new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Input(21L,stage,candidates,Map.of("p1",first,"p2",second),List.of(),List.of(),List.of(),List.of());
            var frame=f.mapper.createObjectNode();frame.set("source",f.mapper.valueToTree(Map.of("groupId","21","rootCodes",List.of("p1","p2"),"artifacts",List.of(
                Map.of("artifactId","101","checksumSha256","a".repeat(64)),Map.of("artifactId","102","checksumSha256","b".repeat(64))))));
            frame.set("candidates",f.mapper.valueToTree(List.of(new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate("p1",List.of("artifact:101","artifact:102"),f.mapper.readTree("{\"merged\":true}")))));
            frame.putArray("retainedProblems");frame.putArray("transformations");frame.putArray("executions");
            var result=new PostQualityProjection(f.mapper,installed.transforms).acceptFlow(input,new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(frame,f.mapper.createObjectNode()),"mappedUnitCandidates");
            assertThat(result.candidates()).singleElement().satisfies(candidate->assertThat(candidate.sourceRefs()).containsExactly("artifact:101","artifact:102"));
        }
    }
    @Test void standaloneGroupAcceptanceUsesTheActualGroupLabelWithoutInventingAUnit() {
        var f=new FileParseQualityProofVerifierTest.Fixture();
        try(var installed=new FileParsePureFlowFixtures()) {
            var rules=Map.<String,Object>of("rules",Map.of("version","1","trim",true));var stage=installed.stage(FileParseStageCode.CLEAN,rules,1L,"profile");
            var candidates=List.of(new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate("group-21",List.of("artifact:101"),f.mapper.readTree("{\"name\":\" one \"}")));
            var input=new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Input(21L,stage,candidates,Map.of(),List.of(),List.of(),List.of(),List.of());
            var frame=f.mapper.createObjectNode();frame.set("source",f.mapper.valueToTree(Map.of("groupId","21","rootCodes",List.of("group-21"),"artifacts",List.of(Map.of("artifactId","101","checksumSha256","a".repeat(64))))));
            frame.set("candidates",f.mapper.valueToTree(candidates));frame.putArray("retainedProblems");frame.putArray("transformations");frame.putArray("executions");
            var result=installed.tools.require("projection.clean","1").execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("projection",frame),rules,List.of()),new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
            var accepted=new PostQualityProjection(f.mapper,installed.transforms).acceptFlow(input,new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(result.value().path("projection"),f.mapper.createObjectNode()),"extractedCandidateGroups");
            assertThat(accepted.candidates()).singleElement().satisfies(candidate->assertThat(candidate.value().path("name").asString()).isEqualTo("one"));
            assertThat(accepted.traces()).isNotEmpty().allSatisfy(trace->{assertThat(trace.path("groupId").asString()).isEqualTo("21");assertThat(trace.has("unitCode")).isFalse();assertThat(trace.has("selectedUnitCode")).isFalse();});
            assertThat(accepted.pending()).isEmpty();
        }
    }
    @Test void aStandaloneGroupCannotManufactureDeferredConversionRootEvidence() {
        var f=new FileParseQualityProofVerifierTest.Fixture();
        try(var installed=new FileParsePureFlowFixtures()) {
            var rules=Map.<String,Object>of("rules",Map.of("version","1","fields",List.of(Map.of("source","/raw","target","/amount","type","decimal","repairOnInvalid",true))));
            var stage=installed.stage(FileParseStageCode.MAP,rules,1L,"profile");
            var candidates=List.of(new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate("group-21",List.of("artifact:101"),f.mapper.readTree("{\"raw\":\"bad\"}")));
            var input=new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Input(21L,stage,candidates,Map.of(),List.of(),List.of(),List.of(),List.of());
            var frame=f.mapper.createObjectNode();frame.set("source",f.mapper.valueToTree(Map.of("groupId","21","rootCodes",List.of("group-21"),"artifacts",List.of(Map.of("artifactId","101","checksumSha256","a".repeat(64))))));
            frame.set("candidates",f.mapper.valueToTree(candidates));frame.putArray("retainedProblems");frame.putArray("transformations");frame.putArray("executions");
            var result=installed.tools.require("projection.map","1").execute(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput(Map.of("projection",frame),rules,List.of()),new io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext.Pure());
            org.assertj.core.api.Assertions.assertThatThrownBy(()->new PostQualityProjection(f.mapper,installed.transforms).acceptFlow(input,
                new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(result.value().path("projection"),f.mapper.createObjectNode()),"extractedCandidateGroups")).hasMessage("FLOW_PROJECTION_DEFERRED_ROOT_REQUIRED");
        }
    }
    @Test void mixedNativeAndFlowStagesRetainTheExactRootOfEveryDeferredConversion() {
        var f = new FileParseQualityProofVerifierTest.Fixture();
        try (var installed = new FileParsePureFlowFixtures()) {
            var map = installed.stage(FileParseStageCode.MAP, Map.of("rules", Map.of("version", "1", "fields", List.of(Map.of(
                    "source", "/textBlocks/0", "target", "/amount", "type", "decimal", "repairOnInvalid", true)))), 1L, "profile");
            var profile = f.profile(List.of(stage(FileParseStageCode.CLEAN, "builtin.clean", "1", Map.of()), map,
                    stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", Map.of("rules", Map.of("version", "1", "arrayPolicy", "APPEND", "collectAt", "/items")))));
            var first = f.unit(f.plan("p1", 21L, null, null), f.scope, f.mapper.readTree("{\"extractedCandidate\":{\"textBlocks\":[\"bad\"]}}"), null, 2, null);
            var other = f.unit(f.plan("p2", 21L, null, null), f.scope, f.mapper.readTree("{\"extractedCandidate\":{\"textBlocks\":[\"unreadable\"]}}"), null, 2, null);
            var second = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(72L, other.scope(), other.plan(), other.state(), other.generation(),
                    other.attempt(), other.leaseUntil(), other.result(), other.resultDigest(), other.createdArtifactIds(), other.errorCode(), other.retryable());
            var replay = new FileParseProjectionFlowReplayer(installed.tools, installed.runtime.expressions, (selection,delta) -> { },
                    (selection,source) -> { throw new AssertionError("no loop"); });
            var result = new PostQualityProjection(f.mapper, installed.transforms).project(profile, Map.of(21L, profile), Map.of("p1", first, "p2", second), input -> {
                var json = f.mapper;
                var frame = json.createObjectNode();
                frame.set("source", json.valueToTree(Map.of("groupId", "21", "rootCodes", List.of("p1", "p2"), "artifacts",
                        List.of(Map.of("artifactId", "101", "checksumSha256", "a".repeat(64))))));
                frame.set("candidates", json.valueToTree(input.candidates())); frame.set("retainedProblems", json.valueToTree(input.retainedProblems()));
                frame.set("transformations", json.valueToTree(input.traces())); frame.set("executions", json.valueToTree(input.executions()));
                var selected = new VerifiedQualitySelection(new FileParseFlowOwner.StageOwner(new FileParseFlowScope(7L, 1L), 9L, FileParseStageCode.BUSINESS_MATCH),
                        f.receipt.receiptId(), "initial", List.of(new ProjectionFlowProof.Selection(71L, 71L, 2, 1, first.resultDigest()),
                        new ProjectionFlowProof.Selection(72L, 72L, 2, 1, second.resultDigest())), json.createObjectNode().set("projection", frame));
                var proof = replay.replay(selected, List.of(input.stage().frozenFlow().plan()));
                return new io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection.Output(proof.value().path("projection"), json.valueToTree(proof));
            });
            assertThat(result.pending()).extracting(PostQualityProjection.Pending::unitCode).containsExactly("p1", "p2");
            assertThat(result.pending()).extracting(PostQualityProjection.Pending::sourceResultDigest).containsExactly(first.resultDigest(), second.resultDigest());
            assertThat(result.flowProofs()).hasSize(1);
            assertThat(result.traces()).isNotEmpty();
        }
    }
}
