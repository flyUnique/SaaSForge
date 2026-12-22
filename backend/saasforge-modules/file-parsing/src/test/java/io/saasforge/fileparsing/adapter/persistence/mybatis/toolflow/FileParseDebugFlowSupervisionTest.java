package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRepository;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDebugFlowSupervisionTest extends FileParseFlowPostgresSupport {
    @Test void suspendedCaseKeepsItsRealSupervisionAcrossParentTicksAndCancellationInvalidatesTheChild() {
        var repository = new PostgresFileParseDebugRepository(jdbc, tx, JSON);
        var scope = new FileParseDebugRecords.Scope(7L, 10L);
        var currentCase = repository.pageRunCases(scope, 700L, 0, 100).getFirst();
        var actualLease = new FileParseDebugRecords.Lease(currentCase, 3);
        var frozen = repository.findRun(scope, 700L).orElseThrow();
        var owner = new FileParseFlowOwner.DebugOwner(SCOPE, 700L, 710L, FileParseFlowOwner.Side.BASELINE, "root-a", FileParseStageCode.EXTRACT,
                FileParseFlowOwner.Purpose.INITIAL_EXTRACT, null, HASH, null);
        var input = new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,
                null, "debug-run:700", frozen.frozenDigest()), input().input());
        var run = runs.freeze(owner, plan(), input, new FileParseFlowExecutionWindow(3, 970L, null, 1, DEADLINE, 3L, 1, "async-job:970"));
        var ref = new FileParseFlowRunRef(SCOPE, run.id());
        var supervision = repository.suspendCaseForFlow(actualLease, List.of(ref), NOW);
        assertThat(jdbc.queryForObject("select state from file_parse_debug_run_case where id=710", String.class)).isEqualTo("WAITING_NODES");
        assertThat(jdbc.queryForObject("select lease_until from file_parse_debug_run_case where id=710", java.sql.Timestamp.class)).isNull();
        jdbc.update("update async_job set status='WAITING_RETRY',attempts=2 where job_id=970");
        assertThat(repository.claimCase(scope, 700L, 710L, 3, NOW.plusSeconds(2), DEADLINE, 2)).isEmpty();
        assertThat(repository.flowSupervision(scope, 700L, 710L).orElseThrow()).isEqualTo(supervision);
        assertThat(jdbc.queryForObject("select attempt from file_parse_debug_run_case where id=710", Integer.class)).isOne();
        var node = ready(run);
        var authority = new FlowExecutionAuthority(3, 1, 970L, 1, DEADLINE, 901L, 1, 3L, 1, HASH, HASH, NOW.plusSeconds(60));
        var child = nodes.claim(node, authority, CLOCK).orElseThrow();
        assertThat(repository.cancel(scope, 700L, 8L, NOW.plusSeconds(3))).isTrue();
        assertThat(attempts.accept(child, io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult.success(object(1))).accepted()).isFalse();
        assertThatThrownBy(() -> repository.suspendCaseForFlow(actualLease, List.of(ref), NOW.plusSeconds(4))).isInstanceOf(IllegalStateException.class);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints={1,2})
    void flowChildrenUseActualLeasesWhileCaseWaitsAndNeverBecomeProductionOwners(int frontierWindow) {
        var repository = new PostgresFileParseDebugRepository(jdbc, tx, JSON);
        var scope = new FileParseDebugRecords.Scope(7L, 10L);
        var actualLease = new FileParseDebugRecords.Lease(repository.pageRunCases(scope,700L,0,100).getFirst(),3);
        var owner = new FileParseFlowOwner.DebugOwner(SCOPE,700L,710L,FileParseFlowOwner.Side.CANDIDATE,"root-b",
                FileParseStageCode.BUSINESS_MATCH,FileParseFlowOwner.Purpose.REPAIR,"round-b",HASH,"b".repeat(64));
        var frozen = repository.findRun(scope,700L).orElseThrow();
        var input = new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(
                FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",frozen.frozenDigest()),input().input());
        var run = runs.freeze(owner,plan(),input,new FileParseFlowExecutionWindow(3,970L,null,frontierWindow,DEADLINE,3L,1,"async-job:970"));
        repository.suspendCaseForFlow(actualLease,List.of(new FileParseFlowRunRef(SCOPE,run.id())),NOW);
        assertThat(runs.currentWindow(new FileParseFlowRunRef(SCOPE,run.id())).number()).isEqualTo(frontierWindow);
        jdbc.update("update async_job set status='WAITING_RETRY',attempts=2 where job_id=970");
        var node = ready(run);
        var a = new FlowExecutionAuthority(3,1,970L,frontierWindow,DEADLINE,901L,1,3L,1,HASH,HASH,NOW.plusSeconds(60));
        var lease = nodes.claim(node,a,CLOCK).orElseThrow();
        var authority = new MybatisFileParseDebugFlowAuthority(store,repository);
        var verified = authority.requireCurrent(lease);
        assertThat(verified.owner()).isEqualTo(owner);
        assertThat(verified.runCase().state()).isEqualTo(FileParseDebugRecords.CaseState.WAITING_NODES);
        assertThat(verified.flowRun().activeReceiptId()).isNull();
        assertThat(verified.flowRun().owner().kind()).isEqualTo(FileParseFlowOwner.Kind.DEBUG_CASE);
        var forged = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease(lease.node(),lease.attemptId(),lease.attemptNo(),lease.authority(),"replaced",lease.executionRef());
        assertThatThrownBy(() -> authority.requireCurrent(forged)).isInstanceOf(IllegalStateException.class);
    }

    @Test void bothSidesTwoRootsAndTwoRepairRoundsHaveDistinctRealSlots() {
        var repository = new PostgresFileParseDebugRepository(jdbc,tx,JSON);
        var scope = new FileParseDebugRecords.Scope(7L,10L);
        var frozen = repository.findRun(scope,700L).orElseThrow();
        var input = new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(
                FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",frozen.frozenDigest()),input().input());
        var refs = new java.util.ArrayList<FileParseFlowRunRef>();
        for (var side : FileParseFlowOwner.Side.values()) for (var root : List.of("root-a","root-b")) {
            for (var round : List.of("initial","repair-a","repair-b")) {
                boolean initial = round.equals("initial");
                var owner = new FileParseFlowOwner.DebugOwner(SCOPE,700L,710L,side,root,
                        initial?FileParseStageCode.EXTRACT:FileParseStageCode.BUSINESS_MATCH,
                        initial?FileParseFlowOwner.Purpose.INITIAL_EXTRACT:FileParseFlowOwner.Purpose.REPAIR,
                        initial?null:round,HASH,initial?null:"b".repeat(64));
                var run = runs.freeze(owner,plan(),input,new FileParseFlowExecutionWindow(3,970L,null,1,DEADLINE,3L,1,"async-job:970"));
                refs.add(new FileParseFlowRunRef(SCOPE,run.id()));
            }
        }
        assertThat(refs).hasSize(12).doesNotHaveDuplicates();
        var firstPage=runs.debugCase(SCOPE,700L,710L,0,5);
        assertThat(firstPage).hasSize(5);
        assertThat(runs.debugCase(SCOPE,700L,710L,firstPage.getLast().id(),100)).hasSize(7);
        assertThat(runs.debugCase(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,20L),700L,710L,0,100)).isEmpty();
        assertThat(runs.debugCase(SCOPE,700L,711L,0,100)).isEmpty();
        var lease = new FileParseDebugRecords.Lease(repository.pageRunCases(scope,700L,0,100).getFirst(),3);
        assertThatThrownBy(() -> repository.suspendCaseForFlow(lease,refs.subList(0,11),NOW))
                .hasMessage("DEBUG_FLOW_SUPERVISION_CLOSURE_MISMATCH");
        assertThat(repository.pageRunCases(scope,700L,0,100).getFirst().state()).isEqualTo(FileParseDebugRecords.CaseState.RUNNING);
        assertThat(repository.suspendCaseForFlow(lease,refs,NOW).flowRefs()).containsExactlyElementsOf(refs);
        assertThat(jdbc.queryForObject("select count(distinct flow_slot) from file_parse_flow_run where debug_run_id=700",Integer.class)).isEqualTo(12);
        assertThat(repository.findRun(new FileParseDebugRecords.Scope(7L,20L),700L)).isEmpty();
    }

    @Test void onlyCurrentParentTickCanAcquireOneRealFinalizeLeaseWithoutIncreasingCaseAttempt() {
        var repository = new PostgresFileParseDebugRepository(jdbc,tx,JSON);
        var scope = new FileParseDebugRecords.Scope(7L,10L);
        var frozen = repository.findRun(scope,700L).orElseThrow();
        var owner = new FileParseFlowOwner.DebugOwner(SCOPE,700L,710L,FileParseFlowOwner.Side.BASELINE,"root-a",
                FileParseStageCode.EXTRACT,FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,HASH,null);
        var input = new FileParseFlowInputSnapshot(new FileParseFlowRuntimeRecords.DefinitionReference(
                FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",frozen.frozenDigest()),input().input());
        var flow = runs.freeze(owner,plan(),input,new FileParseFlowExecutionWindow(3,970L,null,1,DEADLINE,3L,1,"async-job:970"));
        var lease = new FileParseDebugRecords.Lease(repository.pageRunCases(scope,700L,0,100).getFirst(),3);
        var supervision = repository.suspendCaseForFlow(lease,List.of(new FileParseFlowRunRef(SCOPE,flow.id())),NOW);
        var job = io.saasforge.asynctask.core.AsyncJob.create(new io.saasforge.asynctask.core.SubmitAsyncJobCommand(
                7L,10L,"file-parsing.debug","FILE_PARSE_DEBUG_RUN","700",java.util.Map.of("runId","700","frozenDigest",frozen.frozenDigest()),
                3,"actual-debug-parent",io.saasforge.asynctask.core.AsyncJobTriggerMode.SCHEDULED,0,java.time.Duration.ofSeconds(600)),
                970L,new io.saasforge.asynctask.core.AsyncJobRequester(io.saasforge.security.PrincipalType.SYS_USER,8L),null,NOW);
        job.markRunning(NOW); job.markRunning(NOW.plusSeconds(1));
        jdbc.update("update async_job set attempts=2 where job_id=970");
        assertThat(repository.flowDrained(supervision)).isFalse();
        assertThatThrownBy(() -> repository.resumeCaseFlow(supervision,job,NOW.plusSeconds(2))).hasMessage("DEBUG_FLOW_NOT_DRAINED");
        jdbc.update("update file_parse_flow_run set state='FAILED',safe_error_code='TEST_FAILURE' where id=?",flow.id());
        assertThat(repository.flowDrained(supervision)).isTrue();
        jdbc.update("update async_job set attempts=3 where job_id=970");
        assertThatThrownBy(() -> repository.resumeCaseFlow(supervision,job,NOW.plusSeconds(2))).hasMessage("DEBUG_FLOW_FINALIZE_PARENT_CHANGED");
        jdbc.update("update async_job set attempts=2 where job_id=970");
        jdbc.update("update async_job set timeout_at=? where job_id=970",at(NOW.plusSeconds(90)));
        var finalized = repository.resumeCaseFlow(supervision,job,NOW.plusSeconds(2));
        assertThat(finalized.lease().attempt()).isOne();
        assertThat(finalized.parentJobAttempt()).isEqualTo(2);
        assertThat(finalized.lease().runCase().leaseUntil()).as("mixed ordinary work uses the real persisted parent deadline, not an unrelated 30-second cutoff")
                .isEqualTo(NOW.plusSeconds(90));
        assertThat(finalized.lease().runCase().state()).isEqualTo(FileParseDebugRecords.CaseState.RUNNING);
        assertThat(finalized.lease().runCase().leaseToken()).isNotEqualTo(lease.runCase().leaseToken());
        assertThatThrownBy(() -> repository.resumeCaseFlow(supervision,job,NOW.plusSeconds(3))).hasMessage("DEBUG_FLOW_FINALIZE_FENCE_CHANGED");
        job.markRunning(NOW.plusSeconds(4));jdbc.update("update async_job set attempts=3 where job_id=970");
        var replacement=repository.resumeCaseFlow(supervision,job,NOW.plusSeconds(4));
        assertThat(replacement.lease().attempt()).isEqualTo(finalized.lease().attempt());
        assertThat(replacement.lease().runCase().leaseToken()).isNotEqualTo(finalized.lease().runCase().leaseToken());
        assertThat(replacement.lease().runCase().leaseUntil()).isEqualTo(NOW.plusSeconds(90));
    }

}
