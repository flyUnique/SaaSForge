package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeIdentity;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real Flow transactions plus a controlled producer of native OCR ledger rows; no recognition/file I/O. */
class FileParseFlowNativeCallPostgresTest extends FileParseFlowPostgresSupport {
    @BeforeEach void nativeSource() { jdbc.execute("truncate ocr_recognition"); }

    @Test void nativePreparationIsAtomicAndKnownReturnRemainsIndependentOfNodeAcceptance() {
        try (var session=session()) {
            var operation=new NativeLedgerFixture();
            assertThat(session.service.execute(session.lease,session.plan,operation)).isInstanceOf(NativeCallOutcome.KnownReturned.class);
            assertThat(attempts.find(session.lease.node().run(),session.lease.attemptId()).orElseThrow().outcome())
                    .isEqualTo(FileParseFlowRuntimeRecords.AttemptOutcome.RUNNING);
            assertThat(new FileParseFlowNativeCallService(session.repository).execute(session.lease,session.plan,operation))
                    .isInstanceOf(NativeCallOutcome.KnownReturned.class);
            assertThat(operation.dispatched).hasValue(1);
            assertThat(jdbc.queryForObject("select count(*) from ocr_recognition",Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select native_ref_id from file_parse_flow_attempt",Long.class)).isNotNull();
        }
    }

    @Test void failedReferenceVerificationRollsBackBothTheNativePreparationAndItsFlowBinding() {
        try (var session=session()) {
            var operation=new NativeLedgerFixture(); operation.rejectVerification=true;
            assertThatThrownBy(() -> session.service.execute(session.lease,session.plan,operation)).hasMessage("controlled native verification failure");
            assertThat(jdbc.queryForObject("select count(*) from ocr_recognition",Integer.class)).isZero();
            assertThat(jdbc.queryForObject("select native_ref_id from file_parse_flow_attempt",Long.class)).isNull();
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision",Integer.class)).isZero();
            assertThat(operation.dispatched).hasValue(0);
        }
    }

    @Test void anUnknownNativeEffectKeepsItsRealReferenceAndCannotBeRedispatched() {
        try (var session=session()) {
            var operation=new NativeLedgerFixture(); operation.loseResponse=true;
            assertThat(session.service.execute(session.lease,session.plan,operation)).isInstanceOf(NativeCallOutcome.Unknown.class);
            var unknown=new FileParseToolResult(null,List.of(),List.of(),new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN,"NATIVE_RESPONSE_UNCONFIRMED",Set.of(),List.of()));
            assertThat(attempts.accept(session.lease,unknown).accepted()).isTrue();
            assertThat(new FileParseFlowNativeCallService(session.repository).execute(session.lease,session.plan,operation)).isInstanceOf(NativeCallOutcome.Unknown.class);
            assertThat(operation.dispatched).hasValue(1);
            assertThat(jdbc.queryForObject("select state from file_parse_flow_node",String.class)).isEqualTo("BLOCKED_UNKNOWN");
            assertThat(jdbc.queryForObject("select outcome from file_parse_flow_attempt",String.class)).isEqualTo("UNKNOWN");
        }
    }

    @Test void aConfirmedTemporaryFailureConsumesOneRealAttemptBeforeAnotherNativeDispatch() {
        try (var session=session()) {
            var operation=new NativeLedgerFixture(); operation.temporaryFailure=true;
            var outcome=(NativeCallOutcome.KnownFailure)session.service.execute(session.lease,session.plan,operation);
            var result=new FileParseToolResult(null,List.of(),List.of(),outcome.failure());
            assertThat(attempts.acceptRetryable(session.lease,result,session.compiled,session.descriptor).accepted()).isTrue();
            assertThat(nodes.find(session.lease.node()).orElseThrow().state()).isEqualTo(
                    io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeState.WAITING_RETRY);
            assertThat(attempts.find(session.lease.node().run(),session.lease.attemptId()).orElseThrow().outcome())
                    .isEqualTo(FileParseFlowRuntimeRecords.AttemptOutcome.KNOWN_FAILED);
            assertThat(operation.dispatched).hasValue(1);
            assertThat(nodes.claim(session.lease.node(),session.lease.authority(),CLOCK)).isEmpty();
            var second=nextAttempt(session,false);
            assertThat(session.service.execute(second,session.plan,operation)).isInstanceOf(NativeCallOutcome.KnownFailure.class);
            assertThat(operation.dispatched).hasValue(2);
            assertThat(jdbc.queryForObject("select count(*) from ocr_recognition",Integer.class)).isEqualTo(2);
        }
    }

    @Test void aNewAttemptReusesTheAlreadyReturnedNativeResultWithoutAnotherDispatch() {
        try (var session=session()) {
            var operation=new NativeLedgerFixture();
            var original=session.service.execute(session.lease,session.plan,operation);
            var second=nextAttempt(session,true);
            var recovered=session.service.execute(second,session.plan,operation);
            assertThat(recovered).isInstanceOf(NativeCallOutcome.KnownReturned.class);
            assertThat(recovered.reference().id()).isEqualTo(original.reference().id());
            assertThat(recovered.reference().use()).isEqualTo(FileParseFlowRuntimeRecords.NativeUse.REUSE);
            assertThat(operation.dispatched).hasValue(1);
            assertThat(jdbc.queryForObject("select reused_from_attempt_id from file_parse_flow_attempt where id=?",Long.class,second.attemptId())).isEqualTo(session.lease.attemptId());
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where decision_type='REUSE'",Integer.class)).isEqualTo(1);
            var laterPlan=new NativeCallPlan(session.plan.nativeKind(),session.plan.targetCode(),session.plan.targetVersion(),session.plan.targetBindingDigest(),
                    session.plan.inputDigest(),session.plan.purpose(),session.plan.ordinal(),second.authority().leaseUntil());
            assertThat(session.service.execute(second,laterPlan,operation).reference().id()).isEqualTo(original.reference().id());
            assertThat(operation.dispatched).hasValue(1);
        }
    }

    @Test void actualFunctionSourceReusesThroughTheSharedServiceAfterLostLocalAcceptance() {
        jdbc.execute("truncate managed_function_invocation");
        try (var session = session("MANAGED_FUNCTION_INVOCATION", FileParseToolDescriptor.PortGrant.REMOTE_TOOL)) {
            var repository = new io.saasforge.managedfunction.adapter.persistence.mybatis.JdbcManagedFunctionNativeInvocationRepository(
                    jdbc, tx, JSON, IDS::incrementAndGet, CLOCK);
            var functions = org.mockito.Mockito.mock(io.saasforge.managedfunction.application.ManagedFunctionService.class);
            var nativeService = new io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService(repository, functions, null, null, CLOCK);
            var target = new io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot("controlled-http",
                    io.saasforge.managedfunction.domain.ManagedFunctionPlatform.GENERIC,
                    io.saasforge.managedfunction.domain.ManagedFunctionTransport.DIRECT_HTTP,
                    io.saasforge.managedfunction.domain.InvocationMode.SYNC, 1, true, null, null, null, null,
                    java.net.URI.create("https://controlled.invalid/invoke"), io.saasforge.managedfunction.application.ManagedFunctionSessionRouting.none(),
                    java.time.Duration.ofSeconds(60), "1");
            var codec = new io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec(JSON);
            var reservations = new java.util.concurrent.atomic.AtomicInteger();
            var originalIdentity = new java.util.concurrent.atomic.AtomicReference<io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation.Identity>();
            java.util.function.BiFunction<FileParseFlowNodeLease, NativeCallPlan, NativeCallOperation> operation = (physical, selected) -> {
                var run = runs.find(physical.node().run()).orElseThrow();
                var snapshot = io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot.from(
                        run, nodes.find(physical.node()).orElseThrow(), physical, "test.native", "1", selected, List.of(), NOW);
                return new io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionToolExecutor(physical, snapshot, target,
                        io.saasforge.asynctask.core.AsyncJobRequester.system(), repository, nativeService, codec,
                        () -> {}, identity -> {
                            assertThat(originalIdentity.compareAndSet(null, identity)).isTrue();
                            var completion = new io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion("file-parse-tool/v1", identity,
                                    new io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion.Result(JSON.readTree("{\"actual\":true}"), null), List.of());
                            org.mockito.Mockito.when(functions.invokeNative(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                                    .thenReturn(io.saasforge.managedfunction.application.ManagedFunctionNativeDispatchResult.returned(
                                            io.saasforge.managedfunction.application.ManagedFunctionInvokeResult.completed(
                                                    JSON.convertValue(JSON.readTree(codec.writeToolCompletion(completion)), new tools.jackson.core.type.TypeReference<Map<String,Object>>() {}), "actual-runtime")));
                            return Map.of("contractVersion", "file-parse-tool/v1");
                        }, id -> {throw new AssertionError("SYNC has no callback");}, pending -> {reservations.incrementAndGet(); return pending.reservations();});
            };
            var original = session.service.execute(session.lease, session.plan, operation.apply(session.lease, session.plan));
            assertThat(original).isInstanceOf(NativeCallOutcome.KnownReturned.class);
            var second = nextAttempt(session, true);
            var requested = new NativeCallPlan(session.plan.nativeKind(), session.plan.targetCode(), session.plan.targetVersion(),
                    session.plan.targetBindingDigest(), session.plan.inputDigest(), session.plan.purpose(), session.plan.ordinal(), second.authority().leaseUntil());
            var recovered = session.service.execute(second, requested, operation.apply(second, requested));
            assertThat(recovered).isInstanceOf(NativeCallOutcome.KnownReturned.class);
            assertThat(recovered.reference().id()).isEqualTo(original.reference().id());
            assertThat(recovered.reference().use()).isEqualTo(FileParseFlowRuntimeRecords.NativeUse.REUSE);
            assertThat(reservations).as("known original return must not allocate fresh upload slots").hasValue(1);
            assertThat(((NativeCallOutcome.KnownReturned) recovered).value()).isEqualTo(((NativeCallOutcome.KnownReturned) original).value());
            assertThat(jdbc.queryForObject("select count(*) from managed_function_invocation", Integer.class)).isEqualTo(1);
            assertThat(jdbc.queryForObject("select reused_from_attempt_id from file_parse_flow_attempt where id=?", Long.class, second.attemptId())).isEqualTo(session.lease.attemptId());
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where decision_type='REUSE'", Integer.class)).isEqualTo(1);
            // Lose local acceptance again on the REUSE attempt; a third physical worker must still read producer one.
            var inspectors = new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeInspectionRegistry(List.of(
                    new io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionNativeInspection(repository, codec,
                            org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class))));
            var proofs = new MybatisFileParseFlowProofRepository(store,
                    org.mockito.Mockito.mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowQualityEvidencePort.class));
            var resumedClock = java.time.Clock.fixed(NOW.plusSeconds(4), java.time.ZoneOffset.UTC);
            var resumedStore = new FileParseFlowPersistenceSupport(jdbc, tx, JSON, IDS::incrementAndGet, resumedClock,
                    store.runs, store.nodes, store.attempts, store.decisions, store.items, store.dependencies);
            var recovery = new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService(
                    new MybatisFileParseFlowRecoveryRepository(resumedStore), run -> new FileParseFlowPlanResolver.Resolved(session.compiled, false, false),
                    session.registry, inspectors, proofs);
            jdbc.update("update async_job set attempts=3 where job_id=901");
            var a = second.authority();
            var thirdAuthority = new FlowExecutionAuthority(a.ownerGeneration(), a.flowGeneration(), a.parentJobId(), a.executionWindowNo(),
                    a.deadline(), a.childJobId(), 3, a.supervisionGeneration(), a.supervisionAttempt(), a.inputDigest(), a.toolDigest(), a.leaseUntil());
            recovery.recover(second.node().run(), thirdAuthority);
            assertThat(nodes.find(second.node()).orElseThrow().state().name()).isEqualTo("READY");
            var third = nodes.claim(second.node(), thirdAuthority, resumedClock).orElseThrow();
            var thirdReturn = session.service.execute(third, requested, operation.apply(third, requested));
            assertThat(thirdReturn).isInstanceOf(NativeCallOutcome.KnownReturned.class);
            assertThat(thirdReturn.reference().id()).isEqualTo(original.reference().id());
            assertThat(reservations).hasValue(1);
            assertThat(jdbc.queryForObject("select count(*) from managed_function_invocation", Integer.class)).isEqualTo(1);
            org.mockito.Mockito.verify(functions, org.mockito.Mockito.times(1)).invokeNative(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        }
    }

    @Test void aNewPhysicalWorkerRecoversALostAcceptanceAndOnlyReusesTheNativeReturn() {
        try(var session=session()) {
            var operation=new NativeLedgerFixture();
            var original=session.service.execute(session.lease,session.plan,operation);
            var authority=physicalRetry(session);
            recovery(session,operation).recover(session.lease.node().run(),authority);
            assertThat(nodes.find(session.lease.node()).orElseThrow().state().name()).isEqualTo("READY");
            var lease=nodes.claim(session.lease.node(),authority,CLOCK).orElseThrow();
            var returned=(NativeCallOutcome.KnownReturned)session.service.execute(lease,session.plan,operation);
            assertThat(returned.reference().id()).isEqualTo(original.reference().id());
            assertThat(attempts.acceptRetryable(lease,FileParseToolResult.success(returned.value()),session.compiled,session.descriptor).accepted()).isTrue();
            assertThat(operation.dispatched).hasValue(1);
            assertThat(attempts.accept(session.lease,FileParseToolResult.success(JSON.readTree("{}"))).accepted()).isFalse();
        }
    }

    @Test void lostUnknownWorkOnlyResumesAfterTheNativeLedgerHasAnActualLateReturn() {
        try(var session=session()) {
            var operation=new NativeLedgerFixture();operation.loseResponse=true;
            var original=session.service.execute(session.lease,session.plan,operation);
            var authority=physicalRetry(session);var recovery=recovery(session,operation);
            recovery.recover(session.lease.node().run(),authority);
            assertThat(nodes.find(session.lease.node()).orElseThrow().state().name()).isEqualTo("BLOCKED_UNKNOWN");
            assertThat(nodes.claim(session.lease.node(),authority,CLOCK)).isEmpty();
            var version=runs.find(session.lease.node().run()).orElseThrow().versionNo();
            recovery.recover(session.lease.node().run(),authority);
            assertThat(runs.find(session.lease.node().run()).orElseThrow().versionNo()).isEqualTo(version);
            assertThat(operation.dispatched).hasValue(1);
            jdbc.update("update ocr_recognition set result_payload='{}',completed_at=? where id=? and tenant_id=7 and source_app_id=10",at(NOW),original.reference().id());
            recovery.recover(session.lease.node().run(),authority);
            var lease=nodes.claim(session.lease.node(),authority,CLOCK).orElseThrow();
            var returned=(NativeCallOutcome.KnownReturned)session.service.execute(lease,session.plan,operation);
            assertThat(attempts.acceptRetryable(lease,FileParseToolResult.success(returned.value()),session.compiled,session.descriptor).accepted()).isTrue();
            assertThat(operation.dispatched).hasValue(1);
            assertThat(attempts.find(session.lease.node().run(),session.lease.attemptId()).orElseThrow().outcome().name()).isEqualTo("UNKNOWN");
        }
    }

    @Test void aParentTickRecoversATerminalChildWithTypedFailureFactsAndANewActivation() {
        try(var session=session()) {
            var operation=new NativeLedgerFixture();operation.temporaryFailure=true;
            session.service.execute(session.lease,session.plan,operation);
            jdbc.update("update async_job set status='FAILED' where job_id=901");
            var run=runs.find(session.lease.node().run()).orElseThrow();
            var parent=new FlowExecutionAuthority(7,1,900L,1,DEADLINE,900L,1,null,null,run.inputDigest(),run.planDigest(),DEADLINE);
            recovery(session,operation).recover(session.lease.node().run(),parent);
            var node=nodes.find(session.lease.node()).orElseThrow();
            assertThat(node.state().name()).isEqualTo("READY");
            assertThat(node.currentJobId()).isNull();
            assertThat(node.activationNo()).isEqualTo(2);
            assertThat(attempts.find(session.lease.node().run(),session.lease.attemptId()).orElseThrow().outputPayload()).isNotNull();
        }
    }

    @Test void cancellationDuringNativeInspectionCannotInstallANewAcceptanceFrontier() {
        try(var session=session()) {
            var operation=new NativeLedgerFixture();session.service.execute(session.lease,session.plan,operation);
            var authority=physicalRetry(session);
            var recovery=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService(new MybatisFileParseFlowRecoveryRepository(store),
                    run -> new FileParseFlowPlanResolver.Resolved(session.compiled,false,false),session.registry,(candidate,preparation) -> {
                        var outcome=operation.lookup(preparation.reference(),preparation.plan());
                        jdbc.update("update file_parse_request set status='CANCELLED' where id=100 and tenant_id=7 and source_app_id=10");
                        return outcome;
                    });
            recovery.recover(session.lease.node().run(),authority);
            assertThat(nodes.find(session.lease.node()).orElseThrow().state().name()).isEqualTo("RUNNING");
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where decision_type='REUSE'",Integer.class)).isZero();
            assertThat(operation.dispatched).hasValue(1);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"SUCCESS","TEMPORARY","HARD"})
    void aToolCannotTurnAnUnconfirmedNativeCallIntoSuccessOrKnownFailure(String reported) {
        try(var session=session()) {
            var operation=new NativeLedgerFixture();operation.loseResponse=true;
            session.service.execute(session.lease,session.plan,operation);
            var result=reported.equals("SUCCESS")?FileParseToolResult.success(JSON.readTree("{}")):
                    new FileParseToolResult(null,List.of(),List.of(),new FileParseToolResult.Failure(FileParseToolResult.FailureKind.valueOf(reported),"TOOL_REPORTED_FAILURE",Set.of(),List.of()));
            assertThat(attempts.acceptRetryable(session.lease,result,session.compiled,session.descriptor).accepted()).isTrue();
            assertThat(nodes.find(session.lease.node()).orElseThrow().state().name()).isEqualTo("BLOCKED_UNKNOWN");
            assertThat(attempts.find(session.lease.node().run(),session.lease.attemptId()).orElseThrow().outcome().name()).isEqualTo("UNKNOWN");
            assertThat(operation.dispatched).hasValue(1);
        }
    }

    @Test void nativeReadinessInspectsTheOriginalCallWhileTheOwnerIsInactiveAndNeverRedispatches() {
        try(var session=session()) {
            var operation=new NativeLedgerFixture();operation.loseResponse=true;
            var original=session.service.execute(session.lease,session.plan,operation);
            jdbc.update("update file_parse_request set status='FAILED' where id=100");
            var repository=new MybatisFileParseFlowRecoveryRepository(store);
            var readiness=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeReadinessService(repository,(candidate,preparation) -> {
                operation.verify(preparation.reference(),preparation.callIdentity(),preparation.plan());
                return operation.lookup(preparation.reference(),preparation.plan());
            });
            assertThat(readiness.isReady(SCOPE,100L)).isFalse();
            assertThat(repository.nativeCallsForRequest(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,20L),100L,0,100)).isEmpty();
            jdbc.update("update ocr_recognition set result_payload='{}',completed_at=? where id=? and tenant_id=7 and source_app_id=10",at(NOW),original.reference().id());
            assertThat(readiness.isReady(SCOPE,100L)).isTrue();
            assertThat(operation.dispatched).hasValue(1);
            assertThat(nodes.find(session.lease.node()).orElseThrow().state().name()).isEqualTo("RUNNING");
        }
    }

    @Test void retentionReadsEveryOriginalNativePreparationAfterCancellationWithoutAcceptingOrRedispatching() {
        try(var session=session()) {
            var operation=new NativeLedgerFixture();operation.loseResponse=true;
            var original=session.service.execute(session.lease,session.plan,operation);
            jdbc.update("update file_parse_request set status='FAILED' where id=100");
            jdbc.update("update file_parse_flow_run set state='CANCELLED' where id=?",session.lease.node().run().runId());
            var repository=new MybatisFileParseFlowRecoveryRepository(store);
            var inspection=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRetentionService(repository,(candidate,preparation)->{
                operation.verify(preparation.reference(),preparation.callIdentity(),preparation.plan());
                return operation.lookup(preparation.reference(),preparation.plan());
            });
            assertThat(inspection.hasUnresolved(session.lease.node().run())).isTrue();
            assertThat(repository.nativeCallsForFlow(new FileParseFlowRunRef(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,20L),session.lease.node().run().runId()),0,100)).isEmpty();
            jdbc.update("update ocr_recognition set result_payload='{}',completed_at=? where id=? and tenant_id=7 and source_app_id=10",at(NOW),original.reference().id());
            assertThat(inspection.hasUnresolved(session.lease.node().run())).isFalse();
            assertThat(operation.dispatched).hasValue(1);
            assertThat(nodes.find(session.lease.node()).orElseThrow().state().name()).isEqualTo("RUNNING");
            assertThat(attempts.find(session.lease.node().run(),session.lease.attemptId()).orElseThrow().outcome().name()).isEqualTo("RUNNING");
        }
    }

