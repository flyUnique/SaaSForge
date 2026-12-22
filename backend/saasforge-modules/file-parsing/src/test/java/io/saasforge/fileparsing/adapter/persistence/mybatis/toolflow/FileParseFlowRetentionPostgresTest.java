package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowDependencyGuard;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DependencySnapshot;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

class FileParseFlowRetentionPostgresTest extends FileParseFlowPostgresSupport {
    @Test void cancellationAndQuotaExpiryNeverReleaseAStoredDependencyOrBroadenItsAppScope() {
        var run=freeze();var node=ready(run);var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        dependencies.bind(new DependencySnapshot(IDS.incrementAndGet(),SCOPE,run.id(),lease.attemptId(),"FILE",501L,"INPUT",HASH,NOW,lease.executionRef()));
        jdbc.update("update file_parse_flow_run set state='CANCELLED' where id=?",run.id());
        var guard=new FileParseFlowDependencyGuard(jdbc);
        assertThatThrownBy(()->tx.execute(status->{guard.requireUnreferenced(SCOPE,"FILE",501L);return null;}))
                .hasMessage("FLOW_DEPENDENCY_RETAINED");
        assertThatCode(()->tx.execute(status->{guard.requireUnreferenced(new FileParseFlowScope(7L,20L),"FILE",501L);return null;})).doesNotThrowAnyException();
        assertThatThrownBy(()->guard.requireUnreferenced(SCOPE,"FILE",501L)).hasMessage("FLOW_REFERENCE_TRANSACTION_REQUIRED");
    }
    @Test void cleanupGuardsCannotDropReferencesToActiveOrUnreviewedFlowOwners() {
        var run=freeze();var node=ready(run);var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        dependencies.bind(new DependencySnapshot(IDS.incrementAndGet(),SCOPE,run.id(),lease.attemptId(),"OCR_RECOGNITION",601L,"NATIVE_CALL",HASH,NOW,lease.executionRef()));
        var guard=new FileParseFlowDependencyGuard(jdbc);
        assertThatThrownBy(()->tx.execute(status->{guard.requireUnreferenced(SCOPE,"OCR_RECOGNITION",601L);return null;})).hasMessage("FLOW_DEPENDENCY_RETAINED");
        assertThatCode(()->tx.execute(status->{guard.requireUnreferenced(SCOPE,"OCR_RECOGNITION",602L);return null;})).doesNotThrowAnyException();
    }
    @Test void realFileMutationExtensionBlocksDeleteReplaceAndUnbindAcrossAppsWithoutAddingReadAuthorization() {
        var run=freeze();var node=ready(run);var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        dependencies.bind(new DependencySnapshot(IDS.incrementAndGet(),SCOPE,run.id(),lease.attemptId(),"FILE",501L,"INPUT",HASH,NOW,lease.executionRef()));
        var file=org.mockito.Mockito.mock(io.saasforge.file.domain.FileAsset.class);
        org.mockito.Mockito.when(file.tenantId()).thenReturn(7L);org.mockito.Mockito.when(file.fileId()).thenReturn(501L);
        var guard=new io.saasforge.fileparsing.adapter.toolflow.retention.FileParseFlowFileMutationGuard(new FileParseFlowDependencyGuard(jdbc));
        for(var action:java.util.List.of(io.saasforge.file.application.FileAccessAction.DELETE,io.saasforge.file.application.FileAccessAction.REPLACE)) {
            assertThatThrownBy(()->tx.execute(status->{guard.requireMutable(file,null,action);return null;})).hasMessage("FLOW_DEPENDENCY_RETAINED");
        }
        assertThatThrownBy(()->tx.execute(status->{guard.requireUnbind(file,null);return null;})).hasMessage("FLOW_DEPENDENCY_RETAINED");
        assertThatCode(()->guard.requireMutable(file,null,io.saasforge.file.application.FileAccessAction.DOWNLOAD)).doesNotThrowAnyException();
        assertThatCode(()->guard.requireMutable(file,null,io.saasforge.file.application.FileAccessAction.PREVIEW)).doesNotThrowAnyException();
    }

