package io.saasforge.sandbox.application.execution;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** One actual native capture, owned before caller-side Tool projection or File publication. */
public final class SandboxNativeExecutionService {
    private final SandboxNativeExecutionRepository repository;
    private final SandboxExecutionFacade facade;
    private final SandboxSystemActorPolicy policy;
    private final Clock clock;
    public SandboxNativeExecutionService(SandboxNativeExecutionRepository repository,SandboxExecutionFacade facade,SandboxSystemActorPolicy policy,Clock clock) {
        this.repository=Objects.requireNonNull(repository);this.facade=Objects.requireNonNull(facade);this.policy=Objects.requireNonNull(policy);this.clock=Objects.requireNonNull(clock);
    }
    public SandboxNativeExecutionRepository.Preparation prepare(SandboxNativeExecutionCall call) {
        Objects.requireNonNull(call);
        require(facade.supportsNativeSelection() && facade.supportsNativeLimits() && facade.supportsNativeCapture(),"SANDBOX_NATIVE_EXECUTOR_UNAVAILABLE");
        require(call.deadline().isAfter(clock.instant()),"SANDBOX_NATIVE_WINDOW_EXPIRED");
        var target=call.target();
        policy.validateBinding(new SandboxSystemActorPolicy.PreflightRequest(call.scope(),target.actorType(),target.templateCode(),target.templateVersion(),
                target.profileCode(),target.profileVersion(),target.providerRouteCode(),target.providerRouteVersion(),Duration.between(call.issuedAt(),call.deadline()),target.resourceScopes()));
        return repository.prepare(call);
    }
    public SandboxNativeExecutionRepository.Fact dispatch(SandboxNativeExecutionRepository.Fact original,Supplier<ExecuteSandboxProcessCommand> body) {
        if(TransactionSynchronizationManager.isActualTransactionActive())throw new IllegalStateException("SANDBOX_NATIVE_IO_IN_TRANSACTION");
        var current=lookup(original);if(current.state()!=SandboxNativeExecutionRepository.State.RESERVED)return current;
        ExecuteSandboxProcessCommand command;
        String digest;
        try {
            require(facade.supportsNativeSelection() && facade.supportsNativeLimits() && facade.supportsNativeCapture(),"SANDBOX_NATIVE_EXECUTOR_UNAVAILABLE");
            require(original.call().deadline().isAfter(clock.instant()),"SANDBOX_NATIVE_WINDOW_EXPIRED");
            command=Objects.requireNonNull(body.get());validate(original,command);
            var json=JsonContractSupport.strictMapper();digest=Sha256Digests.bytes(JsonContractSupport.canonicalJson(json.readTree(json.writeValueAsString(command))).getBytes(StandardCharsets.UTF_8));
        } catch(RuntimeException rejected) {
            repository.knownFailure(original,"SANDBOX_NATIVE_PRE_DISPATCH_REJECTED");return lookup(original);
        }
        if(!repository.claim(original,digest))return lookup(original);
        var call=original.call();var target=call.target();
        try {
            var raw=facade.captureAndWait(command,new SandboxExecutionLimits(call.deadline(),target.maximumInputBytes(),target.maximumResultBytes(),target.maximumResultBytes(),
                    new io.saasforge.sandbox.application.SandboxMetadataSelection(target.templateDigest(),target.profileDigest(),target.providerRouteDigest())));
            if(raw.execution().sideEffectMayHaveOccurred() || raw.execution().status()==SandboxExecutionResult.Status.UNKNOWN || raw.execution().status()==SandboxExecutionResult.Status.TIMED_OUT)
                repository.unknown(original,"SANDBOX_NATIVE_OUTCOME_UNCONFIRMED");
            else repository.returned(original,raw);
        } catch(RuntimeException uncertain) {
            repository.unknown(original,"SANDBOX_NATIVE_OUTCOME_UNCONFIRMED");
        }
        return lookup(original);
    }
    public SandboxNativeExecutionRepository.Fact lookup(SandboxNativeExecutionRepository.Fact original) {
        var current=repository.find(original.call().scope(),original.id()).orElseThrow(() -> new IllegalArgumentException("SANDBOX_NATIVE_SOURCE_MISSING"));
        require(current.call().digest().equals(original.call().digest()) && current.producerToken().equals(original.producerToken()),"SANDBOX_NATIVE_ORIGIN_DRIFT");
        if(current.state()==SandboxNativeExecutionRepository.State.DISPATCHED || current.state()==SandboxNativeExecutionRepository.State.UNKNOWN) {
            var known=repository.findKnownResult(current);
            if(known.isPresent()) {
                repository.returned(current,known.orElseThrow());
                var recorded=repository.find(original.call().scope(),original.id()).orElseThrow();
                require(recorded.call().digest().equals(original.call().digest()) && recorded.producerToken().equals(original.producerToken()),"SANDBOX_NATIVE_ORIGIN_DRIFT");
                return recorded;
            }
        }
        return current;
    }
    private void validate(SandboxNativeExecutionRepository.Fact original,ExecuteSandboxProcessCommand command) {
        var call=original.call();var target=call.target();String source=io.saasforge.sandbox.application.execution.SandboxNativeExecutionReferences.execution(original.id());
        require(command.authority() instanceof SandboxExecutionAuthority.System,"SANDBOX_NATIVE_ORIGIN_DRIFT");
        var authority=(SandboxExecutionAuthority.System)command.authority();
        require(authority.scope().equals(call.scope()) && authority.actorId()==null && authority.actorType().equals(target.actorType()) && authority.executionReference().equals(source)
                && command.idempotencyKey().equals(io.saasforge.sandbox.application.execution.SandboxNativeExecutionReferences.key(original.id())) && command.ownerType().equals(target.ownerType()) && command.ownerRef().equals(target.ownerRef())
                && command.templateCode().equals(target.templateCode()) && command.templateVersion()==target.templateVersion() && command.profileCode().equals(target.profileCode())
                && command.profileVersion()==target.profileVersion() && command.providerRouteCode().equals(target.providerRouteCode()) && command.providerRouteVersion()==target.providerRouteVersion()
                && Objects.equals(command.resourceScopes(),target.resourceScopes()) && command.outputPaths().equals(target.outputPaths())
                && command.waitTimeout().compareTo(Duration.between(call.issuedAt(),call.deadline()))<=0,"SANDBOX_NATIVE_SOURCE_OR_TARGET_DRIFT");
        String process=Sha256Digests.bytes(JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(command.process())).getBytes(StandardCharsets.UTF_8));
        require(process.equals(target.processDigest()),"SANDBOX_NATIVE_SOURCE_OR_TARGET_DRIFT");
        long bytes=0;for(var input:command.inlineInputArtifacts()) {
            bytes=Math.addExact(bytes,input.bytes().length);
            require(input.digest().equals(io.saasforge.sandbox.provider.SandboxContentDigests.sha256(input.bytes())),"SANDBOX_NATIVE_INPUT_DRIFT");
        }
        require(bytes<=target.maximumInputBytes(),"SANDBOX_NATIVE_INPUT_BUDGET_EXCEEDED");
        var binding=policy.requireBinding(command);
        require(binding.actor()!=null && "SYSTEM".equals(binding.actor().actorType()) && binding.actor().actorId()==null && source.equals(binding.actor().executionReference())
                && binding.providerRouteCode().equals(target.providerRouteCode()) && binding.providerRouteVersion()==target.providerRouteVersion(),"SANDBOX_NATIVE_POLICY_BINDING_DRIFT");
    }
    private static void require(boolean value,String code) {if(!value)throw new IllegalArgumentException(code);}
}
