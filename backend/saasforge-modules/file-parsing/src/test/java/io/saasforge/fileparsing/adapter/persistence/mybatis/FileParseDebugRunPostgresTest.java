package io.saasforge.fileparsing.adapter.persistence.mybatis;

import io.saasforge.fileparsing.application.debug.FileParseDebugRunService;
import io.saasforge.fileparsing.application.debug.FileParseDebugRunCommands;
import io.saasforge.fileparsing.application.debug.FileParseDebugPlanFactory;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobTrigger;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.time.Duration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDebugRunPostgresTest extends FileParseDebugRunPostgresSupport {
    @Test void runDeadlineAndCreationUseTheActualNativeJobClock() {
        try(var fixture=fixture(false)) {
            var service=service(java.time.Clock.offset(clock,Duration.ofMillis(17)));
            var run=service.submit(context(10,7),command(fixture,"actual-native-clock"));
            var job=jobs.findById(7L,10L,run.asyncJobId()).orElseThrow();
            assertThat(run.deadline()).isEqualTo(job.timeoutAt());
            assertThat(run.createdAt()).isEqualTo(job.createdAt());
            assertThat(Duration.between(run.createdAt(),run.deadline())).isEqualTo(FileParseDebugRunService.DEADLINE);
        }
    }
    @Test void submitIsAtomicIdempotentAndRunsThroughNativeWorkerAndRealCompare() {
        try(var fixture=fixture(true)) {
            var service=service(); var request=command(fixture,"real-submit"); var formal=formalFacts();
            var run=service.submit(context(10,7),request);
            assertThat(service.submit(context(10,7),request).runId()).isEqualTo(run.runId());
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_run",Integer.class)).isEqualTo(2);
            assertThat(jobs.findById(7L,10L,run.asyncJobId()).orElseThrow().payload()).containsEntry("runId",run.runId().toString());
            var execution=new io.saasforge.fileparsing.application.debug.FileParseDebugRunExecutor(debug,jobs,runOwners,runReplay,fixture.compare(),outputService(),
                    new io.saasforge.fileparsing.application.debug.FileParseDebugEvaluation(new io.saasforge.fileparsing.core.debug.FileParseGoldenComparator(),JSON),tx,JSON,clock);
            var handler=new io.saasforge.fileparsing.adapter.asynctask.FileParseDebugAsyncJobHandler(execution);
            var worker=new AsyncJobWorker(jobs,List.of(handler),clock,Duration.ofSeconds(1));
            assertThat(worker.runById(run.asyncJobId())).isTrue();
            assertThat(fixture.count()).hasValue(2);
            assertThat(formalFacts()).isEqualTo(formal);
            assertThat(jdbc.queryForObject("select count(*) from async_job where biz_type='FILE_PARSE_DEBUG_RUN' and biz_id=?",Integer.class,run.runId().toString())).isEqualTo(1);
            var completed=service.query(context(10,7),run.runId());
            assertThat(completed.state()).isEqualTo(FileParseDebugRecords.RunState.COMPLETED);
            assertThat(completed.failCount()).isEqualTo(1);
            assertThat(jobs.findById(7L,10L,run.asyncJobId()).orElseThrow().status().name()).isEqualTo("SUCCEEDED");
            var item=service.cases(context(10,7),run.runId()).getFirst();
            assertThat(JSON.readTree(service.read(context(10,7),run.runId(),item.runCaseId(),false)).path("candidateValue").path("fields").path("width").asString()).isEqualTo("1");
            assertThat(jdbc.queryForObject("select retention_expires_at is not null from file_parse_debug_run where id=?",Boolean.class,run.runId())).isTrue();
            assertThatThrownBy(() -> service.query(context(20,7),run.runId())).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service.query(context(10,8),run.runId())).isInstanceOf(RuntimeException.class);
        }
    }
    @Test void nativeTimeoutConvergesSystemErrorAndRetentionWithoutUserCancellation() {
        try(var fixture=fixture(false)) {
            var run=service().submit(context(10,7),command(fixture,"timeout"));
            clock.now=run.deadline().plusSeconds(1);
            assertThat(worker(fixture).expireQueuedJobs(10)).isPositive();
            var terminal=debug.findRun(run.scope(),run.runId()).orElseThrow();
            assertThat(terminal.state()).isEqualTo(FileParseDebugRecords.RunState.ERROR);
            assertThat(terminal.errorCount()).isEqualTo(1);
            assertThat(terminal.cancelledBy()).isNull();
            assertThat(terminal.cancelledAt()).isNull();
            assertThatThrownBy(() -> jdbc.update("update file_parse_debug_run set failure_job_id=null where id=?",run.runId()))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("update file_parse_debug_run set failure_code=null where id=?",run.runId()))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(jdbc.queryForObject("select failure_job_id from file_parse_debug_run where id=?",Long.class,run.runId())).isEqualTo(run.asyncJobId());
            assertThat(jdbc.queryForObject("select retention_expires_at=completed_at+retention_seconds*interval '1 second' from file_parse_debug_run where id=?",Boolean.class,run.runId())).isTrue();
            clock.now=terminal.completedAt().plus(Duration.ofDays(30));
            cleanRuns();
            assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isEmpty();
        }
    }
    @Test void cancelThenResumeCreatesExactNewRunAndPassFailReuseDoesNotCallProvider() {
        try(var fixture=fixture(false)) {
            var service=service(); var first=service.submit(context(10,7),command(fixture,"cancel"));
            var cancelled=service.cancel(context(10,7),first.runId());
            assertThat(cancelled.cancelledBy()).isEqualTo(9L);
            assertThat(cancelled.cancelledCount()).isEqualTo(1);
            var second=service.resume(context(10,7),first.runId(),new FileParseDebugRunCommands.Resume("resume-1"));
            assertThat(second.frozenDefinition()).isEqualTo(first.frozenDefinition());
            assertThat(second.frozenDigest()).isEqualTo(first.frozenDigest());
            assertThat(second.asyncJobId()).isNotEqualTo(first.asyncJobId());
            worker(fixture).runById(second.asyncJobId());
            assertThat(fixture.count()).hasValue(2);
            var third=service.resume(context(10,7),second.runId(),new FileParseDebugRunCommands.Resume("resume-2"));
            assertThat(service.cases(context(10,7),third.runId()).getFirst().reusedFromRunCaseId()).isNotNull();
            worker(fixture).runById(third.asyncJobId());
            assertThat(fixture.count()).hasValue(2);
            assertThat(service.query(context(10,7),third.runId()).state()).isEqualTo(FileParseDebugRecords.RunState.COMPLETED);
        }
    }
    @Test void nativeResourceWaitPreservesBudgetAndSuccessfulSide() {
        try(var fixture=fixture(false)) {
            var run=service().submit(context(10,7),command(fixture,"wait"));
            fixture.onCall().set(() -> jdbc.update("update file_parse_resource_pool_state set window_admissions=100000"));
            var worker=worker(fixture); worker.runById(run.asyncJobId());
            var waiting=debug.findRun(run.scope(),run.runId()).orElseThrow();
            assertThat(waiting.state()).isEqualTo(FileParseDebugRecords.RunState.WAITING_RESOURCE);
            var job=jobs.findById(7L,10L,run.asyncJobId()).orElseThrow();
            assertThat(job.status().name()).isEqualTo("PENDING");
            assertThat(job.retryAttempts()).isZero();
            assertThat(fixture.count()).hasValue(1);
            assertThat(worker.runById(run.asyncJobId())).isFalse();
            clock.now=job.nextRunAt(); fixture.onCall().set(() -> {});
            jdbc.update("update file_parse_resource_pool_state set window_admissions=0");
            worker.runById(run.asyncJobId());
            assertThat(fixture.count()).hasValue(2);
            assertThat(debug.findRun(run.scope(),run.runId()).orElseThrow().state()).isEqualTo(FileParseDebugRecords.RunState.COMPLETED);
            assertThat(jobs.findById(7L,10L,run.asyncJobId()).orElseThrow().retryAttempts()).isZero();
        }
    }

    @Test void nativeReclaimRejectsOldProviderAndPublicationBeforeCaseLeaseExpires() {
        try(var fixture=fixture(false)) {
            var old=fixture.execution(); var output=outputService();
            var staged=output.prepare(old,"{}".getBytes(),"{}".getBytes(),1024);
            var job=jobs.findById(7L,10L,801L).orElseThrow(); long version=job.versionNo();
            new io.saasforge.asynctask.core.AsyncJobResultTransitionService(clock,Duration.ofSeconds(1),io.saasforge.asynctask.core.AsyncHookDispatcher.noop())
                    .apply(job,io.saasforge.asynctask.core.AsyncJobResult.rescheduleAtPreservingRetryBudget(clock.instant().plusSeconds(1),java.util.Map.of()));
            assertThat(jobs.updateIfVersionMatches(job,version)).isTrue();
            clock.now=clock.instant().plusSeconds(1);
            var reclaimed=jobs.claimById(801L,clock.instant()).orElseThrow();
            assertThat(reclaimed.attempts()).isEqualTo(2);
            assertThat(debug.pageRunCases(old.scope(),800L,0,100).getFirst().leaseUntil()).isAfter(clock.instant());
            assertThatThrownBy(() -> fixture.compare().execute(old,fixture.candidate().selection())).hasMessageContaining("INACTIVE");
            assertThatThrownBy(() -> output.publish(staged,FileParseDebugRecords.CaseState.PASS,() -> {})).hasMessageContaining("INACTIVE");
            var claim=debug.claimCase(old.scope(),800L,802L,0,clock.instant(),clock.instant().plusSeconds(60),reclaimed.attempts()).orElseThrow();
            assertThat(claim.attempt()).isEqualTo(2);
            assertThat(claim.runCase().leaseToken()).isNotEqualTo(old.leaseToken());
            assertThat(fixture.count()).hasValue(0);
        }
    }
    @Test void replayNativeWorkerUsesActualNormalSourceAndCallsZeroNewProviders() {
        normalSource=true;
        try(var fixture=fixture(false)) {
            var formal=formalFacts(); int before=fixture.count().get();
            var original=command(fixture,"replay");
            var request=new FileParseDebugRunCommands.Submit(original.idempotencyKey(),FileParseDebugRecords.Mode.RULE_REPLAY,original.cases());
            var run=service().submit(context(10,7),request);
            worker(fixture).runById(run.asyncJobId());
            assertThat(fixture.count()).hasValue(before);
            assertThat(debug.findRun(run.scope(),run.runId()).orElseThrow().state()).isEqualTo(FileParseDebugRecords.RunState.COMPLETED);
            assertThat(debug.findRun(run.scope(),run.runId()).orElseThrow().errorCount()).isZero();
            assertThat(debug.findRun(run.scope(),run.runId()).orElseThrow().failCount()).isEqualTo(1);
            assertThat(formalFacts()).isEqualTo(formal);
        }
    }
    @Test void prepareArchiveRaceRollsBackNativeJobAndConflictIsExplicit() {
        try(var fixture=fixture(false)) {
            var service=service(); var command=command(fixture,"conflict");
            var accepted=service.submit(context(10,7),command);
            assertThatThrownBy(() -> service.submit(context(10,7),new FileParseDebugRunCommands.Submit("conflict",FileParseDebugRecords.Mode.RULE_REPLAY,command.cases())))
                    .hasMessageContaining("IDEMPOTENCY_CONFLICT");
            var prepared=service.prepare(context(10,7),command(fixture,"race"));
            var revision=debug.findRevision(fixture.execution().scope(),command.cases().getFirst().revisionId()).orElseThrow();
            var owner=cases.get(context(10,7),revision.caseId()); cases.archive(context(10,7),owner.caseId(),owner.versionNo());
            int before=jdbc.queryForObject("select count(*) from async_job",Integer.class);
            assertThatThrownBy(() -> service.submit(context(10,7),prepared)).isInstanceOf(RuntimeException.class);
            assertThat(jdbc.queryForObject("select count(*) from async_job",Integer.class)).isEqualTo(before);
            assertThat(debug.findByIdempotencyKey(accepted.scope(),"race")).isEmpty();
        }
    }

    @Test void blockingSchemaErrorIsIsolatedWhileOtherCaseFailsGoldenAndExplicitExpectedErrorPasses() {
        candidateSchema=JSON.readTree("{\"type\":\"integer\"}");
        try(var fixture=fixture(true)) {
            var original=command(fixture,"isolated");
            var second=cases.create(context(10,7),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Create("second","Second",List.of()));
            var revision=cases.append(context(10,7),second.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(0,selection(),FileParseDebugRecords.Mode.PARSE_COMPARE,JSON.readTree("{}"),io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
            var firstSelection=original.cases().getFirst();
            var ordinary=firstSelection.targets().stream().map(value -> new FileParseDebugPlanFactory.TargetChoice(value.side(),value.kind(),31L,0,null,List.of())).toList();
            var run=service().submit(context(10,7),new FileParseDebugRunCommands.Submit("isolated",original.mode(),List.of(firstSelection,
                    new FileParseDebugRunCommands.CaseSelection(revision.revisionId(),ordinary))));
            worker(fixture).runById(run.asyncJobId());
            var completed=debug.findRun(run.scope(),run.runId()).orElseThrow();
            assertThat(completed.errorCount()).isEqualTo(1); assertThat(completed.failCount()).isEqualTo(1);
            assertThat(fixture.count()).hasValue(4);
            var failed=service().cases(context(10,7),run.runId()).getFirst();
            assertThat(failed.errorCode()).isEqualTo("OUTPUT_SCHEMA_INVALID");
            assertThat(JSON.readTree(service().read(context(10,7),run.runId(),failed.runCaseId(),true)).path("candidateGolden").path("status").asString()).isEqualTo("ERROR");
            var expectation=new io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions(List.of(),java.util.Map.of(),java.util.Map.of(),List.of(),List.of(),List.of(),"OUTPUT_SCHEMA_INVALID",100);
            var expected=cases.create(context(10,7),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Create("expected-error","Expected",List.of()));
            var expectedRevision=cases.append(context(10,7),expected.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(0,selection(),
                    FileParseDebugRecords.Mode.PARSE_COMPARE,JSON.readTree("{}"),expectation));
            var accepted=service().submit(context(10,7),new FileParseDebugRunCommands.Submit("expected-error",original.mode(),List.of(
                    new FileParseDebugRunCommands.CaseSelection(expectedRevision.revisionId(),firstSelection.targets()))));
            worker(fixture).runById(accepted.asyncJobId());
            assertThat(debug.findRun(run.scope(),accepted.runId()).orElseThrow().passCount()).isEqualTo(1);
            clock.now=NOW.plus(java.time.Duration.ofDays(30));
            cleanRuns();
            assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isEmpty();
            assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,accepted.runId())).isEmpty();
        }
    }
    @Test void liveCancelFencesLateCompareOutputAndDrainsActualJob() {
        try(var fixture=fixture(false)) {
            var run=service().submit(context(10,7),command(fixture,"live-cancel"));
            fixture.onCall().set(() -> service().cancel(context(10,7),run.runId()));
            worker(fixture).runById(run.asyncJobId());
            assertThat(debug.findRun(run.scope(),run.runId()).orElseThrow().state()).isEqualTo(FileParseDebugRecords.RunState.CANCELLED);
            assertThat(jobs.findById(7L,10L,run.asyncJobId()).orElseThrow().status().name()).isEqualTo("CANCELLED");
            assertThat(service().cases(context(10,7),run.runId()).getFirst().outputFileCode()).isNull();
            assertThat(jdbc.queryForObject("select state from file_parse_debug_ocr_call where run_id=?",String.class,run.runId())).isEqualTo("RETURNED");
            clock.now=NOW.plus(Duration.ofDays(31)); cleanRuns();
            assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isEmpty();
        }
    }

    @Test void terminalJobWithoutHookIsReconciledAndCannotBeManuallyReplayed() {
        try(var fixture=fixture(false)) {
            var run=service().submit(context(10,7),command(fixture,"lost-hook"));
            clock.now=run.deadline().plusSeconds(1);
            new AsyncJobWorker(jobs,List.of(handler(fixture)),clock,Duration.ofSeconds(1)).expireQueuedJobs(20);
            assertThat(debug.findRun(run.scope(),run.runId()).orElseThrow().state()).isEqualTo(FileParseDebugRecords.RunState.PENDING);
            handler(fixture).reconcile(20);
            assertThat(debug.findRun(run.scope(),run.runId()).orElseThrow().state()).isEqualTo(FileParseDebugRecords.RunState.ERROR);
            var controls=new AsyncJobControlService(jobs,clock,AsyncJobTrigger.scheduled(),null,null,() -> List.of(handler(fixture)));
            assertThatThrownBy(() -> controls.retry(7L,10L,run.asyncJobId())).hasMessageContaining("NEW_RUN_REQUIRED");
        }
    }

    @Test void submittedNativeRunKeepsExactAuthorDraftAfterLaterEdit() {
        try(var fixture=fixture(false)) {
            var base=targets.published(context(10,7),31L).definition();
            java.util.function.Function<tools.jackson.databind.JsonNode,io.saasforge.fileparsing.core.profile.FileParseProfileVersion> version=schema -> {
                var definition=new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition(10L,"draft-run","Draft run",1,"handler",base.inputPolicy(),base.stages(),schema,base.qualityPolicy(),base.reviewPolicy(),base.retentionPolicy());
                return new io.saasforge.fileparsing.core.profile.FileParseProfileVersion(511L,510L,10L,"draft-run",1,"handler",
                        io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.DRAFT,definition.inputPolicy(),definition.stages(),definition.outputSchema(),definition.qualityPolicy(),definition.reviewPolicy(),definition.retentionPolicy(),
                        io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(definition.toSnapshotJson(JSON)));
            };
            var initial=version.apply(base.outputSchema());
            tx.executeWithoutResult(status -> profiles().insertDraftProfile(new io.saasforge.fileparsing.core.profile.FileParseProfile(510L,10L,"draft-run","Draft run","handler",null,
                    io.saasforge.fileparsing.core.profile.FileParseProfile.Status.DRAFT),initial,9L,NOW));
            var selection=command(fixture,"draft-run").cases().getFirst();
            var choices=selection.targets().stream().map(value -> value.side()==io.saasforge.fileparsing.core.debug.FileParseDebugPlan.Side.CANDIDATE ?
                    new FileParseDebugPlanFactory.TargetChoice(value.side(),io.saasforge.fileparsing.core.debug.FileParseDebugTarget.Kind.DRAFT_SNAPSHOT,511L,0,initial.contentHash(),List.of()):value).toList();
            var run=service().submit(context(10,7),new FileParseDebugRunCommands.Submit("draft-run",FileParseDebugRecords.Mode.PARSE_COMPARE,List.of(new FileParseDebugRunCommands.CaseSelection(selection.revisionId(),choices))));
            tx.executeWithoutResult(status -> assertThat(profiles().updateDraftVersion(version.apply(JSON.readTree("{\"type\":\"integer\"}")),0,9L,NOW.plusSeconds(1))).isTrue());
            worker(fixture).runById(run.asyncJobId());
            var completed=service().query(context(10,7),run.runId());
            assertThat(completed.frozenDigest()).isEqualTo(run.frozenDigest());
            assertThat(completed.errorCount()).isZero(); assertThat(completed.failCount()).isEqualTo(1);
            assertThat(fixture.count()).hasValue(2);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.ValueSource(booleans={true,false})
    void unknownOcrPublicationBlocksNativeAutomaticRetryWithoutDuplicateProviderEffect(boolean lostAcknowledgement) {
        debug=org.mockito.Mockito.spy(debug);
        try(var fixture=fixture(false)) {
            var run=service().submit(context(10,7),command(fixture,"ocr-unknown"));
            if(lostAcknowledgement) org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("database unavailable at provider acknowledgement"))
                    .doCallRealMethod().when(debug).acknowledgeOcrCall(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            org.mockito.Mockito.doThrow(new org.springframework.dao.DataAccessResourceFailureException("database unavailable at raw publication"))
                    .doCallRealMethod().when(debug).insertTechnicalFile(org.mockito.ArgumentMatchers.any());
            var failed=new java.util.concurrent.atomic.AtomicBoolean();
            org.mockito.Mockito.doAnswer(call -> {
                if(!failed.getAndSet(true)) throw new org.springframework.dao.DataAccessResourceFailureException("database unavailable at case error");
                return call.callRealMethod();
            }).when(debug).completeCase(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            var worker=worker(fixture); worker.runById(run.asyncJobId());
            var first=jobs.findById(7L,10L,run.asyncJobId()).orElseThrow();
            assertThat(first.status().name()).isEqualTo("WAITING_RETRY"); assertThat(fixture.count()).hasValue(2);
            clock.now=first.nextRunAt(); worker.runById(run.asyncJobId());
            assertThat(jobs.findById(7L,10L,run.asyncJobId()).orElseThrow().attempts()).isEqualTo(2);
            assertThat(fixture.count()).hasValue(2);
            assertThat(service().cases(context(10,7),run.runId()).getFirst().errorCode()).isEqualTo(lostAcknowledgement?"DEBUG_OCR_OUTCOME_UNKNOWN":"DEBUG_OCR_RESULT_UNAVAILABLE");
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_ocr_call where run_id=? and state='UNKNOWN'",Integer.class,run.runId())).isEqualTo(lostAcknowledgement?1:0);
            clock.now=clock.now.plus(Duration.ofDays(31)); cleanRuns();
            if(lostAcknowledgement) assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isNotEmpty();
            else assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isEmpty();
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"{","{\"fields\":{}}","PARTIAL","TIMEOUT"})
    void actualCustomHttpCompletionControlsNativeRetryAndRetention(String response) throws Exception {
        boolean completed=!response.equals("PARTIAL") && !response.equals("TIMEOUT");
        var server=com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1",0),0);
        var pool=java.util.concurrent.Executors.newCachedThreadPool();
        var release=new java.util.concurrent.CountDownLatch(1);
        var calls=new java.util.concurrent.atomic.AtomicInteger();
        server.setExecutor(pool);
        server.createContext("/",exchange -> {
            exchange.getRequestBody().readAllBytes(); calls.incrementAndGet();
            try {
                if(response.equals("TIMEOUT")) { release.await(5,java.util.concurrent.TimeUnit.SECONDS); return; }
                byte[] bytes=response.equals("PARTIAL")?new byte[]{'{'}:response.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200,response.equals("PARTIAL")?100:bytes.length);
                var out=exchange.getResponseBody(); out.write(bytes); out.flush();
                if(response.equals("PARTIAL")) server.stop(0); else out.close();
            } catch(java.io.IOException incomplete) { /* Deliberately incomplete HTTP body. */
            } catch(InterruptedException stopped) { Thread.currentThread().interrupt();
            } finally { exchange.close(); }
        });
        server.start();
        debug=org.mockito.Mockito.spy(debug);
        var provider=org.mockito.Mockito.spy(new io.saasforge.ocr.adapter.provider.customhttp.CustomHttpOcrProvider(java.net.http.HttpClient.newHttpClient(),JSON,
                java.net.URI.create("http://127.0.0.1:"+server.getAddress().getPort()),Duration.ofMillis(500)));
        try(var fixture=fixture(false,false,false,provider)) {
            var run=service().submit(context(10,7),command(fixture,"actual-http-outcome"));
            var failCaseOnce=new java.util.concurrent.atomic.AtomicBoolean();
            org.mockito.Mockito.doAnswer(call -> {
                if(!failCaseOnce.getAndSet(true)) throw new org.springframework.dao.DataAccessResourceFailureException("database unavailable at case error");
                return call.callRealMethod();
            }).when(debug).completeCase(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
            var worker=worker(fixture); worker.runById(run.asyncJobId());
            var retry=jobs.findById(7L,10L,run.asyncJobId()).orElseThrow();
            assertThat(retry.status().name()).isEqualTo("WAITING_RETRY");
            assertThat(calls).hasValue(response.equals("PARTIAL")?1:2);
            org.mockito.Mockito.verify(provider,org.mockito.Mockito.times(2)).recognize(org.mockito.ArgumentMatchers.any());
            assertThat(jdbc.queryForList("select state from file_parse_debug_ocr_call where run_id=?",String.class,run.runId()))
                    .containsExactly(completed?"FAILED":"UNKNOWN",completed?"FAILED":"UNKNOWN");
            clock.now=retry.nextRunAt(); worker.runById(run.asyncJobId());
            var terminal=jobs.findById(7L,10L,run.asyncJobId()).orElseThrow();
            assertThat(terminal.attempts()).isEqualTo(2);
            assertThat(terminal.status().name()).isEqualTo("SUCCEEDED");
            assertThat(calls).hasValue(response.equals("PARTIAL")?1:2);
            org.mockito.Mockito.verify(provider,org.mockito.Mockito.times(2)).recognize(org.mockito.ArgumentMatchers.any());
            assertThat(service().query(context(10,7),run.runId()).state()).isEqualTo(FileParseDebugRecords.RunState.COMPLETED);
            assertThat(service().query(context(10,7),run.runId()).errorCount()).isEqualTo(1);
            var item=service().cases(context(10,7),run.runId()).getFirst();
            assertThat(item.state()).isEqualTo(FileParseDebugRecords.CaseState.ERROR);
            assertThat(item.errorCode()).isEqualTo(completed?"DEBUG_OCR_FAILED":"DEBUG_OCR_OUTCOME_UNKNOWN");
            assertThat(item.outputFileCode()).isNull();
            assertThat(debug.hasUnknownOcrCall(run.scope(),run.runId())).isEqualTo(!completed);
            assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isNotEmpty();
            clock.now=clock.now.plus(Duration.ofDays(31)); cleanRuns();
            if(completed) assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isEmpty();
            else assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isNotEmpty();
            assertThat(calls).hasValue(response.equals("PARTIAL")?1:2);
            org.mockito.Mockito.verify(provider,org.mockito.Mockito.times(2)).recognize(org.mockito.ArgumentMatchers.any());
        } finally { release.countDown(); server.stop(0); pool.shutdownNow(); }
    }

    @Test void definiteProviderRejectionClosesCallAndDoesNotPinExpiredRunForever() {
        try(var fixture=fixture(false)) {
            var run=service().submit(context(10,7),command(fixture,"ocr-rejected"));
            fixture.onCall().set(() -> { throw new io.saasforge.ocr.adapter.provider.ProviderException("FIXTURE_HTTP_401","rejected",false,true); });
            worker(fixture).runById(run.asyncJobId());
            assertThat(fixture.count()).hasValue(2);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_debug_ocr_call where run_id=? and state='FAILED'",Integer.class,run.runId())).isEqualTo(2);
            assertThat(debug.hasUnknownOcrCall(run.scope(),run.runId())).isFalse();
            clock.now=NOW.plus(Duration.ofDays(31)); cleanRuns();
            assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isEmpty();
        }
    }
    @Test void nonretryableFailureWithoutOutcomeEvidenceRemainsUnknown() {
        try(var fixture=fixture(false)) {
            var run=service().submit(context(10,7),command(fixture,"ocr-unproven"));
            fixture.onCall().set(() -> { throw new io.saasforge.ocr.adapter.provider.ProviderException("FIXTURE_UNPROVEN","failed",false); });
            worker(fixture).runById(run.asyncJobId());
            assertThat(debug.hasUnknownOcrCall(run.scope(),run.runId())).isTrue();
            clock.now=NOW.plus(Duration.ofDays(31)); cleanRuns();
            assertThat(debug.pinnedDependencies(run.scope(),FileParseDebugRecords.OwnerType.RUN,run.runId())).isNotEmpty();
        }
    }

    @Test void missingActualPairedArrayIsFailAndResumeReusesItsRealResult() {
        try(var fixture=fixture(false)) {
            var owner=cases.create(context(10,7),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Create("array-shape","Array",List.of()));
            var assertions=new io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions(List.of(),java.util.Map.of(),java.util.Map.of("/rows","/id"),List.of(),List.of(),List.of(),null,100);
            var revision=cases.append(context(10,7),owner.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(0,selection(),FileParseDebugRecords.Mode.PARSE_COMPARE,JSON.readTree("{\"rows\":[{\"id\":\"a\"}]}"),assertions));
            var original=command(fixture,"array-shape");
            var run=service().submit(context(10,7),new FileParseDebugRunCommands.Submit("array-shape",original.mode(),List.of(new FileParseDebugRunCommands.CaseSelection(revision.revisionId(),original.cases().getFirst().targets()))));
            worker(fixture).runById(run.asyncJobId());
            var first=service().cases(context(10,7),run.runId()).getFirst();
            assertThat(first.state()).isEqualTo(FileParseDebugRecords.CaseState.FAIL);
            assertThat(first.errorCode()).isNull(); assertThat(first.diffFileCode()).isNotNull();
            var next=service().resume(context(10,7),run.runId(),new FileParseDebugRunCommands.Resume("array-shape-resume"));
            worker(fixture).runById(next.asyncJobId());
            assertThat(service().cases(context(10,7),next.runId()).getFirst().reusedFromRunCaseId()).isEqualTo(first.runCaseId());
            assertThat(service().query(context(10,7),next.runId()).failCount()).isEqualTo(1);
            assertThat(fixture.count()).hasValue(2);
        }
    }

    @Test void storedGoldenAndNativeRunDiffPreservePreciseDecimals() {
        try(var fixture=fixture(false)) {
            var exact=io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"fields\":{\"width\":9007199254740993.01},\"fraction\":0.12345678901234567890123456789}");
            var owner=cases.create(context(10,7),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Create("decimal","Decimal",List.of()));
            var revision=cases.append(context(10,7),owner.caseId(),new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(0,selection(),FileParseDebugRecords.Mode.PARSE_COMPARE,exact,io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
            assertThat(cases.readExpected(context(10,7),revision.revisionId()).at("/fields/width").decimalValue()).isEqualByComparingTo("9007199254740993.01");
            var original=command(fixture,"decimal");
            var run=service().submit(context(10,7),new FileParseDebugRunCommands.Submit("decimal",original.mode(),List.of(new FileParseDebugRunCommands.CaseSelection(revision.revisionId(),original.cases().getFirst().targets()))));
            worker(fixture).runById(run.asyncJobId());
            var item=service().cases(context(10,7),run.runId()).getFirst();
            var diff=io.saasforge.common.json.JsonContractSupport.strictMapper().readTree(service().read(context(10,7),run.runId(),item.runCaseId(),true));
            var differences=diff.at("/candidateGolden/differences");
            assertThat(java.util.stream.StreamSupport.stream(differences.spliterator(),false).filter(v -> v.path("path").asString().equals("/fields/width")).findFirst().orElseThrow().path("expected").decimalValue()).isEqualByComparingTo("9007199254740993.01");
        }
    }

    @Test void freshDiffKindFactsPersistWithTheirExactDigestAndRemainAppScoped() {
        try (var fixture = fixture(false)) {
            var owner = cases.create(context(10,7), new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Create("kind-facts", "Kinds", List.of()));
            var revision = cases.append(context(10,7), owner.caseId(), new io.saasforge.fileparsing.application.debug.FileParseDebugCaseCommands.Append(0,
                    selection(), FileParseDebugRecords.Mode.PARSE_COMPARE, JSON.readTree("{\"pages\":[]}"), io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions.exact()));
            var selected = command(fixture, "kind-facts");
            var run = service().submit(context(10,7), new FileParseDebugRunCommands.Submit("kind-facts", selected.mode(), List.of(
                    new FileParseDebugRunCommands.CaseSelection(revision.revisionId(), selected.cases().getFirst().targets()))));
            worker(fixture).runById(run.asyncJobId());
            var item = service().cases(context(10,7), run.runId()).getFirst();
            byte[] bytes = service().read(context(10,7), run.runId(), item.runCaseId(), true);
            var diff = JSON.readTree(bytes);
            assertThat(diff.path("schemaVersion").asString()).isEqualTo("file-parse-debug-diff/v2");
            var page = java.util.stream.StreamSupport.stream(diff.at("/candidateGolden/differences").spliterator(), false)
                    .filter(value -> value.path("path").asString().equals("/pages")).findFirst().orElseThrow();
            assertThat(page.path("expectedKind").asString()).isEqualTo("ARRAY");
            assertThat(page.path("actualKind").asString()).isEqualTo("MISSING");
            assertThat(page.path("expected").isNull()).isTrue();
            assertThat(page.path("actual").isNull()).isTrue();
            assertThat(io.saasforge.common.crypto.Sha256Digests.bytes(bytes)).isEqualTo(item.diffDigest());
            var pins = debug.pinnedDependencies(run.scope(), FileParseDebugRecords.OwnerType.RUN, run.runId());
            assertThatThrownBy(() -> service().read(context(20,7), run.runId(), item.runCaseId(), true)).isInstanceOf(RuntimeException.class);
            assertThatThrownBy(() -> service().read(context(10,8), run.runId(), item.runCaseId(), true)).isInstanceOf(RuntimeException.class);
            assertThat(service().read(context(10,7), run.runId(), item.runCaseId(), true)).isEqualTo(bytes);
            assertThat(debug.pinnedDependencies(run.scope(), FileParseDebugRecords.OwnerType.RUN, run.runId())).isEqualTo(pins);
        }
    }
    @Test void archivedUnversionedDiffBytesDigestAndPinsAreNeverUpgradedOnRead() {
        try (var fixture = fixture(false)) {
            byte[] archived = "{\"candidateGolden\":{\"status\":\"FAIL\",\"differences\":[{\"path\":\"/pages\",\"reason\":\"VALUE\",\"expected\":null,\"actual\":null}],\"truncated\":false,\"errorCode\":null}}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var execution = fixture.execution(); var outputs = outputService();
            var prepared = outputs.prepare(execution, "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8), archived, 4096);
            outputs.publish(prepared, FileParseDebugRecords.CaseState.FAIL, () -> { });
            var item = service().cases(context(10,7), execution.runId()).getFirst();
            var pins = debug.pinnedDependencies(execution.scope(), FileParseDebugRecords.OwnerType.RUN, execution.runId());
            String digest = item.diffDigest();
            assertThat(digest).isEqualTo(io.saasforge.common.crypto.Sha256Digests.bytes(archived));
            assertThat(service().read(context(10,7), execution.runId(), item.runCaseId(), true)).isEqualTo(archived);
            assertThat(service().read(context(10,7), execution.runId(), item.runCaseId(), true)).isEqualTo(archived);
            assertThat(debug.pageRunCases(execution.scope(), execution.runId(), 0, 100).getFirst().diffDigest()).isEqualTo(digest);
            assertThat(debug.pinnedDependencies(execution.scope(), FileParseDebugRecords.OwnerType.RUN, execution.runId())).isEqualTo(pins);
            assertThat(JSON.readTree(archived).has("schemaVersion")).isFalse();
        }
    }

}
