package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDecision;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowRepositoryPostgresTest extends FileParseFlowPostgresSupport {
    @Test void freezeReturnsOneImmutableLogicalRunAndCopiesActualRequester() {
        var first=freeze(); assertThat(freeze()).isEqualTo(first);
        assertThat(first.requester().actorId()).isEqualTo(8L);
        assertThat(first.owner()).isEqualTo(owner());
        assertThat(runs.findOwned(owner())).contains(first);
        var changed=new FileParseFlowInputSnapshot(input().definition(),new FileParseFlowRuntimeRecords.Payload(object(2),262144));
        assertThatThrownBy(() -> runs.freeze(owner(),plan(),changed,window())).isInstanceOf(IllegalStateException.class);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run",Integer.class)).isEqualTo(1);
        jdbc.update("update file_parse_request set async_job_id=902 where id=100");
        assertThatThrownBy(FileParseFlowPostgresSupport::freeze).isInstanceOf(IllegalStateException.class);
    }
    @Test void scopedReadAndOwnerMutationCannotCrossAppOrTenantOrInventReferences() {
        var run=freeze();
        for(var wrong:List.of(new FileParseFlowScope(7L,20L),new FileParseFlowScope(8L,10L))) {
            assertThat(runs.find(new FileParseFlowRunRef(wrong,run.id()))).isEmpty();
            var wrongOwner=new FileParseFlowOwner.StageOwner(wrong,100L,FileParseStageCode.EXTRACT);
            assertThat(runs.findOwned(wrongOwner)).isEmpty();
            assertThatThrownBy(() -> runs.freeze(wrongOwner,plan(),input(),window())).isInstanceOf(IllegalArgumentException.class);
        }
        var missing=new FileParseFlowOwner.StageOwner(SCOPE,99999L,FileParseStageCode.EXTRACT);
        assertThatThrownBy(() -> runs.freeze(missing,plan(),input(),window())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void debugSidesRootsAndRepairRoundsNeverShareLogicalSlots() {
        var frozen=JSON.readTree(jdbc.queryForObject("select frozen_definition::text from file_parse_debug_run where id=700",String.class));
        var input=new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",CanonicalJson.sha256Hex(frozen)),input().input());
        var window=new FileParseFlowExecutionWindow(3,970L,null,1,DEADLINE,3L,1,"async-job:970");
        for(var side:FileParseFlowOwner.Side.values()) for(String root:List.of("root-a","root-b")) for(String round:List.of("initial","round1","round2")) {
            boolean repair=!round.equals("initial");
            var owner=new FileParseFlowOwner.DebugOwner(SCOPE,700L,710L,side,root,repair?FileParseStageCode.BUSINESS_MATCH:FileParseStageCode.EXTRACT,
                    repair?FileParseFlowOwner.Purpose.REPAIR:FileParseFlowOwner.Purpose.INITIAL_EXTRACT,repair?round:null,HASH,repair?HASH:null);
            assertThat(runs.freeze(owner,plan(),input,window).owner()).isEqualTo(owner);
        }
        assertThat(jdbc.queryForObject("select count(distinct flow_slot) from file_parse_flow_run",Integer.class)).isEqualTo(12);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_request",Integer.class)).isEqualTo(3);
    }
    @Test void evalRetryHasDistinctDecisionIdentityWithoutOverwritingPriorReceipt() {
        var run=freeze(); var node=ready(run);
        var a=decisions.append(new FlowDecision(node,1,FileParseFlowRuntimeRecords.DecisionType.EXPRESSION_EVAL,"expr/attempt/1",null,null,HASH,HASH,object(1),null,null,null,"async-job:901"));
        var b=decisions.append(new FlowDecision(node,1,FileParseFlowRuntimeRecords.DecisionType.EXPRESSION_EVAL,"expr/attempt/2",null,null,HASH,HASH,object(2),null,null,null,"async-job:901"));
        assertThat(a.id()).isNotEqualTo(b.id());
        assertThat(decisions.append(new FlowDecision(node,1,FileParseFlowRuntimeRecords.DecisionType.EXPRESSION_EVAL,"expr/attempt/1",null,null,HASH,HASH,object(1),null,null,null,"async-job:901")).id()).isEqualTo(a.id());
        assertThatThrownBy(() -> decisions.append(new FlowDecision(node,1,FileParseFlowRuntimeRecords.DecisionType.EXPRESSION_EVAL,"expr/attempt/1",null,null,HASH,HASH,object(9),null,null,null,"async-job:901"))).isInstanceOf(IllegalStateException.class);
        assertThat(decisions.list(node.run(),node.nodeId())).hasSize(2);
    }
    @Test void manifestIsFrozenAsACompleteSetWithStableOrderAndBoundedPaging() {
        var run=freeze();var ref=new FileParseFlowRunRef(SCOPE,run.id());
        var frozenNode=nodes.activate(ref,"body",HASH,null,null,null,io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition.Kind.FOREACH,null,"async-job:900");
        var node=new io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef(ref,frozenNode.id());
        var collection=CanonicalJson.sha256Hex(JSON.valueToTree(List.of("file-a/1","file-b/1")));
        var entries=List.of(new FileParseFlowRuntimeRecords.ManifestItem(IDS.incrementAndGet(),SCOPE,run.id(),node.nodeId(),"file-a/1",0,FileParseFlowRuntimeRecords.SourceKind.ARTIFACT,11L,HASH,collection,new FileParseFlowRuntimeRecords.Payload(object(1),262144),NOW,"async-job:900"),
                new FileParseFlowRuntimeRecords.ManifestItem(IDS.incrementAndGet(),SCOPE,run.id(),node.nodeId(),"file-b/1",1,FileParseFlowRuntimeRecords.SourceKind.ARTIFACT,12L,HASH,collection,new FileParseFlowRuntimeRecords.Payload(object(2),262144),NOW,"async-job:900"));
        // Source existence/provenance is checked by the native manifest port; repository freezes its accepted facts atomically.
        items.freeze(node,entries); items.freeze(node,entries);
        assertThat(items.page(node,0,1)).extracting(FileParseFlowRuntimeRecords.ManifestItem::itemKey).containsExactly("file-a/1");
        assertThat(items.page(node,1,1)).extracting(FileParseFlowRuntimeRecords.ManifestItem::itemKey).containsExactly("file-b/1");
        assertThatThrownBy(() -> items.freeze(node,entries.subList(0,1))).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> items.page(node,0,101)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void frozenStageInputUsesItsOwnBudgetRatherThanTheSmallerNodeOutputLimit() {
        var p=plan();var schema=new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(JSON.readTree("{\"type\":\"string\",\"maxLength\":400000}"));
        var largePlan=new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan(p.compilerVersion(),p.definition(),p.stageCode(),schema,p.nodeSchemas(),p.expressions(),p.tools(),p.limits(),p.cost(),p.digest());
        var large=new FileParseFlowInputSnapshot(input().definition(),new FileParseFlowRuntimeRecords.Payload(JSON.stringNode("a".repeat(300000)),20971520));
        var run=runs.freeze(owner(),largePlan,large,window());
        assertThat(runs.find(new FileParseFlowRunRef(SCOPE,run.id())).orElseThrow().inputPayload().json()).isEqualTo(large.input().json());
        assertThat(run.budget().persistedBytes()).isGreaterThan(300000);
    }

    @Test void firstInputMustMatchTheCompiledStagePort() {
        var invalid=new FileParseFlowInputSnapshot(input().definition(),new FileParseFlowRuntimeRecords.Payload(JSON.valueToTree(17),262144));
        assertThatThrownBy(() -> runs.freeze(owner(),plan(),invalid,window())).isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_run",Integer.class)).isZero();
    }

    @org.junit.jupiter.api.Test void anAcceptedRequestKeepsItsExactPublishedDefinitionAfterThatVersionRetires() {
        jdbc.update("update file_parse_profile_version set status='RETIRED' where app_id=10 and id=500");
        var retained=freeze();
        org.assertj.core.api.Assertions.assertThat(retained.definition().profileVersionId()).isEqualTo(500L);
    }

}
