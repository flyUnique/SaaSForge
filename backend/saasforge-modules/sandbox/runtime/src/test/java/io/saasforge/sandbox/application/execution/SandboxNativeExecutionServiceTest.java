package io.saasforge.sandbox.application.execution;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.SandboxActorRef;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Controlled orchestration only; actual original source/result guards are covered by PostgreSQL tests. */
class SandboxNativeExecutionServiceTest {
    static final Instant NOW=Instant.parse("2026-10-31T00:00:00Z");
    static final String HASH="a".repeat(64);
    static final SandboxRuntimeScope SCOPE=new SandboxRuntimeScope(7L,10L);
    final SandboxNativeExecutionRepository repository=mock(SandboxNativeExecutionRepository.class);
    final SandboxExecutionFacade facade=mock(SandboxExecutionFacade.class);
    final SandboxSystemActorPolicy policy=mock(SandboxSystemActorPolicy.class);
    final AtomicReference<SandboxNativeExecutionRepository.Fact> stored=new AtomicReference<>();
    final SandboxNativeExecutionService service=new SandboxNativeExecutionService(repository,facade,policy,Clock.fixed(NOW,ZoneOffset.UTC));
    SandboxNativeExecutionCall call;
    SandboxNativeExecutionRepository.Fact original;
    SandboxProcessSpec process() {return new SandboxProcessSpec("python3",List.of("runner.py"),new SandboxWorkspacePath("workspace"),Map.of(),new SandboxProcessLimits(1,1048576,1024,Duration.ofSeconds(30)));}
    @BeforeEach void setup() {
        String processDigest=Sha256Digests.bytes(JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(process())).getBytes(StandardCharsets.UTF_8));
        var target=new SandboxNativeExecutionCall.Target("TEST_EXECUTION","actual-owner","TEST_NATIVE","python",1,"small",1,"controlled",1,
                new SandboxResourceScopes(MetadataScope.APP,MetadataScope.APP,MetadataScope.APP),"sha256:"+HASH,"sha256:"+HASH,"sha256:"+HASH,processDigest,Set.of("result.json"),1024,1024);
        call=new SandboxNativeExecutionCall(SCOPE,"native:sandbox:original",901L,1,AsyncJobRequester.system(),"async-job:901/attempt:1","native-runner","1",HASH,HASH,target,
                JsonContractSupport.strictMapper().readTree("{}"),NOW,NOW.plusSeconds(30));
        original=new SandboxNativeExecutionRepository.Fact(300L,call,"controlled-native-source",SandboxNativeExecutionRepository.State.RESERVED,null,null,null,null,null);stored.set(original);
        when(facade.supportsNativeSelection()).thenReturn(true);when(facade.supportsNativeLimits()).thenReturn(true);when(facade.supportsNativeCapture()).thenReturn(true);
        when(repository.prepare(call)).thenReturn(new SandboxNativeExecutionRepository.Preparation(original,true));
        when(repository.find(SCOPE,300L)).thenAnswer(invocation -> Optional.of(stored.get()));
        when(repository.claim(any(),any())).thenAnswer(invocation -> {var current=stored.get();if(current.state()!=SandboxNativeExecutionRepository.State.RESERVED)return false;
            stored.set(new SandboxNativeExecutionRepository.Fact(300L,call,original.producerToken(),SandboxNativeExecutionRepository.State.DISPATCHED,invocation.getArgument(1),null,null,null,null));return true;});
        when(policy.requireBinding(any())).thenReturn(new SandboxSystemActorPolicy.SandboxSystemActorBinding(new SandboxActorRef("SYSTEM",null,"sandbox-execution:300"),"controlled",1,1024));
        doAnswer(invocation -> {var result=(SandboxNativeExecutionResult)invocation.getArgument(1);
            stored.set(new SandboxNativeExecutionRepository.Fact(300L,call,original.producerToken(),SandboxNativeExecutionRepository.State.RETURNED,stored.get().commandDigest(),result,HASH,null,null));return null;})
                .when(repository).returned(any(),any());
        doAnswer(invocation -> {stored.set(new SandboxNativeExecutionRepository.Fact(300L,call,original.producerToken(),SandboxNativeExecutionRepository.State.UNKNOWN,stored.get().commandDigest(),null,null,null,invocation.getArgument(1)));return null;})
                .when(repository).unknown(any(),any());
        doAnswer(invocation -> {stored.set(new SandboxNativeExecutionRepository.Fact(300L,call,original.producerToken(),SandboxNativeExecutionRepository.State.KNOWN_FAILED,null,null,null,invocation.getArgument(1),null));return null;})
                .when(repository).knownFailure(any(),any());
    }
    ExecuteSandboxProcessCommand command(long app) {
        return new ExecuteSandboxProcessCommand(new SandboxExecutionAuthority.System(new SandboxRuntimeScope(7L,app),"TEST_NATIVE",null,"sandbox-execution:300"),
                "TEST_EXECUTION","actual-owner","python",1,"small",1,"controlled",1,process(),List.of(),Set.of("result.json"),Duration.ofSeconds(30),"native-sandbox:300",call.target().resourceScopes());
    }
    SandboxNativeExecutionResult raw() {
        var execution=new SandboxExecutionResult(SandboxExecutionResult.Status.SUCCEEDED,100L,101L,103L,0,Map.of(),List.of(),Map.of(),null,false);
        return new SandboxNativeExecutionResult(execution,List.of());
    }
    @Test void unsupportedOrUnqualifiedExecutorsCannotPrepareAnyNativeCall() {
        when(facade.supportsNativeCapture()).thenReturn(false);
        assertThatThrownBy(() -> service.prepare(call)).hasMessageContaining("SANDBOX_NATIVE_EXECUTOR_UNAVAILABLE");verifyNoInteractions(repository,policy);
        when(facade.supportsNativeCapture()).thenReturn(true);doThrow(new IllegalArgumentException("not authorized")).when(policy).validateBinding(any());
        assertThatThrownBy(() -> service.prepare(call)).hasMessageContaining("not authorized");verifyNoInteractions(repository);
    }
    @Test void originalKnownRawIsSavedBeforeReturningAndASecondCallDoesNotExecuteOrBuildAnotherBody() {
        assertThat(service.prepare(call).fact().id()).isEqualTo(300L);
        when(facade.captureAndWait(any(),any())).thenAnswer(invocation -> {
            SandboxExecutionLimits limits = invocation.getArgument(1);
            assertThat(limits.selection()).isEqualTo(new io.saasforge.sandbox.application.SandboxMetadataSelection(
                    call.target().templateDigest(), call.target().profileDigest(), call.target().providerRouteDigest()));
            return raw();
        });
        assertThat(service.dispatch(original,() -> command(10)).state()).isEqualTo(SandboxNativeExecutionRepository.State.RETURNED);
        assertThat(service.dispatch(original,() -> {throw new AssertionError("no source IO on replay");}).state()).isEqualTo(SandboxNativeExecutionRepository.State.RETURNED);
        verify(facade,times(1)).captureAndWait(any(),any());verify(repository,times(1)).returned(any(),any());
    }
    @Test void anExceptionAfterNativeDispatchRemainsUnknownAndNeverGetsAnotherExecution() {
        when(facade.captureAndWait(any(),any())).thenThrow(new IllegalStateException("controlled lost result"));
        assertThat(service.dispatch(original,() -> command(10)).state()).isEqualTo(SandboxNativeExecutionRepository.State.UNKNOWN);
        assertThat(service.dispatch(original,() -> {throw new AssertionError("no source IO on UNKNOWN");}).state()).isEqualTo(SandboxNativeExecutionRepository.State.UNKNOWN);
        verify(facade,times(1)).captureAndWait(any(),any());verify(repository,never()).knownFailure(any(),any());
    }
    @Test void wrongScopeOrSourceIsAKnownRejectionBeforeAnySandboxIo() {
        assertThat(service.dispatch(original,() -> command(20)).state()).isEqualTo(SandboxNativeExecutionRepository.State.KNOWN_FAILED);
        verify(facade,never()).captureAndWait(any(),any());verify(repository,never()).claim(any(),any());
    }
    @Test void confirmedOriginalReadFactsCanBeRecordedDuringLookupWithoutAnyExecutionOrBodyPreparation() {
        var uncertain=new SandboxNativeExecutionRepository.Fact(300L,call,original.producerToken(),SandboxNativeExecutionRepository.State.UNKNOWN,HASH,null,null,null,"SANDBOX_NATIVE_RESPONSE_LOST");
        stored.set(uncertain);when(repository.findKnownResult(uncertain)).thenReturn(Optional.of(raw()));
        assertThat(service.lookup(original).state()).isEqualTo(SandboxNativeExecutionRepository.State.RETURNED);
        verify(repository,times(1)).returned(any(),any());verify(facade,never()).captureAndWait(any(),any());
    }

}
