package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceContext;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowDefinitionIndex;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowToolInvocationPort;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolPort;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/** Shared invocation lifecycle. Actual owner bindings supply scoped sources, native operations and fenced File acceptance. */
public final class FileParseRemoteToolInvocation implements FileParseFlowToolInvocationPort {
    @FunctionalInterface
    public interface BindingResolver {
        Binding resolve(FileParseFlowRuntimeRecords.FlowRunSnapshot run, FileParseFlowRuntimeRecords.NodeSnapshot node,
                FileParseRemoteTool tool, FileParseToolInput declared, AsyncJob actualJob);
    }

    public record Binding(FileParseFlowToolTargetBinding target, FileParseResourcePolicy resource, Duration timeout,
            Consumer<FileParseFlowNodeLease> current,
            BiFunction<FileParseFlowNodeLease, NativeCallPlan, NativeCallOperation> operation,
            BiFunction<FileParseFlowNodeLease, FileParseToolCompletion, FileParseToolResult> accept) {
        public Binding {
            Objects.requireNonNull(target); Objects.requireNonNull(resource); Objects.requireNonNull(timeout);
            Objects.requireNonNull(current); Objects.requireNonNull(operation); Objects.requireNonNull(accept);
            if (target.kind() != FileParseFlowToolTargetBinding.Kind.REMOTE_TOOL || timeout.getNano() != 0
                    || timeout.toSeconds() < 1 || timeout.toSeconds() > 300) throw invalid();
        }
    }

    private final BindingResolver bindings;
    private final FileParseFlowPlanResolver plans;
    private final FileParseFlowNativeCallService calls;
    private final FileParseRemoteToolCompletionService completions;
    private final FileParseResourceAdmission resources;
    private final FileParseResourcePolicy cpu;
    private final FileParseResourceCalls runner;

    public FileParseRemoteToolInvocation(BindingResolver bindings, FileParseFlowPlanResolver plans, FileParseFlowNativeCallService calls,
            FileParseRemoteToolCompletionService completions, FileParseResourceAdmission resources, FileParseResourcePolicy cpu, FileParseResourceCalls runner) {
        this.bindings = Objects.requireNonNull(bindings); this.plans = Objects.requireNonNull(plans); this.calls = Objects.requireNonNull(calls);
        this.completions = Objects.requireNonNull(completions); this.resources = Objects.requireNonNull(resources);
        this.cpu = Objects.requireNonNull(cpu); this.runner = Objects.requireNonNull(runner);
    }

    private Binding binding(FileParseFlowRuntimeRecords.FlowRunSnapshot run, FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool selected, FileParseToolInput input, AsyncJob job) {
        require(selected instanceof FileParseRemoteTool && input.artifacts().isEmpty()
                && selected.descriptor().effectClass() == FileParseToolDescriptor.EffectClass.EXTERNAL_CALL
                && selected.descriptor().portGrants().contains(FileParseToolDescriptor.PortGrant.REMOTE_TOOL));
        var resolved = Objects.requireNonNull(bindings.resolve(run, node, (FileParseRemoteTool) selected, input, job));
        var plan = plans.resolve(run).plan(); var definition = FileParseFlowDefinitionIndex.of(plan.definition().body()).get(node.nodePath());
        require(plan.digest().equals(run.planDigest()) && plan.stageCode() == run.owner().toolStage() && definition instanceof FileParseFlowNodeDefinition.Tool);
        var call = (FileParseFlowNodeDefinition.Tool) definition; var target = resolved.target();
        require(target.equals(plan.targetBindings().get(call.id())) && target.consumerAppId().equals(run.owner().scope().sourceAppId())
                && target.toolCode().equals(selected.descriptor().code()) && target.toolVersion().equals(selected.descriptor().version())
                && call.tool().code().equals(target.toolCode()) && call.tool().version().equals(target.toolVersion())
                && digest(call.parameters()).equals(digest(input.parameters())) && target.parametersDigest().equals(digest(input.parameters())));
        return resolved;
    }

    @Override
    public Instant deadline(FileParseFlowRuntimeRecords.FlowRunSnapshot run, FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool tool, FileParseToolInput input, AsyncJob job, Instant startedAt, Instant latest) {
        var maximum = startedAt.plus(binding(run, node, tool, input, job).timeout());
        return maximum.isBefore(latest) ? maximum : latest;
    }

