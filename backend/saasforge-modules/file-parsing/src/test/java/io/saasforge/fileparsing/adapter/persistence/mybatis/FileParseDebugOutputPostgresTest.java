package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.application.debug.FileParseDebugAuthorization;
import io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecution;
import io.saasforge.fileparsing.application.debug.FileParseDebugExecutionOwner;
import io.saasforge.fileparsing.application.debug.FileParseDebugOutputService;
import io.saasforge.fileparsing.application.debug.FileParseDebugReferenceService;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugPlan;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.CaseState;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.security.PrincipalType;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real PostgreSQL Run/AsyncJob/File/pin state; object storage is the explicit in-memory superclass fixture. */
class FileParseDebugOutputPostgresTest extends FileParseDebugOutputPostgresSupport {
    @Test void anErrorWithOnlyTechnicalStagingBytesHasNoReadableEvaluationResult() {
        var execution = running();
        // Mirror the already charged technical staging budget, then use the real terminal transition.
        jdbc.update("update file_parse_debug_run_case set output_bytes=1282 where id=802");
        jdbc.update("update file_parse_debug_run set output_bytes=1282 where id=800");
        var running = debug.pageRunCases(execution.scope(), 800L, 0, 100).getFirst();
        assertThat(debug.completeCase(new FileParseDebugRecords.Lease(running, execution.generation()), CaseState.ERROR,
                null, null, null, null, 0, "DEBUG_FLOW_EXECUTION_FAILED", NOW)).isTrue();
        var item = debug.pageRunCases(execution.scope(), 800L, 0, 100).getFirst();
        assertThat(item.outputBytes()).isEqualTo(1282);
        assertThat(item.outputFileCode()).isNull();
        assertThat(item.diffFileCode()).isNull();
        var service = outputService();
        for (boolean diff : List.of(false, true)) {
            assertThatThrownBy(() -> service.read(context(10, 7), 800L, 802L, diff, 1024))
                    .isInstanceOfSatisfying(ApplicationException.class, failure -> {
                        assertThat(failure.errorType()).isEqualTo(ErrorType.CONFLICT);
                        assertThat(failure.errorCode()).isEqualTo("DEBUG_RESULT_NOT_AVAILABLE");
                    });
        }
        assertThat(debug.pageRunCases(execution.scope(), 800L, 0, 100).getFirst()).isEqualTo(item);
    }
    @Test void actualRuleReplayUsesPersistedRunCaseSourceAndFileTruthWithoutChangingProductionFacts() {
        var execution=running();
        var current=context(10,7);
        var transforms=io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry.builtins(JSON);
        var planner=new io.saasforge.fileparsing.application.debug.FileParseDebugTechnicalPlanner(transforms,
                new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry(List.of()),
                io.saasforge.ocr.application.OcrExecutionProfileRegistry.empty(),JSON);
        var factory=new io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory(caseSource,targets,null,planner,JSON,cases);
        var prepared=factory.prepareHttp(current,selection(),FileParseDebugRecords.Mode.RULE_REPLAY,List.of(
                new io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory.TargetChoice(FileParseDebugPlan.Side.CANDIDATE,
                        io.saasforge.fileparsing.core.debug.FileParseDebugTarget.Kind.PUBLISHED,31L,0,null,List.of())));
        var fromRevision=factory.prepareRevisionHttp(current,debug.pageRunCases(execution.scope(),800L,0,100).getFirst().revisionId(),FileParseDebugRecords.Mode.RULE_REPLAY,List.of(
                new io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory.TargetChoice(FileParseDebugPlan.Side.CANDIDATE,
                        io.saasforge.fileparsing.core.debug.FileParseDebugTarget.Kind.PUBLISHED,31L,0,null,List.of())));
        assertThat(fromRevision.source().sourceDigest()).isEqualTo(prepared.source().sourceDigest());
        assertThat(fromRevision.plans().getFirst().digest()).isEqualTo(prepared.plans().getFirst().digest());
        tx.executeWithoutResult(status -> factory.revalidatePrepared(current,prepared));
        var caseItem=debug.pageRunCases(execution.scope(),800L,0,100).getFirst();
        var frozen=JSON.valueToTree(Map.of("cases",List.of(new FileParseDebugPlan.Case(0,caseItem.revisionId(),prepared.plans()))));
        String digest=CanonicalJson.sha256Hex(frozen);
        // Test fixture installs the admission snapshot before invoking the worker; no production mutation API exists.
        jdbc.update("update file_parse_debug_run set frozen_definition=?::jsonb,frozen_digest=? where id=800",JSON.writeValueAsString(frozen),digest);
        jdbc.update("update async_job set payload=jsonb_set(payload,'{frozenDigest}',to_jsonb(?::text)) where job_id=801",digest);
        var auth=new FileParseDebugAuthorization((scope,requester) -> {
            var actor=context(scope.sourceAppId(),scope.tenantId());
            return new io.saasforge.security.SecurityContext(actor.tenantContext(),actor.appContext(),actor.actor(),actor.roleCodes(),actor.permissionCodes(),actor.dataScopes(),actor.traceId());
        },requests,() -> new FileParseBusinessHandlerRegistry(List.of(handler,otherHandler)),() -> targets);
        var owners=new FileParseDebugExecutionOwner(debug,jobs,Clock.fixed(NOW,ZoneOffset.UTC),() -> auth);
        var replay=new io.saasforge.fileparsing.application.debug.FileParseRuleReplayService(owners,caseSource,factory,
                new io.saasforge.fileparsing.application.debug.FileParseRuleReplayEngine(transforms,JSON));
        var before=productionFacts();
        var result=replay.execute(execution,prepared.plans().getFirst().selection());
        assertThat(result.counts()).isEqualTo(new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator.Counts(1,1));
        assertThat(result.candidates().getFirst().value().path("fields").isObject()).isTrue();
        assertThat(result.candidates().getFirst().value().at("/ocrSource/sourceArtifactId").asText()).isEqualTo("101");
        assertThat(productionFacts()).isEqualTo(before);
        for (var scope:List.of(new FileParseDebugRecords.Scope(7L,20L),new FileParseDebugRecords.Scope(8L,10L)))
            assertThatThrownBy(() -> replay.execute(new FileParseDebugExecution(scope,800L,802L,801L,0,1,execution.leaseToken(), 1),prepared.plans().getFirst().selection()))
                    .hasMessageContaining("INACTIVE");
        assertThatThrownBy(() -> replay.execute(execution,new FileParseDebugPlan.Selection(FileParseDebugPlan.Side.BASELINE,prepared.plans().getFirst().digest())))
                .hasMessageContaining("PLAN_MISMATCH");
        org.mockito.Mockito.doThrow(new SecurityException("current handler revoked")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> replay.execute(execution,prepared.plans().getFirst().selection())).hasMessageContaining("revoked");
        org.mockito.Mockito.doNothing().when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        objects.put("raw","{}".getBytes());
        assertThatThrownBy(() -> replay.execute(execution,prepared.plans().getFirst().selection())).isInstanceOf(RuntimeException.class);
        assertThat(productionFacts()).isEqualTo(before);
        debug.cancel(execution.scope(),800L,9L,NOW);
        assertThatThrownBy(() -> replay.execute(execution,prepared.plans().getFirst().selection())).hasMessageContaining("INACTIVE");
    }
    private Map<String,String> productionFacts() {
        var facts=new java.util.LinkedHashMap<String,String>();
        for (String table:List.of("file_parse_request","file_parse_input_item","file_parse_artifact","file_parse_artifact_relation",
                "file_parse_group","file_parse_group_item","file_parse_execution_unit","file_parse_stage_receipt","file_parse_issue",
                "file_parse_candidate_item","file_parse_review")) {
            // Only registered fixture table names above are interpolated.
            var rows=jdbc.queryForList("select to_jsonb(t)::text as fact from " + table + " t order by to_jsonb(t)::text");
            facts.put(table,rows.toString());
        }
        return facts;
    }
    @Test void publishesActualFilesAndPinsWithCaseAndRunBudgetAtomically() {
        var execution=running(); var service=outputService();
        var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        assertThat(debug.pageRunCases(execution.scope(),800L,0,100).getFirst().state()).isEqualTo(CaseState.RUNNING);
        service.publish(prepared,CaseState.PASS,() -> {});
        var result=debug.pageRunCases(execution.scope(),800L,0,100).getFirst();
        assertThat(result.state()).isEqualTo(CaseState.PASS);
        assertThat(result.outputBytes()).isEqualTo(4);
        var revision=debug.findRevision(execution.scope(),result.revisionId()).orElseThrow();
        cases.archive(context(10,7),revision.caseId(),1);
        assertThat(debug.pinnedDependencies(execution.scope(),FileParseDebugRecords.OwnerType.REVISION,revision.revisionId())).isEmpty();
        assertThat(debug.findRun(execution.scope(),800L).orElseThrow().outputBytes()).isEqualTo(4);
        assertThat(service.read(context(10,7),800L,802L,false,1024)).isEqualTo("{}".getBytes());
        assertThat(service.read(context(10,7),800L,802L,true,1024)).isEqualTo("[]".getBytes());
        assertThat(debug.hasFilePins(execution.scope(),result.outputFileCode())).isTrue();
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> nativeFiles.unbindActiveRole(context(10,7),"FILE_PARSE_DEBUG_RUN","800","CASE_802_OUTPUT")))
                .isInstanceOf(io.saasforge.file.application.FileValidationException.class);
        assertThat(jdbc.queryForObject("select count(*) from file_binding where biz_type='FILE_PARSE_DEBUG_RUN' and bound_by_type='SYSTEM' and bound_by_id is null and bound_execution_reference like '%case:802%OUTPUT%'",Long.class)).isEqualTo(1);
    }
    @Test void rollbackAndBudgetFailureCompensateOnlyTheseUploads() {
        var execution=running(); var service=outputService();
        var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        assertThatThrownBy(() -> service.publish(prepared,CaseState.PASS,() -> { throw new IllegalStateException("FACT_COMMIT_FAILED"); }))
                .hasMessage("FACT_COMMIT_FAILED");
        assertThat(debug.pageRunCases(execution.scope(),800L,0,100).getFirst().state()).isEqualTo(CaseState.RUNNING);
        assertThat(debug.findRun(execution.scope(),800L).orElseThrow().outputBytes()).isZero();
        assertThat(objects).hasSize(3);
        var next=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        jdbc.update("update file_parse_debug_run set output_bytes=209715199 where id=800");
        assertThatThrownBy(() -> service.publish(next,CaseState.FAIL,() -> {})).hasMessageContaining("BUDGET");
        assertThat(objects).hasSize(3);
        assertThat(debug.pinnedDependencies(execution.scope(),FileParseDebugRecords.OwnerType.RUN,800L)).hasSize(10);
    }
    @Test void rejectsCancelledLeaseCrossScopeAndLowerFileBudget() {
        var execution=running(); var service=outputService();
        assertThatThrownBy(() -> service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1)).hasMessageContaining("BUDGET");
        assertThatThrownBy(() -> service.prepare(execution,new byte[20*1024*1024+1],new byte[0],20*1024*1024)).hasMessageContaining("BUDGET");
        for (var scope:List.of(new FileParseDebugRecords.Scope(7L,20L),new FileParseDebugRecords.Scope(8L,10L)))
            assertThatThrownBy(() -> service.prepare(new FileParseDebugExecution(scope,800L,802L,801L,0,1,execution.leaseToken(), 1),new byte[0],new byte[0],1024)).isInstanceOf(RuntimeException.class);
        var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        debug.cancel(execution.scope(),800L,9L,NOW);
        assertThatThrownBy(() -> service.publish(prepared,CaseState.PASS,() -> {})).hasMessageContaining("INACTIVE");
        assertThat(objects).hasSize(3);
        assertThat(debug.pageRunCases(execution.scope(),800L,0,100).getFirst().state()).isEqualTo(CaseState.CANCELLED);
    }
    @Test void staleAttemptAndFailedCaseCasLeaveNoPublishedResultOrBudget() {
        var execution=running(); var service=outputService();
        var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        jdbc.update("update file_parse_debug_run_case set lease_token='new-owner',attempt=attempt+1 where id=802");
        assertThatThrownBy(() -> service.publish(prepared,CaseState.PASS,() -> {})).hasMessageContaining("INACTIVE");
        assertThat(objects).hasSize(3);
        var item=debug.pageRunCases(execution.scope(),800L,0,100).getFirst();
        var fresh=new FileParseDebugExecution(execution.scope(),800L,802L,801L,0,item.attempt(),item.leaseToken(), 1);
        var next=service.prepare(fresh,"{}".getBytes(),"[]".getBytes(),1024);
        jdbc.execute("create function test_reject_output() returns trigger language plpgsql as $$ begin if new.state='PASS' then return null; end if; return new; end $$");
        jdbc.execute("create trigger test_reject_output before update on file_parse_debug_run_case for each row execute function test_reject_output()");
        try { assertThatThrownBy(() -> service.publish(next,CaseState.PASS,() -> {})).hasMessageContaining("COMPLETION_CONFLICT"); }
        finally { jdbc.execute("drop trigger test_reject_output on file_parse_debug_run_case"); jdbc.execute("drop function test_reject_output()"); }
        assertThat(debug.findRun(execution.scope(),800L).orElseThrow().outputBytes()).isZero();
        assertThat(debug.pageRunCases(execution.scope(),800L,0,100).getFirst().state()).isEqualTo(CaseState.RUNNING);
        assertThat(objects).hasSize(3);
    }
    @Test void fileWaitRechecksCurrentAuthorityAndPreservesSourceOnFailure() throws Exception {
        var execution=running(); var service=outputService();
        var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        Long id=jdbc.queryForObject("select min(id) from file_asset where idempotency_key like 'debug-result:%'",Long.class);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(s -> { jdbc.queryForList("select id from file_asset where id=? for update",id); locked.countDown(); await(release); }));
            await(locked);
            var completion=pool.submit(() -> service.publish(prepared,CaseState.PASS,() -> {}));
            try {
                assertWaitingForLock(completion,"file_asset");
                org.mockito.Mockito.doThrow(new SecurityException("OUTPUT_AUTH_REVOKED")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> completion.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasCauseInstanceOf(SecurityException.class);
        }
        assertThat(objects).hasSize(3);
        assertThat(debug.pageRunCases(execution.scope(),800L,0,100).getFirst().state()).isEqualTo(CaseState.RUNNING);
    }
    @Test void outputReadsVerifyStoredBytesAndCurrentAuthorityWithoutPinPrivilege() {
        var execution=running(); var service=outputService();
        service.publish(service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024),CaseState.FAIL,() -> {});
        var result=debug.pageRunCases(execution.scope(),800L,0,100).getFirst();
        var asset=fileRepository.findAssetByCode(7L,result.outputFileCode()).orElseThrow();
        objects.put(asset.objectKey(),"!!".getBytes());
        assertThatThrownBy(() -> service.read(context(10,7),800L,802L,false,1024)).isInstanceOf(RuntimeException.class);
        objects.put(asset.objectKey(),"{}".getBytes());
        for (var other:List.of(context(20,7),context(10,8)))
            assertThatThrownBy(() -> service.read(other,800L,802L,false,1024)).isInstanceOf(RuntimeException.class);
        org.mockito.Mockito.doThrow(new SecurityException("OUTPUT_READ_REVOKED")).when(handler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> service.read(context(10,7),800L,802L,false,1024)).hasMessage("OUTPUT_READ_REVOKED");
        assertThat(debug.hasFilePins(execution.scope(),result.outputFileCode())).isTrue();
    }

    @Test void changedFrozenIdentityCannotPublishPreparedBytes() {
        var execution=running(); var service=outputService();
        var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var frozen=(tools.jackson.databind.node.ObjectNode)debug.findRun(execution.scope(),800L).orElseThrow().frozenDefinition();
        frozen.put("resourcePolicyChanged",true); var digest=CanonicalJson.sha256Hex(frozen);
        jdbc.update("update file_parse_debug_run set frozen_definition=?::jsonb,frozen_digest=? where id=800",JSON.writeValueAsString(frozen),digest);
        jdbc.update("update async_job set payload=jsonb_set(payload,'{frozenDigest}',to_jsonb(?::text)) where job_id=801",digest);
        assertThatThrownBy(() -> service.publish(prepared,CaseState.PASS,() -> {})).hasMessageContaining("FROZEN");
        assertThat(objects).hasSize(3);
    }
    @Test void publicationWaitsForActualJobCancellationThenRejects() throws Exception {
        var execution=running(); var service=outputService();
        var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        var locked=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var blocker=pool.submit(() -> tx.executeWithoutResult(s -> {
                var job=jobs.findByIdForUpdate(7L,10L,801L).orElseThrow();
                long version=job.versionNo(); job.requestCancellation(NOW);
                assertThat(jobs.updateIfVersionMatches(job,version)).isTrue();
                locked.countDown(); await(release);
            }));
            await(locked); var completion=pool.submit(() -> service.publish(prepared,CaseState.PASS,() -> {}));
            try { assertWaitingForLock(completion,"async_job"); } finally { release.countDown(); }
            blocker.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> completion.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasCauseInstanceOf(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException.class);
        }
        assertThat(objects).hasSize(3);
    }

    @Test void workerNeedsNoSessionAndBothFrozenSideHandlersAreRechecked() {
        var execution=running(true); var service=outputService();
        for (var businessHandler:List.of(handler,otherHandler)) org.mockito.Mockito.doAnswer(call -> {
            var business=(io.saasforge.fileparsing.core.business.FileParseBusinessContext)call.getArgument(0);
            assertThat(business.sessionId()).isNull(); assertThat(business.executionReference()).isEqualTo(execution.executionReference()); return null;
        }).when(businessHandler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        var prepared=service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024);
        org.mockito.Mockito.doThrow(new SecurityException("BASELINE_REVOKED")).when(otherHandler).requireAccess(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> service.publish(prepared,CaseState.PASS,() -> {})).hasMessage("BASELINE_REVOKED");
        assertThat(objects).hasSize(3);
    }
    @Test void failedSecondObjectWriteDiscardsOnlyThisPair() {
        var execution=running(); var service=outputService();
        var writes=new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(call -> {
            var put=(io.saasforge.file.port.PutObjectRequest)call.getArgument(0);
            assertThat(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            objects.put(put.objectKey(),put.inputStream().readAllBytes());
            if (writes.incrementAndGet()==2) throw new IllegalStateException("object-write-lost-ack"); return null;
        }).when(storage).putObject(org.mockito.ArgumentMatchers.any());
        assertThatThrownBy(() -> service.prepare(execution,"{}".getBytes(),"[]".getBytes(),1024)).hasMessageContaining("storage write failed");
        assertThat(objects).hasSize(3);
        assertThat(debug.findRun(execution.scope(),800L).orElseThrow().outputBytes()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from file_binding where biz_type='FILE_PARSE_DEBUG_RUN' and unbound_at is null",Long.class)).isZero();
    }

    @Test void twoCasePublicationsSerializeBudgetAndLosingPairAloneIsDiscarded() throws Exception {
        var first=running(false,2); var service=outputService();
        var lease=debug.claimCase(first.scope(),800L,803L,0,NOW,NOW.plusSeconds(60)).orElseThrow();
        var second=new FileParseDebugExecution(first.scope(),800L,803L,801L,0,lease.attempt(),lease.runCase().leaseToken(), 1);
        var preparedFirst=service.prepare(first,"{}".getBytes(),"[]".getBytes(),1024);
        var preparedSecond=service.prepare(second,"{}".getBytes(),"[]".getBytes(),1024);
        // A near-limit persisted counter is the fixture boundary; no 200 MiB object allocation is hidden here.
        jdbc.update("update file_parse_debug_run set output_bytes=209715193 where id=800");
        var completed=new java.util.concurrent.CountDownLatch(1); var release=new java.util.concurrent.CountDownLatch(1);
        try (var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var winner=pool.submit(() -> service.publish(preparedFirst,CaseState.PASS,() -> { completed.countDown(); await(release); }));
            await(completed);
            var loser=pool.submit(() -> service.publish(preparedSecond,CaseState.FAIL,() -> {}));
            try { assertWaitingForLock(loser,"file_parse_request"); } finally { release.countDown(); }
            winner.get(10,java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> loser.get(10,java.util.concurrent.TimeUnit.SECONDS)).hasRootCauseMessage("DEBUG_RUN_OUTPUT_BUDGET_EXCEEDED");
        }
        assertThat(debug.findRun(first.scope(),800L).orElseThrow().outputBytes()).isEqualTo(209715197);
        assertThat(debug.pageRunCases(first.scope(),800L,0,100)).extracting(FileParseDebugRecords.RunCase::state).containsExactly(CaseState.PASS,CaseState.RUNNING);
        assertThat(objects).hasSize(6);
        assertThat(debug.pinnedDependencies(first.scope(),FileParseDebugRecords.OwnerType.RUN,800L)).hasSize(13);
    }

}
