package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.sandbox.application.execution.ExecuteSandboxProcessCommand;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionCall;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionService;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/** A per-attempt adapter to Sandbox's actual composite execution; no independent effect ledger. */
public final class FileParsingSandboxToolExecutor implements NativeCallOperation {
    private final FileParseFlowNodeLease lease;
    private final FileParseRemoteToolSourceSnapshot snapshot;
    private final SandboxNativeExecutionCall.Target target;
    private final AsyncJobRequester requester;
    private final SandboxNativeExecutionRepository repository;
    private final SandboxNativeExecutionService service;
    private final FileParseToolEnvelopeCodec codec;
    private final Runnable current;
    private final Function<FileParseToolInvocation.Identity, ExecuteSandboxProcessCommand> command;
    private final Function<FileParseRemoteToolSourceSnapshot, List<io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort.Reservation>> reservations;

    public FileParsingSandboxToolExecutor(FileParseFlowNodeLease lease, FileParseRemoteToolSourceSnapshot snapshot,
            SandboxNativeExecutionCall.Target target, AsyncJobRequester requester, SandboxNativeExecutionRepository repository,
            SandboxNativeExecutionService service, FileParseToolEnvelopeCodec codec, Runnable current,
            Function<FileParseToolInvocation.Identity, ExecuteSandboxProcessCommand> command) {
        this(lease, snapshot, target, requester, repository, service, codec, current, command, FileParseRemoteToolSourceSnapshot::reservations);
    }

    public FileParsingSandboxToolExecutor(FileParseFlowNodeLease lease, FileParseRemoteToolSourceSnapshot snapshot,
            SandboxNativeExecutionCall.Target target, AsyncJobRequester requester, SandboxNativeExecutionRepository repository,
            SandboxNativeExecutionService service, FileParseToolEnvelopeCodec codec, Runnable current,
            Function<FileParseToolInvocation.Identity, ExecuteSandboxProcessCommand> command,
            Function<FileParseRemoteToolSourceSnapshot, List<io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort.Reservation>> reservations) {
        this.reservations = Objects.requireNonNull(reservations);
        this.lease = Objects.requireNonNull(lease);
        this.snapshot = Objects.requireNonNull(snapshot);
        this.target = Objects.requireNonNull(target);
        this.requester = Objects.requireNonNull(requester);
        this.repository = Objects.requireNonNull(repository);
        this.service = Objects.requireNonNull(service);
        this.codec = Objects.requireNonNull(codec);
        this.current = Objects.requireNonNull(current);
        this.command = Objects.requireNonNull(command);
    }

    @Override
    public String nativeKind() {
        return FileParsingSandboxToolSource.KIND;
    }

    @Override
    public PortGrant requiredGrant() {
        return PortGrant.REMOTE_TOOL;
    }

    @Override
    public Preparation prepare(String identity, NativeCallPlan plan) {
        snapshot.requireLease(lease);
        require(snapshot.plan().equals(plan) && plan.nativeKind().equals(nativeKind())
                && plan.inputDigest().equals(lease.authority().inputDigest())
                && !plan.deadline().isAfter(lease.authority().leaseUntil()) && target.outputPaths().size() == 1);
        current.run();
        var original = snapshot.reserveOutputs(reservations);
        current.run();
        var scope = lease.node().run().scope();
        var saved = service.prepare(new SandboxNativeExecutionCall(new SandboxRuntimeScope(scope.tenantId(), scope.sourceAppId()),
                identity, lease.authority().childJobId(), lease.authority().childJobAttempt(), requester, lease.executionRef(),
                plan.targetCode(), plan.targetVersion(), plan.inputDigest(), plan.targetBindingDigest(), target,
                JsonContractSupport.strictMapper().valueToTree(original), snapshot.issuedAt(), plan.deadline()));
        var reference = new NativeReference(nativeKind(), saved.fact().id(), NativeUse.DISPATCH, plan.slot(), plan.targetBindingDigest());
        required(reference, plan);
        return new Preparation(reference, saved.firstPreparation());
    }

    @Override
    public void verify(NativeReference reference, String identity, NativeCallPlan plan) {
        require(required(reference, plan).call().callIdentity().equals(identity));
    }

    @Override
    public NativeCallOutcome dispatch(NativeReference reference, NativeCallPlan plan) {
        var fact = required(reference, plan);
        if (fact.state() != SandboxNativeExecutionRepository.State.RESERVED) {
            return outcome(fact, fact.result(), reference, codec);
        }
        require(reference.use() == NativeUse.DISPATCH && fact.call().jobId().equals(lease.authority().childJobId())
                && fact.call().jobAttempt() == lease.authority().childJobAttempt() && fact.call().executionReference().equals(lease.executionRef()));
        current.run();
        var returned = service.dispatch(fact, () -> {
            var body = command.apply(FileParsingSandboxToolSource.snapshot(fact).identity(fact.call().callIdentity(), reference));
            current.run();
            return body;
        });
        return outcome(returned, returned.result(), reference, codec);
    }

    @Override
    public NativeCallOutcome lookup(NativeReference reference, NativeCallPlan plan) {
        var fact = service.lookup(required(reference, plan));
        return outcome(fact, fact.result(), reference, codec);
    }

    private SandboxNativeExecutionRepository.Fact required(NativeReference reference, NativeCallPlan plan) {
        var scope = lease.node().run().scope();
        var fact = repository.find(new SandboxRuntimeScope(scope.tenantId(), scope.sourceAppId()), reference.id())
                .orElseThrow(() -> new IllegalArgumentException("REMOTE_TOOL_NATIVE_SOURCE_MISSING"));
        require(reference.kind().equals(nativeKind()) && reference.slot().equals(plan.slot())
                && reference.targetBindingDigest().equals(plan.targetBindingDigest())
                && fact.call().target().equals(target));
        FileParsingSandboxToolSource.snapshot(fact).requireReadableBy(snapshot, lease, plan);
        return fact;
    }

    public static NativeCallOutcome outcome(SandboxNativeExecutionRepository.Fact fact, SandboxNativeExecutionResult raw,
            NativeReference reference, FileParseToolEnvelopeCodec codec) {
        if (fact.state() == SandboxNativeExecutionRepository.State.KNOWN_FAILED) {
            return hardFailure(reference, fact.failureCode());
        }
        if (raw == null) {
            return new NativeCallOutcome.Unknown(reference, "SANDBOX_NATIVE_OUTCOME_UNCONFIRMED");
        }
        FileParsingSandboxToolSource.snapshot(fact);
        try {
            var stored = FileParsingSandboxToolSource.stored(fact, raw, codec);
            return io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolOutcomes.accept(
                    stored, VerifiedRemoteExecution.Producer.SANDBOX, reference);
        } catch (IllegalArgumentException invalidReturn) {
            return hardFailure(reference, "SANDBOX_TOOL_RESULT_INVALID");
        }
    }

    private static NativeCallOutcome hardFailure(NativeReference reference, String code) {
        return new NativeCallOutcome.KnownFailure(reference,
                new FileParseToolResult.Failure(FileParseToolResult.FailureKind.HARD, code, Set.of(), List.of()));
    }

    private static void require(boolean allowed) {
        if (!allowed) {
            throw new IllegalArgumentException("REMOTE_TOOL_NATIVE_SOURCE_DRIFT");
        }
    }
}