    @Test void exhaustedCoordinationTimeKeepsNativeReturnAndDefersGraphRecoveryUntilTheNextTick() {
        try (var session=session()) {
            var operation=new NativeLedgerFixture();
            var returned=session.service.execute(session.lease,session.plan,operation);
            var authority=physicalRetry(session);
            var time=new java.util.concurrent.atomic.AtomicReference<>(NOW);
            var clock=new java.time.Clock() {
                public java.time.ZoneId getZone() {return java.time.ZoneOffset.UTC;}
                public java.time.Clock withZone(java.time.ZoneId zone) {return this;}
                public java.time.Instant instant() {return time.get();}
            };
            var inspections=new java.util.concurrent.atomic.AtomicInteger();
            var recovery=new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService(
                    new MybatisFileParseFlowRecoveryRepository(store),
                    ignored -> new FileParseFlowPlanResolver.Resolved(session.compiled,false,false),session.registry,(candidate,preparation) -> {
                        if(inspections.incrementAndGet()==1)time.set(NOW.plusSeconds(3));
                        return operation.lookup(preparation.reference(),preparation.plan());
                    });
            recovery.recoverUntil(session.lease.node().run(),authority,clock,NOW.plusSeconds(2));
            assertThat(nodes.find(session.lease.node()).orElseThrow().state().name()).isEqualTo("RUNNING");
            assertThat(operation.lookup(returned.reference(),session.plan)).isInstanceOf(NativeCallOutcome.KnownReturned.class);
            assertThat(jdbc.queryForObject("select count(*) from file_parse_flow_decision where decision_type='REUSE'",Integer.class)).isZero();
            recovery.recoverUntil(session.lease.node().run(),authority,clock,NOW.plusSeconds(6));
            assertThat(nodes.find(session.lease.node()).orElseThrow().state().name()).isEqualTo("READY");
            assertThat(inspections).hasValue(2);
            assertThat(operation.dispatched).hasValue(1);
        }
    }

