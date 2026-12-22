package io.saasforge.managedfunction.application;

import io.saasforge.asynctask.core.AsyncJobWritebackContext;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;
import io.saasforge.asynctask.port.AsyncJobWritebackTokenService;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.managedfunction.adapter.envelope.ManagedFunctionEnvelopeCodec;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.port.ManagedFunctionNativeInvocationRepository;
import java.net.URI;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;

/** Records actual native outcomes before returning to a caller. Cancellation never grants another dispatch. */
public final class ManagedFunctionNativeInvocationService {
    private final ManagedFunctionNativeInvocationRepository repository;
    private final ManagedFunctionService functions;
    private final AsyncJobWritebackTokenService tokens;
    private final String keyId;
    private final Clock clock;
    public ManagedFunctionNativeInvocationService(ManagedFunctionNativeInvocationRepository repository,ManagedFunctionService functions,
            AsyncJobWritebackTokenService tokens,String keyId,Clock clock) {
        this.repository=Objects.requireNonNull(repository); this.functions=Objects.requireNonNull(functions);
        this.tokens=tokens; this.keyId=keyId; this.clock=Objects.requireNonNull(clock);
    }
    public ManagedFunctionEnvelopeCodec.Writeback writeback(ManagedFunctionNativeInvocationRepository.Fact original,URI callback) {
        var call=original.call();
        if(tokens==null || keyId==null || callback==null || !callback.isAbsolute() || callback.getHost()==null || callback.getUserInfo()!=null
                || callback.getQuery()!=null || callback.getFragment()!=null || !("https".equalsIgnoreCase(callback.getScheme())
                || "http".equalsIgnoreCase(callback.getScheme()) && Set.of("localhost","127.0.0.1","[::1]").contains(callback.getHost())))
            throw new IllegalStateException("FUNCTION_NATIVE_CALLBACK_UNAVAILABLE");
        var stored=required(original);
        if(stored.state()!=ManagedFunctionNativeInvocationRepository.State.RESERVED || !call.deadline().isAfter(clock.instant()))
            throw new IllegalStateException("FUNCTION_NATIVE_CALLBACK_NOT_CURRENT");
        String token=tokens.issue(new AsyncJobWritebackContext(call.tenantId(),call.sourceAppId(),call.jobId(),call.jobAttempt(),call.callIdentity(),
                Set.of(AsyncJobWritebackOperation.NATIVE_RESULT),clock.instant(),call.deadline(),keyId));
        return new ManagedFunctionEnvelopeCodec.Writeback(callback.toString(),token,call.deadline());
    }
    public ManagedFunctionNativeInvocationRepository.Fact dispatch(ManagedFunctionNativeInvocationRepository.Fact original,
            Supplier<Map<String,Object>> payload,ManagedFunctionEnvelopeCodec.Writeback writeback) {
        if(TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("FUNCTION_NATIVE_IO_IN_TRANSACTION");
        if(!repository.claim(original)) return required(original);
        Map<String,Object> input;
        try {
            input=Objects.requireNonNull(payload.get());
            if(original.call().target().invocationMode()==InvocationMode.ASYNC) requireWriteback(original,writeback);
        } catch(RuntimeException rejected) {
            repository.knownFailure(original,"FUNCTION_NATIVE_PRE_DISPATCH_REJECTED",false); return required(original);
        }
        var call=original.call();
        var command=new ManagedFunctionInvokeCommand(call.functionCode(),call.target().invocationMode(),input,call.callIdentity(),
                call.jobId().toString(),call.tenantId().toString(),call.sourceAppId().toString(),null);
        try {
            var result=functions.invokeNative(command,original,writeback);
            switch(result.certainty()) {
                case RETURNED -> repository.returned(original,JsonContractSupport.strictMapper().valueToTree(result.result().output()),result.result().runtimeRequestId());
                case ACCEPTED -> { /* Remains dispatched; only a protected original callback can resolve it. */ }
                case REJECTED_BEFORE_EXECUTION -> repository.knownFailure(original,safe(result.result().error().code()),false);
                case UNKNOWN -> repository.unknown(original,"FUNCTION_NATIVE_OUTCOME_UNCONFIRMED");
            }
        } catch(RuntimeException uncertain) {
            repository.unknown(original,"FUNCTION_NATIVE_OUTCOME_UNCONFIRMED");
        }
        return required(original);
    }
    /** Context must come from the authenticated dedicated-token chain; verify against the actual immutable source, not current Job state. */
    public ManagedFunctionNativeInvocationRepository.Fact complete(AsyncJobWritebackContext context,Long nativeId,JsonNode output) {
        Objects.requireNonNull(context); Objects.requireNonNull(output);
        var fact=repository.find(context.tenantId(),context.sourceAppId(),nativeId)
                .orElseThrow(() -> new IllegalArgumentException("FUNCTION_NATIVE_CALLBACK_MISMATCH"));
        var call=fact.call();
        if(!context.allowedOperations().equals(Set.of(AsyncJobWritebackOperation.NATIVE_RESULT)) || !context.jobId().equals(call.jobId())
                || context.attempt()!=call.jobAttempt() || !context.invocationCode().equals(call.callIdentity())
                || context.issuedAt().isBefore(call.issuedAt().truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
                || context.expiresAt().getEpochSecond()!=call.deadline().getEpochSecond())
            throw new IllegalArgumentException("FUNCTION_NATIVE_CALLBACK_MISMATCH");
        repository.returned(fact,output,"callback:"+call.callIdentity());
        return required(fact);
    }
    private void requireWriteback(ManagedFunctionNativeInvocationRepository.Fact original,ManagedFunctionEnvelopeCodec.Writeback writeback) {
        if(writeback==null || tokens==null) throw new IllegalArgumentException("FUNCTION_NATIVE_CALLBACK_REQUIRED");
        var context=tokens.verify(writeback.token(),clock.instant()); var call=original.call();
        if(!context.jobId().equals(call.jobId()) || context.attempt()!=call.jobAttempt() || !context.tenantId().equals(call.tenantId())
                || !context.sourceAppId().equals(call.sourceAppId()) || !context.invocationCode().equals(call.callIdentity())
                || !context.allowedOperations().equals(Set.of(AsyncJobWritebackOperation.NATIVE_RESULT))
                || context.expiresAt().getEpochSecond()!=call.deadline().getEpochSecond()) throw new IllegalArgumentException("FUNCTION_NATIVE_CALLBACK_MISMATCH");
    }
    private ManagedFunctionNativeInvocationRepository.Fact required(ManagedFunctionNativeInvocationRepository.Fact original) {
        var call=original.call(); var current=repository.find(call.tenantId(),call.sourceAppId(),original.id()).orElseThrow();
        if(!current.call().digest().equals(call.digest()) || !current.producerToken().equals(original.producerToken())) throw new IllegalStateException("FUNCTION_NATIVE_ORIGIN_DRIFT");
        return current;
    }
    private static String safe(String code) { return code!=null && code.matches("[A-Z][A-Z0-9_]{0,127}") ? code : "FUNCTION_NATIVE_KNOWN_FAILURE"; }
}
