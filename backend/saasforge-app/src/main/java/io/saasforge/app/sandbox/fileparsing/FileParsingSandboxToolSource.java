package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

/** Actual protected Sandbox source only; reads never renew caller authority or dispatch a process. */
public final class FileParsingSandboxToolSource implements FileParseRemoteToolSourcePort.ProducerSource {
    public static final String KIND = "SANDBOX_EXECUTION";
    private final SandboxNativeExecutionRepository repository;
    private final FileParseToolEnvelopeCodec codec;

    public FileParsingSandboxToolSource(SandboxNativeExecutionRepository repository, FileParseToolEnvelopeCodec codec) {
        this.repository = Objects.requireNonNull(repository);
        this.codec = Objects.requireNonNull(codec);
    }

    @Override
    public VerifiedRemoteExecution.Producer producer() {
        return VerifiedRemoteExecution.Producer.SANDBOX;
    }

    @Override
    public Optional<Stored> find(VerifiedRemoteExecution execution) {
        if (execution.producer() != producer()) {
            return Optional.empty();
        }
        var scope = new SandboxRuntimeScope(execution.scope().tenantId(), execution.scope().sourceAppId());
        return repository.find(scope, execution.nativeId())
                .filter(fact -> fact.state() != SandboxNativeExecutionRepository.State.KNOWN_FAILED)
                .map(fact -> stored(fact, knownRaw(fact), codec));
    }

    public SandboxNativeExecutionResult knownRaw(SandboxNativeExecutionRepository.Fact fact) {
        return fact.state() == SandboxNativeExecutionRepository.State.RETURNED
                ? Objects.requireNonNull(fact.result()) : repository.findKnownResult(fact).orElse(null);
    }

    public static FileParseRemoteToolSourceSnapshot snapshot(SandboxNativeExecutionRepository.Fact fact) {
        var call = fact.call();
        var source = JsonContractSupport.readContract(call.sourceSnapshot(), FileParseRemoteToolSourceSnapshot.class);
        var coordinates = source.coordinates();
        var plan = source.plan();
        if (!KIND.equals(plan.nativeKind()) || !coordinates.owner().scope().tenantId().equals(call.scope().tenantId())
                || !coordinates.owner().scope().sourceAppId().equals(call.scope().sourceAppId())
                || !coordinates.jobId().equals(call.jobId()) || coordinates.jobAttempt() != call.jobAttempt()
                || !plan.inputDigest().equals(call.inputDigest()) || !plan.targetBindingDigest().equals(call.targetBindingDigest())
                || !plan.targetCode().equals(call.targetCode()) || !plan.targetVersion().equals(call.targetVersion())
                || !plan.deadline().equals(call.deadline()) || !source.issuedAt().equals(call.issuedAt())) {
            throw new IllegalArgumentException("REMOTE_TOOL_NATIVE_SOURCE_DRIFT");
        }
        return source;
    }

    public static Stored stored(SandboxNativeExecutionRepository.Fact fact, SandboxNativeExecutionResult raw,
            FileParseToolEnvelopeCodec codec) {
        var source = snapshot(fact);
        var plan = source.plan();
        var reference = new NativeReference(KIND, fact.id(), NativeUse.DISPATCH, plan.slot(), plan.targetBindingDigest());
        var identity = source.identity(fact.call().callIdentity(), reference);
        if (raw == null) {
            return new Stored(identity, plan, source.reservations(),
                    new NativeCallOutcome.Unknown(reference, "SANDBOX_NATIVE_OUTCOME_UNCONFIRMED"), null);
        }
        if (raw.execution().status() != SandboxExecutionResult.Status.SUCCEEDED || raw.outputs().size() != 1
                || fact.call().target().outputPaths().size() != 1
                || !fact.call().target().outputPaths().contains(raw.outputs().getFirst().path().value())) {
            throw new IllegalArgumentException("REMOTE_TOOL_NATIVE_RESULT_INVALID");
        }
        String body;
        try {
            body = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw.outputs().getFirst().bytes())).toString();
        } catch (java.nio.charset.CharacterCodingException rejected) {
            throw new IllegalArgumentException("REMOTE_TOOL_NATIVE_RESULT_INVALID");
        }
        var completion = codec.readToolCompletion(body);
        return new Stored(identity, plan, source.reservations(),
                new NativeCallOutcome.KnownReturned(reference, JsonContractSupport.strictMapper().valueToTree(completion)), completion);
    }
}