    private static io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService recovery(Session session,NativeLedgerFixture operation) {
        return new io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeRecoveryService(new MybatisFileParseFlowRecoveryRepository(store),
                run -> new FileParseFlowPlanResolver.Resolved(session.compiled,false,false),session.registry,(candidate,preparation) -> {
                    operation.verify(preparation.reference(),preparation.callIdentity(),preparation.plan());
                    return operation.lookup(preparation.reference(),preparation.plan());
                });
    }
    private static FlowExecutionAuthority physicalRetry(Session session) {
        jdbc.update("update async_job set attempts=2 where job_id=901");
        var a=session.lease.authority();
        return new FlowExecutionAuthority(a.ownerGeneration(),a.flowGeneration(),a.parentJobId(),a.executionWindowNo(),a.deadline(),a.childJobId(),2,
                a.supervisionGeneration(),a.supervisionAttempt(),a.inputDigest(),a.toolDigest(),a.leaseUntil());
    }

    /** Establishes the durable frontier produced by recovery; this test covers native reuse, not lost-Job detection. */
    private static FileParseFlowNodeLease nextAttempt(Session session,boolean lostAcceptance) {
        if(lostAcceptance) {
            jdbc.update("update file_parse_flow_attempt set outcome='KNOWN_FAILED',error_type='TEMPORARY',error_code='FLOW_ACCEPTANCE_LOST',completed_at=? where id=?",at(NOW),session.lease.attemptId());
            jdbc.update("update file_parse_flow_node set state='WAITING_RETRY',next_run_at=? where id=?",at(NOW),session.lease.node().nodeId());
        }
        var later=java.time.Clock.fixed(NOW.plusSeconds(3),java.time.ZoneOffset.UTC);
        jdbc.update("update async_job set attempts=2 where job_id=901");
        var previous=session.lease.authority();
        var authority=new FlowExecutionAuthority(previous.ownerGeneration(),previous.flowGeneration(),previous.parentJobId(),previous.executionWindowNo(),previous.deadline(),
                previous.childJobId(),2,previous.supervisionGeneration(),previous.supervisionAttempt(),previous.inputDigest(),previous.toolDigest(),previous.leaseUntil().plusSeconds(10));
        return nodes.claim(session.lease.node(),authority,later).orElseThrow();
    }

