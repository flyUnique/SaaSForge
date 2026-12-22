package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;

class FileParseFlowFencingPostgresTest extends FileParseFlowPostgresSupport {
    @Test void aNanosecondClockDoesNotBreakThePersistedLeaseFence() {
        var node=ready(freeze());
        var original=authority();
        var precise=new FlowExecutionAuthority(original.ownerGeneration(),original.flowGeneration(),original.parentJobId(),original.executionWindowNo(),
                original.deadline(),original.childJobId(),original.childJobAttempt(),original.supervisionGeneration(),original.supervisionAttempt(),
                original.inputDigest(),original.toolDigest(),original.leaseUntil().plusNanos(789));
        var lease=nodes.claim(node,precise,CLOCK).orElseThrow();
        assertThat(attempts.accept(lease,FileParseToolResult.success(object(1))).accepted()).isTrue();
    }
    @Test void twoWorkersCanOnlyClaimOneActualAttempt() throws Exception {
        var node=ready(freeze());
        try(var workers=Executors.newFixedThreadPool(2)) {
            Callable<Boolean> claim=() -> nodes.claim(node,authority(),CLOCK).isPresent();
            var result=workers.invokeAll(List.of(claim,claim));
            assertThat(List.of(result.get(0).get(),result.get(1).get())).containsExactlyInAnyOrder(true,false);
        }
        assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_attempt",Integer.class)).isEqualTo(1);
    }
    @Test void acceptedResultIsIdempotentAndNeverRewritten() {
        var node=ready(freeze());var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        var result=FileParseToolResult.success(object(1));
        assertThat(attempts.accept(lease,result).accepted()).isTrue();
        var charged=jdbc.queryForObject("select persisted_bytes from file_parse_flow_run",Long.class);
        assertThat(attempts.accept(lease,result).accepted()).isTrue();
        assertThat(jdbc.queryForObject("select persisted_bytes from file_parse_flow_run",Long.class)).isEqualTo(charged);
        assertThat(attempts.accept(lease,FileParseToolResult.success(object(2))).accepted()).isFalse();
        assertThat(nodes.find(node).orElseThrow().state()).isEqualTo(FileParseFlowNodeState.SUCCEEDED);
        assertThat(jdbc.queryForObject("select current_attempt from file_parse_flow_node",Integer.class)).isEqualTo(1);
    }
    @Test void wrongTokenGenerationChildAttemptCancellationAndExpiryNeverAccept() {
        for(String race:List.of("TOKEN","FLOW_GENERATION","OWNER_GENERATION","CHILD_ATTEMPT","CANCELLED","EXPIRED","RECEIPT")) {
            seed();var node=ready(freeze());var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
            if(race.equals("TOKEN")) lease=new FileParseFlowNodeLease(lease.node(),lease.attemptId(),lease.attemptNo(),lease.authority(),"wrong-token",lease.executionRef());
            else if(race.equals("FLOW_GENERATION")) jdbc.update("update file_parse_flow_run set generation=generation+1");
            else if(race.equals("OWNER_GENERATION")) jdbc.update("update file_parse_request set version_no=version_no+1 where id=100");
            else if(race.equals("CHILD_ATTEMPT")) jdbc.update("update async_job set attempts=2 where job_id=901");
            else if(race.equals("CANCELLED")) jdbc.update("update file_parse_request set status='CANCELLED' where id=100");
            else if(race.equals("EXPIRED")) jdbc.update("update async_job set timeout_at=? where job_id=901",at(NOW));
            else jdbc.update("update file_parse_stage_receipt set status='CANCELLED' where id=400");
            assertThat(attempts.accept(lease,FileParseToolResult.success(object(1))).accepted()).as(race).isFalse();
            assertThat(jdbc.queryForObject("select outcome from file_parse_flow_attempt",String.class)).isEqualTo("RUNNING");
        }
    }
    @Test void parentTickAttemptIsNotALongTermFenceButParentIdentityAndDeadlineAre() {
        var node=ready(freeze());var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        jdbc.update("update async_job set status='WAITING_RETRY',attempts=4 where job_id=900");
        assertThat(attempts.accept(lease,FileParseToolResult.success(object(1))).accepted()).isTrue();
        seed();node=ready(freeze());lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        jdbc.update("update async_job set status='SUCCEEDED' where job_id=900");
        assertThat(attempts.accept(lease,FileParseToolResult.success(object(1))).accepted()).isFalse();
    }
    @Test void claimRequiresItsBoundChildJobAndStrictDeadline() {
        var node=ready(freeze());var a=authority();
        var wrong=new FlowExecutionAuthority(a.ownerGeneration(),a.flowGeneration(),a.parentJobId(),a.executionWindowNo(),a.deadline(),902L,1,null,null,HASH,HASH,a.leaseUntil());
        assertThat(nodes.claim(node,wrong,CLOCK)).isEmpty();
        assertThat(nodes.claim(node,a,Clock.fixed(DEADLINE,ZoneOffset.UTC))).isEmpty();
        jdbc.update("update async_job set status='PENDING' where job_id=901");
        assertThat(nodes.claim(node,a,CLOCK)).isEmpty();
    }
    @Test void debugLeaseCannotBeReinterpretedAsANewerCaseAttempt() {
        var owner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner(SCOPE,700L,710L,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Side.BASELINE,"root",io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,HASH,null);
        var frozen=JSON.readTree(jdbc.queryForObject("select frozen_definition::text from file_parse_debug_run where id=700",String.class));
        var input=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DefinitionReference(
                        io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",
                        io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(frozen)),input().input());
        var run=runs.freeze(owner,plan(),input,new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow(3,970L,null,1,DEADLINE,3L,1,"async-job:970"));
        var node=ready(run);var a=new FlowExecutionAuthority(3,1,970L,1,DEADLINE,901L,1,3L,1,HASH,HASH,NOW.plusSeconds(60));
        var lease=nodes.claim(node,a,CLOCK).orElseThrow();
        jdbc.update("update file_parse_debug_run_case set attempt=2 where id=710");
        var forged=new FlowExecutionAuthority(3,1,970L,1,DEADLINE,901L,1,3L,2,HASH,HASH,NOW.plusSeconds(60));
        assertThat(attempts.accept(new FileParseFlowNodeLease(node,lease.attemptId(),lease.attemptNo(),forged,lease.leaseToken(),lease.executionRef()),FileParseToolResult.success(object(1))).accepted()).isFalse();
    }

}
