package io.saasforge.fileparsing.adapter.persistence.mybatis.toolflow;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.managedfunction.adapter.persistence.mybatis.JdbcManagedFunctionNativeInvocationRepository;
import io.saasforge.managedfunction.application.ManagedFunctionSessionRouting;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionNativeCall;
import io.saasforge.managedfunction.domain.ManagedFunctionPlatform;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import io.saasforge.security.PrincipalType;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseNativeFunctionLedgerPostgresTest extends FileParseFlowPostgresSupport {
    JdbcManagedFunctionNativeInvocationRepository repository;
    @BeforeEach void nativeLedger() {
        jdbc.execute("truncate managed_function_invocation");
        repository=new JdbcManagedFunctionNativeInvocationRepository(jdbc,tx,JSON,IDS::incrementAndGet,CLOCK);
    }
    ManagedFunctionNativeCall call(long app,String identity) {
        return new ManagedFunctionNativeCall(7L,app,identity,901L,1,new AsyncJobRequester(PrincipalType.SYS_USER,8L),
                "async-job:901/attempt:1","tool.extract",new ManagedFunctionTargetSnapshot("controlled-http",ManagedFunctionPlatform.GENERIC,
                ManagedFunctionTransport.DIRECT_HTTP,InvocationMode.SYNC,1,true,null,null,null,null,URI.create("https://controlled.invalid/invoke"),
                ManagedFunctionSessionRouting.none(),Duration.ofSeconds(60),"registered-1"),HASH,HASH,
                JSON.readTree("{\"flowRunId\":\"10001\",\"outputs\":[]}"),NOW,DEADLINE);
    }
    @Test void preparationIsScopedAndExactAndNeverInventsAnotherJob() {
        var prepared=repository.prepare(call(10,"native:function:one"));
        assertThat(prepared.firstPreparation()).isTrue();
        assertThat(repository.prepare(call(10,"native:function:one")).fact().id()).isEqualTo(prepared.fact().id());
        assertThat(repository.prepare(call(10,"native:function:one")).firstPreparation()).isFalse();
        assertThat(repository.find(7L,20L,prepared.fact().id())).isEmpty();
        assertThatThrownBy(() -> repository.prepare(call(20,"native:function:one"))).hasMessageContaining("FUNCTION_NATIVE_CALLER_NOT_CURRENT");
        assertThat(jdbc.queryForObject("select count(*) from async_job where job_id=901",Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("select requested_by_id from managed_function_invocation where id=?",Long.class,prepared.fact().id())).isEqualTo(8L);
        assertThatThrownBy(() -> jdbc.update("update managed_function_invocation set input_digest=? where id=?","b".repeat(64),prepared.fact().id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
    }
    @Test void originalKnownReturnCanArriveAfterCancellationWithoutRevivingTheCaller() {
        var original=repository.prepare(call(10,"native:function:late")).fact();
        assertThat(repository.claim(original)).isTrue();assertThat(repository.claim(original)).isFalse();
        repository.unknown(original,"FUNCTION_RESPONSE_LOST");
        jdbc.update("update async_job set status='CANCELLED',attempts=2 where job_id=901");
        repository.returned(original,JSON.readTree("{\"actual\":true}"),"actual-runtime");
        var known=repository.find(7L,10L,original.id()).orElseThrow();
        assertThat(known.state()).isEqualTo(ManagedFunctionNativeInvocationRepository.State.RETURNED);
        assertThat(known.output().path("actual").booleanValue()).isTrue();assertThat(repository.claim(original)).isFalse();
        assertThat(jdbc.queryForObject("select status from async_job where job_id=901",String.class)).isEqualTo("CANCELLED");
        repository.returned(original,JSON.readTree("{\"actual\":true}"),"actual-runtime");
        assertThatThrownBy(() -> repository.returned(original,JSON.readTree("{\"forged\":true}"),"actual-runtime"))
                .hasMessageContaining("FUNCTION_NATIVE_RETURN_IMMUTABLE");
    }
    @Test void lostDispatchRemainsUnknownAndCannotBeResetWithSqlOrAnotherPreparation() {
        var original=repository.prepare(call(10,"native:function:lost")).fact();repository.claim(original);repository.unknown(original,"FUNCTION_ACCEPTANCE_UNKNOWN");
        assertThat(repository.prepare(call(10,"native:function:lost")).firstPreparation()).isFalse();assertThat(repository.claim(original)).isFalse();
        assertThatThrownBy(() -> jdbc.update("update managed_function_invocation set state='RESERVED' where id=?",original.id()))
                .isInstanceOf(org.springframework.dao.DataAccessException.class);
        assertThat(repository.find(7L,10L,original.id()).orElseThrow().state()).isEqualTo(ManagedFunctionNativeInvocationRepository.State.UNKNOWN);
    }
    @Test void changedPhysicalAttemptCannotDispatchAReservedCall() {
        var original=repository.prepare(call(10,"native:function:reserved")).fact();
        jdbc.update("update async_job set attempts=2 where job_id=901");assertThat(repository.claim(original)).isFalse();
        assertThatThrownBy(() -> repository.returned(original,JSON.readTree("{}"),"forged"))
                .hasMessageContaining("FUNCTION_NATIVE_NOT_DISPATCHED");
    }
    io.saasforge.asynctask.port.AsyncJobWritebackTokenService tokens() {
        return new io.saasforge.asynctask.adapter.security.HmacAsyncJobWritebackTokenService(JSON,CLOCK,"fixture",
                java.util.Map.of("fixture",java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("controlled-fixture-key-with-at-least-32-bytes".getBytes(java.nio.charset.StandardCharsets.UTF_8))),Duration.ofHours(1),Duration.ZERO);
    }
    @Test void callbackRequiresTheOriginalCryptographicInvocationAndDoesNotUseTheLatestJobAttempt() {
        var original=repository.prepare(call(10,"native:function:callback")).fact();
        var service=new io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService(repository,
                org.mockito.Mockito.mock(io.saasforge.managedfunction.application.ManagedFunctionService.class),tokens(),"fixture",CLOCK);
        var callback=service.writeback(original,URI.create("https://controlled.invalid/completion"));
        var authenticated=tokens().verify(callback.token(),NOW);
        assertThat(authenticated.allowedOperations()).containsExactly(io.saasforge.asynctask.core.AsyncJobWritebackOperation.NATIVE_RESULT);
        assertThatThrownBy(() -> tokens().verify(callback.token()+"changed",NOW)).isInstanceOf(IllegalArgumentException.class);
        repository.claim(original);repository.unknown(original,"FUNCTION_RESPONSE_LOST");
        jdbc.update("update async_job set status='CANCELLED',attempts=2 where job_id=901");
        var output=JSON.readTree("{\"actual\":\"callback\"}");
        assertThat(service.complete(authenticated,original.id(),output).output()).isEqualTo(output);
        assertThat(service.complete(authenticated,original.id(),output).output()).isEqualTo(output);
        assertThat(jdbc.queryForObject("select status from async_job where job_id=901",String.class)).isEqualTo("CANCELLED");
        var wrong=new io.saasforge.asynctask.core.AsyncJobWritebackContext(7L,10L,901L,2,authenticated.invocationCode(),authenticated.allowedOperations(),NOW,DEADLINE,"fixture");
        assertThatThrownBy(() -> service.complete(wrong,original.id(),output)).hasMessageContaining("FUNCTION_NATIVE_CALLBACK_MISMATCH");
    }
    @Test void identicalProtectedCallbackAfterInlineReturnPreservesOriginalRuntimeReceipt() {
        var original = repository.prepare(call(10, "native:function:inline")).fact();
        var service = new io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService(repository,
                org.mockito.Mockito.mock(io.saasforge.managedfunction.application.ManagedFunctionService.class), tokens(), "fixture", CLOCK);
        var context = tokens().verify(service.writeback(original, URI.create("https://controlled.invalid/completion")).token(), NOW);
        repository.claim(original);
        var output = JSON.readTree("{\"actual\":true}");
        repository.returned(original, output, "actual-inline-runtime");
        assertThat(service.complete(context, original.id(), output).runtimeRequestId()).isEqualTo("actual-inline-runtime");
        assertThat(service.complete(context, original.id(), output).output()).isEqualTo(output);
        repository.returned(original, output, "later-inline-observation");
        assertThat(repository.find(7L, 10L, original.id()).orElseThrow().runtimeRequestId()).isEqualTo("actual-inline-runtime");
        assertThatThrownBy(() -> service.complete(context, original.id(), JSON.readTree("{\"changed\":true}")))
                .hasMessageContaining("FUNCTION_NATIVE_RETURN_IMMUTABLE");
    }
    @Test void synchronousSourceIsSavedBeforeLocalAcceptanceAndNeverDispatchedTwice() {
        var original=repository.prepare(call(10,"native:function:sync")).fact();
        var functions=org.mockito.Mockito.mock(io.saasforge.managedfunction.application.ManagedFunctionService.class);
        org.mockito.Mockito.when(functions.invokeNative(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(io.saasforge.managedfunction.application.ManagedFunctionNativeDispatchResult.returned(
                        io.saasforge.managedfunction.application.ManagedFunctionInvokeResult.completed(java.util.Map.of("actual",true),"runtime-one")));
        var service=new io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService(repository,functions,tokens(),"fixture",CLOCK);
        assertThat(service.dispatch(original,() -> java.util.Map.of("transient",true),null).state()).isEqualTo(ManagedFunctionNativeInvocationRepository.State.RETURNED);
        assertThat(service.dispatch(original,() -> {throw new AssertionError("no IO on replay");},null).state()).isEqualTo(ManagedFunctionNativeInvocationRepository.State.RETURNED);
        org.mockito.Mockito.verify(functions,org.mockito.Mockito.times(1)).invokeNative(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
    }
    @Test void transportUncertaintyCannotTurnIntoAKnownFailureOrBeRedispatched() {
        var original=repository.prepare(call(10,"native:function:uncertain")).fact();
        var functions=org.mockito.Mockito.mock(io.saasforge.managedfunction.application.ManagedFunctionService.class);
        org.mockito.Mockito.when(functions.invokeNative(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(io.saasforge.managedfunction.application.ManagedFunctionNativeDispatchResult.unknown(
                        io.saasforge.managedfunction.application.ManagedFunctionInvokeResult.failed(
                        new io.saasforge.managedfunction.application.ManagedFunctionInvokeResult.ManagedFunctionError("ACCEPTANCE_UNKNOWN","controlled",true),null)));
        var service=new io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService(repository,functions,tokens(),"fixture",CLOCK);
        assertThat(service.dispatch(original,() -> java.util.Map.of(),null).state()).isEqualTo(ManagedFunctionNativeInvocationRepository.State.UNKNOWN);
        assertThat(repository.claim(original)).isFalse();
    }

    @Test void flowRemoteSourceUsesAnActualOwnedIdAndRetainsItsFullOriginalFenceAfterCancellation() {
        var run=freeze();var lease=nodes.claim(ready(run),authority(),CLOCK).orElseThrow();
        var node=nodes.find(lease.node()).orElseThrow();
        var plan=new io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan("MANAGED_FUNCTION_INVOCATION","tool.extract","registered-1",HASH,HASH,"tool",1,lease.authority().leaseUntil());
        var snapshot=io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot.from(run,node,lease,"remote.fixture","1",plan,java.util.List.of(),NOW);
        var functions=org.mockito.Mockito.mock(io.saasforge.managedfunction.application.ManagedFunctionService.class);
        var service=new io.saasforge.managedfunction.application.ManagedFunctionNativeInvocationService(repository,functions,tokens(),"fixture",CLOCK);
        var codec=new io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec(JSON);
        var operation=new io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionToolExecutor(lease,snapshot,call(10,"unused").target(),
                new AsyncJobRequester(PrincipalType.SYS_USER,8L),repository,service,codec,() -> {},identity -> {
                    var result=new io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion("file-parse-tool/v1",identity,
                            new io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion.Result(JSON.readTree("{\"actual\":true}"),null),java.util.List.of());
                    org.mockito.Mockito.when(functions.invokeNative(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                            .thenReturn(io.saasforge.managedfunction.application.ManagedFunctionNativeDispatchResult.returned(
                                    io.saasforge.managedfunction.application.ManagedFunctionInvokeResult.completed(JSON.convertValue(JSON.readTree(codec.writeToolCompletion(result)),new tools.jackson.core.type.TypeReference<java.util.Map<String,Object>>() {}),"actual-runtime")));
                    return java.util.Map.of("contractVersion","file-parse-tool/v1");
                },id -> URI.create("https://controlled.invalid/completion/"+id));
        var prepared=operation.prepare("native:flow:remote",plan);operation.verify(prepared.reference(),"native:flow:remote",plan);
        var outcome=operation.dispatch(prepared.reference(),plan);assertThat(outcome).isInstanceOf(io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned.class);
        var source=new io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionToolSource(repository,codec);
        var body=JSON.treeToValue(((io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome.KnownReturned)outcome).value(),io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion.class);
        var verified=new io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution(
                io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution.Producer.MANAGED_FUNCTION,SCOPE,prepared.reference().id(),
                io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(JSON.valueToTree(body)));
        jdbc.update("update async_job set status='CANCELLED' where job_id=901");
        assertThat(source.find(verified).orElseThrow().invocation().attemptId()).isEqualTo(lease.attemptId());
        assertThat(new io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService(source).accept(verified,body))
                .isEqualTo(outcome);
        assertThat(operation.lookup(prepared.reference(),plan)).isEqualTo(outcome);
        var resources=org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        var inspector=new io.saasforge.fileparsing.adapter.toolflow.remote.ManagedFunctionNativeInspection(repository,codec,resources);
        var preparation=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(1L,plan,prepared.reference(),"native:flow:remote");
        var candidate=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.Candidate(run,node,
                attempts.find(lease.node().run(),lease.attemptId()).orElseThrow(),java.util.List.of(preparation));
        assertThat(inspector.readOnly(candidate,preparation)).isEqualTo(outcome);
        org.mockito.Mockito.verifyNoInteractions(resources);
        var forged=new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(1L,plan,prepared.reference(),"forged:call");
        assertThatThrownBy(() -> inspector.readOnly(candidate,forged)).hasMessageContaining("REMOTE_TOOL_NATIVE_SOURCE_DRIFT");

        org.mockito.Mockito.verify(functions,org.mockito.Mockito.times(1)).invokeNative(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
    }

}