    @Test void boundedCleanupRechecksOwnerHoldsAndOriginalNativeCertaintyAndNeverTouchesAnotherApp() {
        var run=freeze();var node=ready(run);nodes.claim(node,authority(),CLOCK).orElseThrow();
        jdbc.update("update file_parse_request set status='FAILED',terminal_at=? where tenant_id=7 and source_app_id=10 and id=100",at(NOW.minusSeconds(172800)));
        jdbc.update("update file_parse_flow_run set state='CANCELLED' where id=?",run.id());
        jdbc.update("update async_job set status='CANCELLED' where tenant_id=7 and source_app_id=10 and job_id in (900,901,902)");
        var held=new java.util.concurrent.atomic.AtomicBoolean(true);var unknown=new java.util.concurrent.atomic.AtomicBoolean(true);
        io.saasforge.retention.port.RetentionHoldLookup holds=(context,target,ids,now)->held.get()&&target.equals("file-parse-request")?ids:java.util.Set.of();
        var locks=new java.util.ArrayList<String>();
        var cleanup=new MybatisFileParseFlowRetentionStore(store,holds,(tenant,app,target)->locks.add(target),ref->unknown.get());
        var context=new io.saasforge.retention.core.RetentionCleanupContext(7L,10L,970L,NOW,NOW,false,io.saasforge.retention.core.RetentionResourceScope.APP);
        org.assertj.core.api.Assertions.assertThat(tx.<Long>execute(status -> cleanup.deleteEligible(context, java.util.List.of(run.id()))).longValue()).isEqualTo(0L);
        held.set(false);
        org.assertj.core.api.Assertions.assertThat(tx.<Long>execute(status -> cleanup.deleteEligible(context, java.util.List.of(run.id()))).longValue()).isEqualTo(0L);
        unknown.set(false);
        var other=new io.saasforge.retention.core.RetentionCleanupContext(7L,20L,970L,NOW,NOW,false,io.saasforge.retention.core.RetentionResourceScope.APP);
        org.assertj.core.api.Assertions.assertThat(tx.<Long>execute(status -> cleanup.deleteEligible(other, java.util.List.of(run.id()))).longValue()).isEqualTo(0L);
        org.assertj.core.api.Assertions.assertThat(tx.<Long>execute(status -> cleanup.deleteEligible(context, java.util.List.of(run.id()))).longValue()).isEqualTo(1L);
        org.assertj.core.api.Assertions.assertThat(tx.<Long>execute(status -> cleanup.deleteEligible(context, java.util.List.of(run.id()))).longValue()).isEqualTo(0L);
        org.assertj.core.api.Assertions.assertThat(locks).contains("file-parse-request");
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_node where flow_run_id=?",Integer.class,run.id())).isZero();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from file_parse_request where id=100",Integer.class)).isEqualTo(1);
    }

    @Test void debugNativeLookupUsesTheScopedOriginalProbeEvenAfterTheRunWasCancelled() {
        var flow=runs.freeze(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.DebugOwner(SCOPE,700L,710L,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Side.CANDIDATE,"root-a",io.saasforge.fileparsing.core.stage.FileParseStageCode.EXTRACT,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,HASH,null),plan(),
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowInputSnapshot(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DefinitionReference(
                        io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.DefinitionKind.DEBUG_SNAPSHOT,null,"debug-run:700",
                        jdbc.queryForObject("select frozen_digest from file_parse_debug_run where id=700",String.class)),input().input()),
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowExecutionWindow(3,970L,null,1,DEADLINE,3L,1,"async-job:970/attempt:1"));
        var unknown=new java.util.concurrent.atomic.AtomicBoolean(true);
        io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeRetentionProbe probe=ref->{
            org.assertj.core.api.Assertions.assertThat(ref.scope()).isEqualTo(SCOPE);org.assertj.core.api.Assertions.assertThat(ref.runId()).isEqualTo(flow.id());return unknown.get();};
        var debug=new io.saasforge.fileparsing.adapter.persistence.mybatis.debug.PostgresFileParseDebugRepository(jdbc,tx,JSON,()->probe);
        jdbc.update("update file_parse_debug_run set state='CANCELLED',completed_at=? where id=700",at(NOW));
        var scope=new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,10L);
        org.assertj.core.api.Assertions.assertThat(debug.hasUnresolvedNativeCalls(scope,700L)).isTrue();
        unknown.set(false);org.assertj.core.api.Assertions.assertThat(debug.hasUnresolvedNativeCalls(scope,700L)).isFalse();
        org.assertj.core.api.Assertions.assertThat(debug.hasUnresolvedNativeCalls(new io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope(7L,20L),700L)).isFalse();
    }

    @Test void realJobDeletionCannotStrandOriginalFlowAuthorityAfterCancellation() {
        var run=freeze();var node=ready(run);nodes.claim(node,authority(),CLOCK).orElseThrow();
        jdbc.update("update file_parse_flow_run set state='CANCELLED' where id=?",run.id());
        var guard=new io.saasforge.fileparsing.adapter.retention.FileParseDebugJobRetentionGuard(jdbc);
        org.assertj.core.api.Assertions.assertThat(guard.blockedResourceIds(7L,java.util.Set.of(900L,901L,902L),NOW)).contains(900L);
        assertThatThrownBy(()->guard.beforeDelete(io.saasforge.security.ExecutionScope.APP,7L,10L,java.util.List.of(900L)))
                .hasMessage("DEBUG_RUN_RETAINS_JOB");
        assertThatCode(()->guard.beforeDelete(io.saasforge.security.ExecutionScope.APP,7L,20L,java.util.List.of(900L))).doesNotThrowAnyException();
    }

    @Test void aCommittedNewReferenceWinsTheSharedDeletionGuardRace() throws Exception {
        var run=freeze();var node=ready(run);var lease=nodes.claim(node,authority(),CLOCK).orElseThrow();
        var bound=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var binding=pool.submit(()->tx.executeWithoutResult(status->{
                dependencies.bind(new DependencySnapshot(IDS.incrementAndGet(),SCOPE,run.id(),lease.attemptId(),"FILE",501L,"INPUT",HASH,NOW,lease.executionRef()));
                bound.countDown();try {if(!release.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new IllegalStateException("release timed out");}
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new IllegalStateException(interrupted);}
            }));
            org.assertj.core.api.Assertions.assertThat(bound.await(5,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            var guard=new FileParseFlowDependencyGuard(jdbc);
            var deleting=pool.submit(()->tx.executeWithoutResult(status->guard.requireUnreferenced(SCOPE,"FILE",501L)));
            try {assertThatThrownBy(()->deleting.get(100,java.util.concurrent.TimeUnit.MILLISECONDS)).isInstanceOf(java.util.concurrent.TimeoutException.class);}
            finally {release.countDown();}
            binding.get(5,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(()->deleting.get(5,java.util.concurrent.TimeUnit.SECONDS)).hasRootCauseMessage("FLOW_DEPENDENCY_RETAINED");
        } finally {release.countDown();}
    }

    @Test void liveGoldenPinsAndUnreviewedCandidateProofsBlockOtherwiseExpiredFlowCleanup() {
        var run=freeze();var node=ready(run);nodes.claim(node,authority(),CLOCK).orElseThrow();
        jdbc.update("update file_parse_request set status='FAILED',terminal_at=? where id=100",at(NOW.minusSeconds(172800)));
        jdbc.update("update file_parse_flow_run set state='CANCELLED' where id=?",run.id());
        jdbc.update("update async_job set status='CANCELLED' where job_id in (900,901)");
        var context=new io.saasforge.retention.core.RetentionCleanupContext(7L,10L,970L,NOW,NOW,false,io.saasforge.retention.core.RetentionResourceScope.APP);
        var cleanup=new MybatisFileParseFlowRetentionStore(store,(c,t,ids,now)->java.util.Set.of(),(t,a,r)->{},ref->false);
        jdbc.update("""
                insert into file_parse_debug_source_pin(id,tenant_id,source_app_id,owner_type,owner_id,source_request_id,dependency_kind,
                    dependency_id,dependency_digest,closure_digest,bound_by_type,bound_execution_ref,bound_at)
                values(750,7,10,'RUN',700,100,'RECEIPT',400,?,?,'SYSTEM','retention-test',?)
                """,HASH,HASH,at(NOW));
        org.assertj.core.api.Assertions.assertThat(tx.<Long>execute(status->cleanup.deleteEligible(context,java.util.List.of(run.id()))).longValue()).isZero();
        jdbc.update("update file_parse_debug_source_pin set unbound_by_type='SYSTEM',unbound_execution_ref='retention-test',unbound_at=? where id=750",at(NOW));
        jdbc.update("""
                insert into file_parse_candidate_item(candidate_item_id,tenant_id,source_app_id,request_id,item_code,schema_version,candidate_digest,
                    issue_count,blocking_issue_count,state,safe_summary,version_no,created_by_type,created_by_ref,created_at,
                    updated_by_type,updated_by_ref,updated_at,profile_version_id,candidate_payload)
                values(760,7,10,100,'candidate','1',?,0,0,'READY','{}',0,'SYSTEM','retention-test',?,'SYSTEM','retention-test',?,500,'{}')
                """,HASH,at(NOW),at(NOW));
        org.assertj.core.api.Assertions.assertThat(tx.<Long>execute(status->cleanup.deleteEligible(context,java.util.List.of(run.id()))).longValue()).isZero();
        jdbc.update("update file_parse_candidate_item set state='REJECTED' where candidate_item_id=760");
        org.assertj.core.api.Assertions.assertThat(tx.<Long>execute(status->cleanup.deleteEligible(context,java.util.List.of(run.id()))).longValue()).isOne();
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("select count(*) from file_parse_candidate_item where candidate_item_id=760",Long.class)).isOne();
    }

}