    @Override
    public Prepared prepare(FileParseFlowRuntimeRecords.FlowRunSnapshot run, FileParseFlowRuntimeRecords.NodeSnapshot node,
            FileParseTool selected, FileParseToolInput input, AsyncJob job, Instant deadline) {
        require(!deadline.isAfter(run.deadline())); var binding = binding(run, node, selected, input, job);
        var tool = (FileParseRemoteTool) selected;
        var context = FileParseResourceContext.forFlow(run, node, job, "remote:node:" + node.id() + ":attempt:" + (node.currentAttempt() + 1));
        var local = Objects.requireNonNull(resources.tryAcquire(context.withCallIdentity(context.callIdentity() + ":cpu"), cpu, deadline));
        final FileParseResourcePermit vendor;
        try { vendor = Objects.requireNonNull(resources.tryAcquire(context, binding.resource(), deadline)); }
        catch (RuntimeException unavailable) { release(local, true); throw unavailable; }
        return new Prepared() {
            private final AtomicBoolean closed = new AtomicBoolean();
            private final AtomicBoolean physicalDone = new AtomicBoolean(true);
            private final AtomicBoolean known = new AtomicBoolean(true);
            private boolean executed;

            public FileParseToolInput input() { return input; }

            public FileParseToolResult execute(FileParseFlowNodeLease lease) {
                require(!executed && !closed.get() && lease.node().run().scope().equals(run.owner().scope()) && lease.node().run().runId().equals(run.id())
                        && lease.node().nodeId().equals(node.id()) && lease.authority().childJobId().equals(job.jobId())
                        && lease.authority().childJobAttempt() == job.attempts() && lease.authority().leaseUntil().equals(deadline)
                        && lease.authority().inputDigest().equals(digest(input)));
                executed = true; binding.current().accept(lease);
                FileParseRemoteToolPort port = (received, declared) -> {
                    require(received == tool && declared == input); binding.current().accept(lease);
                    var plan = new NativeCallPlan(tool.producer().nativeKind(), binding.target().targetCode(), binding.target().targetVersion(),
                            binding.target().bindingDigest(), lease.authority().inputDigest(), "remote-tool", 1, deadline);
                    var delegate = Objects.requireNonNull(binding.operation().apply(lease, plan));
                    require(delegate.nativeKind().equals(plan.nativeKind()) && delegate.requiredGrant() == FileParseToolDescriptor.PortGrant.REMOTE_TOOL);
                    var operation = new NativeCallOperation() {
                        public String nativeKind() { return delegate.nativeKind(); }
                        public FileParseToolDescriptor.PortGrant requiredGrant() { return delegate.requiredGrant(); }
                        public Preparation prepare(String identity, NativeCallPlan original) {
                            var prepared = delegate.prepare(identity, original);
                            if (prepared.dispatchGranted()) resources.markNativeDispatched(vendor, prepared.reference());
                            return prepared;
                        }
                        public void verify(FileParseFlowRuntimeRecords.NativeReference reference, String identity, NativeCallPlan original) { delegate.verify(reference, identity, original); }
                        private NativeCallOutcome confirmed(NativeCallPlan original, NativeCallOutcome outcome) {
                            if (!(outcome instanceof NativeCallOutcome.Unknown)) resources.confirmOwnedNativeOutcome(context.tenantId(), context.sourceAppId(),
                                    context.ownerType(), context.ownerId(), original, outcome);
                            return outcome;
                        }
                        public NativeCallOutcome dispatch(FileParseFlowRuntimeRecords.NativeReference reference, NativeCallPlan original) {
                            return confirmed(original, delegate.dispatch(reference, original));
                        }
                        public NativeCallOutcome lookup(FileParseFlowRuntimeRecords.NativeReference reference, NativeCallPlan original) {
                            return confirmed(original, delegate.lookup(reference, original));
                        }
                    };
                    known.set(false);
                    var outcome = calls.execute(lease, plan, operation, (originalDeadline, dispatch) -> {
                        physicalDone.set(false);
                        return runner.executeAdmitted(originalDeadline, () -> {
                            try { return dispatch.get(); }
                            finally { physicalDone.set(true); if (closed.get()) release(local, true); }
                        });
                    });
                    known.set(!(outcome instanceof NativeCallOutcome.Unknown));
                    if (outcome instanceof NativeCallOutcome.Unknown pending) return unknown(pending.safeCode());
                    if (outcome instanceof NativeCallOutcome.KnownFailure failure) return new FileParseToolResult(null, List.of(), List.of(), failure.failure());
                    var completion = JsonContractSupport.readContract(((NativeCallOutcome.KnownReturned) outcome).value(), FileParseToolCompletion.class);
                    var identity = completion.identity(); var original = identity.nativeReference(); var reference = outcome.reference();
                    require(identity.owner().equals(run.owner()) && identity.flowRunId().equals(run.id()) && identity.nodeId().equals(node.id())
                            && identity.toolCode().equals(tool.descriptor().code()) && identity.toolVersion().equals(tool.descriptor().version())
                            && identity.inputDigest().equals(lease.authority().inputDigest()) && original.kind().equals(reference.kind()) && original.id().equals(reference.id())
                            && original.slot().equals(reference.slot()) && original.targetBindingDigest().equals(reference.targetBindingDigest()));
                    var confirmed = completions.accept(new VerifiedRemoteExecution(tool.producer(), run.owner().scope(), reference.id(), digest(completion)), completion);
                    if (confirmed instanceof NativeCallOutcome.Unknown pending) { known.set(false); return unknown(pending.safeCode()); }
                    require(confirmed instanceof NativeCallOutcome.KnownReturned);
                    binding.current().accept(lease);
                    var result = Objects.requireNonNull(binding.accept().apply(lease, completion));
                    binding.current().accept(lease); return result;
                };
                return tool.execute(input, new FileParseToolExecutionContext.Native(Map.of(FileParseRemoteToolPort.class, port), () -> binding.current().accept(lease)));
            }

            public boolean completedForAdmission() { return known.get() && physicalDone.get(); }
            public void close() {
                if (!closed.compareAndSet(false, true)) return;
                try { release(vendor, known.get()); } finally { release(local, physicalDone.get()); }
            }
        };
    }

    private void release(FileParseResourcePermit permit, boolean completed) {
        try { resources.release(permit, completed); } catch (RuntimeException unavailable) { /* Fixed lease expiry still applies. */ }
    }
    private static FileParseToolResult unknown(String code) {
        return new FileParseToolResult(null, List.of(), List.of(), new FileParseToolResult.Failure(FileParseToolResult.FailureKind.UNKNOWN, code, Set.of(), List.of()));
    }
    private static String digest(Object value) { return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value)); }
    private static void require(boolean valid) { if (!valid) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FLOW_REMOTE_TOOL_BINDING_INVALID"); }
}