    private static Session session() {
        return session("OCR_RECOGNITION", FileParseToolDescriptor.PortGrant.OCR);
    }
    private static Session session(String nativeKind, FileParseToolDescriptor.PortGrant grant) {
        var engine=new FileParseToolFlowTestRuntime();
        var schema=JSON.readTree(FileParseToolFlowTestRuntime.EMPTY);
        var descriptor=new FileParseToolDescriptor("test.native","1",HASH,Set.of(FileParseStageCode.EXTRACT),Set.of(FileParseExecutionTarget.IN_PROCESS),
                schema,schema,schema,FileParseToolDescriptor.EffectClass.EXTERNAL_CALL,FileParseToolDescriptor.ResourceLimits.defaults(),Set.of(),
                FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY,Set.of(),Set.of(),"native-fixture/v1",
                new FileParseToolDescriptor.RetryContract(Set.of(FileParseToolResult.FailureKind.TEMPORARY),3,true,true),Set.of(grant));
        FileParseTool tool=new FileParseTool() {
            public FileParseToolDescriptor descriptor() { return descriptor; }
            public FileParseToolResult execute(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input,io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext context) { throw new AssertionError("native metadata test"); }
        };
        var registry=new FileParseToolRegistry(List.of(tool));
        var definition=FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"TOOL\",\"id\":\"native\",\"tool\":{\"code\":\"test.native\",\"version\":\"1\"},\"inputs\":{},\"parameters\":{},\"retry\":{\"maxAttempts\":3}}}");
        var compiled=new FileParseFlowCompiler(registry,engine.expressions).compile(new FileParseFlowCompileRequest(definition,FileParseStageCode.EXTRACT,new FileParseFlowPortSchema(schema),
                io.saasforge.expression.model.ExpressionScopeKey.app(SCOPE.sourceAppId()),"profile:500",1L,FileParseFlowLimits.defaults(),FileParseFlowCompileRequest.Mode.PUBLISH));
        var run=runs.freeze(owner(),compiled,input(),window()); var ref=new FileParseFlowRunRef(SCOPE,run.id());
        var node=nodes.activate(ref,"body",FileParseFlowNodeIdentity.key(compiled.digest(),"body",Map.of()),null,null,null,compiled.definition().body().kind(),901L,"async-job:900");
        var authority=new FlowExecutionAuthority(7,1,900L,1,DEADLINE,901L,1,null,null,HASH,compiled.tools().getFirst().descriptorDigest(),NOW.plusSeconds(60));
        var lease=nodes.claim(new FlowNodeRef(ref,node.id()),authority,CLOCK).orElseThrow();
        var repository=new MybatisFileParseFlowNativeCallRepository(store,ignored -> new FileParseFlowPlanResolver.Resolved(compiled,false,false),registry);
        var nativePlan=new NativeCallPlan(nativeKind,"fixture-provider","1",HASH,HASH,"recognition",1,authority.leaseUntil());
        return new Session(engine,repository,new FileParseFlowNativeCallService(repository),lease,nativePlan,compiled,descriptor,registry);
    }
    record Session(FileParseToolFlowTestRuntime engine,MybatisFileParseFlowNativeCallRepository repository,FileParseFlowNativeCallService service,
            FileParseFlowNodeLease lease,NativeCallPlan plan,
            io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan compiled,FileParseToolDescriptor descriptor,FileParseToolRegistry registry) implements AutoCloseable {
        public void close() { engine.close(); }
    }

    private static final class NativeLedgerFixture implements NativeCallOperation {
        final AtomicInteger dispatched=new AtomicInteger();
        boolean rejectVerification,loseResponse,temporaryFailure;
        public String nativeKind() { return "OCR_RECOGNITION"; }
        public FileParseToolDescriptor.PortGrant requiredGrant() { return FileParseToolDescriptor.PortGrant.OCR; }
        public Preparation prepare(String identity,NativeCallPlan plan) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            var existing=jdbc.queryForList("select id from ocr_recognition where tenant_id=7 and source_app_id=10 and idempotency_key=?",Long.class,identity);
            if (!existing.isEmpty()) return new Preparation(reference(existing.getFirst(),plan),false);
            long id=IDS.incrementAndGet();
            jdbc.update("""
                    insert into ocr_recognition(id,tenant_id,source_app_id,file_code,source_type,recognition_type,provider_code,idempotency_key,
                        result_summary_payload,created_at,updated_at,version_no)
                    values (?,7,10,'synthetic-native-file','FILE','GENERAL_TEXT','fixture-provider',?,?::jsonb,?,?,0)
                    """,id,identity,JSON.writeValueAsString(Map.of("planDigest",plan.digest())),at(NOW),at(NOW));
            return new Preparation(reference(id,plan),true);
        }
        public void verify(FileParseFlowRuntimeRecords.NativeReference reference,String identity,NativeCallPlan plan) {
            if (rejectVerification) throw new IllegalStateException("controlled native verification failure");
            var row=jdbc.queryForMap("select idempotency_key,result_summary_payload::text as summary from ocr_recognition where tenant_id=7 and source_app_id=10 and id=?",reference.id());
            assertThat(row.get("idempotency_key")).isEqualTo(identity);
            assertThat(JSON.readTree(row.get("summary").toString()).path("planDigest").asText()).isEqualTo(plan.digest());
        }
        public NativeCallOutcome dispatch(FileParseFlowRuntimeRecords.NativeReference reference,NativeCallPlan plan) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse(); dispatched.incrementAndGet();
            if (loseResponse) throw new IllegalStateException("controlled response loss");
            jdbc.update("update ocr_recognition set result_payload=?::jsonb,completed_at=?,updated_at=? where id=? and tenant_id=7 and source_app_id=10",
                    temporaryFailure?"{\"failure\":\"TEMPORARY\"}":"{}",at(NOW),at(NOW),reference.id());
            return lookup(reference,plan);
        }
        public NativeCallOutcome lookup(FileParseFlowRuntimeRecords.NativeReference reference,NativeCallPlan plan) {
            String payload=jdbc.queryForObject("select result_payload::text from ocr_recognition where id=? and tenant_id=7 and source_app_id=10",String.class,reference.id());
            if(payload==null)return new NativeCallOutcome.Unknown(reference,"NATIVE_RESPONSE_UNCONFIRMED");
            if(JSON.readTree(payload).has("failure"))return new NativeCallOutcome.KnownFailure(reference,
                    new FileParseToolResult.Failure(FileParseToolResult.FailureKind.TEMPORARY,"NATIVE_TEMPORARY_FAILURE",Set.of(),List.of()));
            return new NativeCallOutcome.KnownReturned(reference,JSON.readTree(payload));
        }
        private static FileParseFlowRuntimeRecords.NativeReference reference(Long id,NativeCallPlan plan) {
            return new FileParseFlowRuntimeRecords.NativeReference("OCR_RECOGNITION",id,FileParseFlowRuntimeRecords.NativeUse.DISPATCH,plan.slot(),plan.targetBindingDigest());
        }
    }
}
