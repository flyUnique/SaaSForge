package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolInvocation;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceCalls;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePermit;
import io.saasforge.fileparsing.application.scheduling.FileParseResourcePolicy;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowNativeCallService;
import io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowToolTargetBinding;
import io.saasforge.fileparsing.core.toolflow.proof.AcceptedArtifactRef;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.FileParseRequestRepository;
import io.saasforge.fileparsing.port.FileParseResourceAdmission;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowNativeCallRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteTool;
import io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolSourcePort;
import io.saasforge.fileparsing.port.toolflow.NativeCallOperation;
import io.saasforge.security.ExecutionScope;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FileParseRemoteToolInvocationTest {
    private static final String HASH = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-10-31T10:00:00Z");
    private static final Instant END = NOW.plusSeconds(60);
    private static final tools.jackson.databind.ObjectMapper JSON = JsonContractSupport.strictMapper();

    @Test void productionOwnerBindingRejectsScopeAndTargetDriftBeforeNativeEffects() {
        try (var f = new Fixture()) {
            var requests=mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class);
            var profiles=mock(io.saasforge.fileparsing.port.FileParseProfileRepository.class);
            var stageOwners=mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionFlowOwners.class);
            var unitOwners=mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners.class);
            var targets=mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort.class, org.mockito.Mockito.CALLS_REAL_METHODS);
            var provider=mock(io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolExecutionProvider.class);
            when(provider.producer()).thenReturn(VerifiedRemoteExecution.Producer.MANAGED_FUNCTION);
            org.mockito.Mockito.clearInvocations(provider);
            var resolver=new io.saasforge.fileparsing.adapter.toolflow.remote.FileParseProductionRemoteBindings(requests,profiles,
                mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class),f.plans,targets,stageOwners,unitOwners,List.of(provider),
                mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort.class),mock(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolFiles.class),
                mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class),mock(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteArtifacts.class),new FileParsingProperties(),Clock.fixed(NOW,ZoneOffset.UTC));
            assertThatThrownBy(() -> resolver.resolve(f.run,f.node,f.tool,f.input,f.job)).isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(provider,f.nativeCalls);
        }
    }

    @Test void productionMetadataBindingUsesTheExactAppAndRejectsANewProviderPinBeforeClaim() {
        for(Long app:List.of(21L,22L)) try(var f=new Fixture(app)) {
            var requests=mock(io.saasforge.fileparsing.port.FileParseRequestRepository.class);
            var profiles=mock(io.saasforge.fileparsing.port.FileParseProfileRepository.class);
            var request=mock(io.saasforge.fileparsing.port.FileParseRequestSnapshot.class);
            when(request.requestId()).thenReturn(100L);when(request.tenantId()).thenReturn(7L);when(request.sourceAppId()).thenReturn(app);
            when(request.status()).thenReturn(io.saasforge.fileparsing.core.request.FileParseRequestStatus.PROCESSING);
            when(request.asyncJobId()).thenReturn(900L);when(request.profileVersionId()).thenReturn(600L);
            when(requests.findSnapshotById(7L,app,100L)).thenReturn(java.util.Optional.of(request));
            when(f.run.definition()).thenReturn(new FileParseFlowRuntimeRecords.DefinitionReference(FileParseFlowRuntimeRecords.DefinitionKind.PUBLISHED_PROFILE,600L,null,null));
            var profile=mock(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.class);
            when(profile.appId()).thenReturn(app);when(profile.profileVersionId()).thenReturn(600L);when(profile.profileCode()).thenReturn("fixture");when(profile.versionNo()).thenReturn(1);
            when(profile.status()).thenReturn(io.saasforge.fileparsing.core.profile.FileParseProfileVersion.Status.PUBLISHED);
            when(profile.inputPolicy()).thenReturn(new io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.InputPolicy(Set.of("application/json"),1048576,5,40000000));
            when(profiles.findVersionById(app,600L)).thenReturn(java.util.Optional.of(profile));
            var plan=f.plans.resolve(f.run).plan();
            when(plan.inputSchema()).thenReturn(new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(JSON.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}")));
            when(plan.limits()).thenReturn(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits.defaults());
            var targets=mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowTargetBindingPort.class, org.mockito.Mockito.CALLS_REAL_METHODS);
            when(targets.qualify(any(),eq(plan))).thenReturn(Map.of("remote",f.target));
            var provider=mock(io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolExecutionProvider.class);
            when(provider.producer()).thenReturn(VerifiedRemoteExecution.Producer.MANAGED_FUNCTION);
            when(provider.resolve(app,f.input.parameters(),f.tool)).thenReturn(new io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolExecutionProvider.Resolved(f.target,f.vendor,Duration.ofSeconds(60),ignored->{throw new AssertionError("metadata cannot prepare a native effect");}));
            var authority=mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort.class);
            var fileBytes=mock(io.saasforge.fileparsing.port.FileParseArtifactPort.class);
            var resolver=new io.saasforge.fileparsing.adapter.toolflow.remote.FileParseProductionRemoteBindings(requests,profiles,mock(io.saasforge.fileparsing.port.FileParseArtifactRepository.class),f.plans,targets,
                mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionFlowOwners.class),mock(io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowOwners.class),List.of(provider),authority,
                mock(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolFiles.class),fileBytes,mock(io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteArtifacts.class),new FileParsingProperties(),Clock.fixed(NOW,ZoneOffset.UTC));
            assertThat(resolver.resolve(f.run,f.node,f.tool,f.input,f.job).target()).isEqualTo(f.target);
            var changed=new FileParseFlowToolTargetBinding(app,"remote.fixture","1",f.target.parametersDigest(),FileParseFlowToolTargetBinding.Kind.REMOTE_TOOL,"tool.fixture","registered-2",HASH,"b".repeat(64),f.target.implementation());
            when(provider.resolve(app,f.input.parameters(),f.tool)).thenReturn(new io.saasforge.fileparsing.port.toolflow.FileParseRemoteToolExecutionProvider.Resolved(changed,f.vendor,Duration.ofSeconds(60),ignored->{throw new AssertionError();}));
            assertThatThrownBy(()->resolver.resolve(f.run,f.node,f.tool,f.input,f.job)).isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(authority,fileBytes,f.nativeCalls);
        }
    }

    @Test void remoteProjectionReplaysOriginalCompletionAndRejectsForgedAcceptedBodyWithoutIO() {
        try(var f=new Fixture();var prepared=f.invocation().prepare(f.run,f.node,f.tool,f.input,f.job,END)) {
            var accepted=prepared.execute(f.lease);
            io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolProjection.verify(f.tool,f.input,f.completion,Map.of(),accepted);
            var forged=FileParseToolResult.success(JSON.readTree("{\"ok\":false}"));
            var before=f.dispatched.get();
            assertThatThrownBy(()->io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolProjection.verify(f.tool,f.input,f.completion,Map.of(),forged))
                .isInstanceOf(IllegalArgumentException.class);
            assertThat(f.dispatched).hasValue(before);
        }
    }

    @Test void fileCompletionRestoresTheOriginalPersistedAttemptExecutionInsteadOfBorrowingTheCurrentLease() {
        try(var f=new Fixture();var prepared=f.invocation().prepare(f.run,f.node,f.tool,f.input,f.job,END)) {
            prepared.execute(f.lease);var identity=f.completion.identity();
            var originals=mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowAttemptRepository.class);
            var original=mock(FileParseFlowRuntimeRecords.AttemptSnapshot.class);
            when(originals.find(f.lease.node().run(),identity.attemptId())).thenReturn(java.util.Optional.of(original));
            when(original.id()).thenReturn(identity.attemptId());when(original.scope()).thenReturn(identity.owner().scope());when(original.flowRunId()).thenReturn(identity.flowRunId());when(original.nodeId()).thenReturn(identity.nodeId());when(original.attemptNo()).thenReturn(identity.nodeAttempt());
            when(original.ownerKind()).thenReturn(identity.owner().kind());when(original.ownerId()).thenReturn(identity.owner().ownerId());when(original.ownerGeneration()).thenReturn(identity.ownerGeneration());when(original.flowGeneration()).thenReturn(identity.flowGeneration());
            when(original.parentJobId()).thenReturn(identity.parentJobId());when(original.jobId()).thenReturn(identity.jobId());when(original.jobAttempt()).thenReturn(identity.jobAttempt());when(original.stageReceiptId()).thenReturn(identity.stageReceiptId());
            when(original.rootSupervisionGeneration()).thenReturn(null);when(original.rootSupervisionAttempt()).thenReturn(null);when(original.executionWindowNo()).thenReturn(identity.executionWindowNo());
            when(original.inputDigest()).thenReturn(identity.inputDigest());when(original.toolDigest()).thenReturn(identity.toolDigest());when(original.startedAt()).thenReturn(NOW);when(original.leaseUntil()).thenReturn(END);
            when(original.executionRef()).thenReturn("persisted-original:202");
            var context=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowPublicationContext(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L,10L,100L),500L,0,"current-execution");
            var authority=mock(io.saasforge.fileparsing.port.toolflow.FileParseFlowArtifactAuthorityPort.class);when(authority.requireCurrent(f.lease)).thenReturn(context);
            when(authority.transact(eq(f.lease),any())).thenAnswer(call->call.getArgument(1,java.util.function.Function.class).apply(context));
            var files=mock(io.saasforge.file.application.InternalArtifactApplicationService.class);var certificate=mock(io.saasforge.file.application.VerifiedInternalArtifactUpload.class);
            var binding=new io.saasforge.file.application.ExpectedFileBinding("FILE_PARSE_REQUEST","100","EVIDENCE");
            when(files.verifyUploadForExecution(any(),eq(binding),eq("persisted-original:202"))).thenReturn(certificate);
            var output=new io.saasforge.fileparsing.core.stage.CompletedArtifactRef("reserved-file","EVIDENCE","application/json",2L,HASH);
            when(files.finalizeVerifiedUpload(certificate)).thenReturn(new io.saasforge.file.application.InternalFileDescriptor("reserved-file","internal-file.json","application/json",2L,HASH));
            var bridge=new io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolFiles(files,authority,Clock.fixed(END.plusSeconds(60),ZoneOffset.UTC),originals);
            assertThat(bridge.complete(f.lease,identity,output).fileCode()).isEqualTo("reserved-file");
            verify(files).verifyUploadForExecution(new io.saasforge.file.application.FinalizeInternalArtifactCommand(7L,10L,"reserved-file","application/json",2L,HASH,
                    "job:901:attempt:1"),binding,"persisted-original:202");
            org.mockito.Mockito.clearInvocations(files);when(original.inputDigest()).thenReturn("b".repeat(64));
            assertThatThrownBy(()->bridge.complete(f.lease,identity,output)).isInstanceOf(IllegalArgumentException.class);verifyNoInteractions(files);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final FileParseResourceAdmission resources = mock(FileParseResourceAdmission.class);
        final FileParseFlowNativeCallRepository nativeCalls = mock(FileParseFlowNativeCallRepository.class);
        final FileParseFlowPlanResolver plans = mock(FileParseFlowPlanResolver.class);
        final FileParseFlowRuntimeRecords.FlowRunSnapshot run = mock(FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        final FileParseFlowRuntimeRecords.NodeSnapshot node = mock(FileParseFlowRuntimeRecords.NodeSnapshot.class);
        final AsyncJob job = mock(AsyncJob.class);
        final FileParseToolInput input = new FileParseToolInput(Map.of("businessId", 42), Map.of(), List.of());
        final AtomicInteger dispatched = new AtomicInteger();
        final AtomicInteger accepted = new AtomicInteger();
        final AtomicBoolean active = new AtomicBoolean(true);
        final AtomicBoolean unknown = new AtomicBoolean();
        final FileParseResourcePolicy cpu = policy("cpu");
        final FileParseResourcePolicy vendor = policy("vendor");
        final FileParseResourceCalls runner = new FileParseResourceCalls(resources, mock(FileParseRequestRepository.class),
                new FileParsingProperties(), Clock.fixed(NOW, ZoneOffset.UTC), List.of());
        final FileParseResourcePermit cpuPermit = new FileParseResourcePermit(1L, 1L, null, "cpu-token", END, END);
        final FileParseResourcePermit vendorPermit = new FileParseResourcePermit(2L, 2L, null, "vendor-token", END, END);
        final FileParseFlowToolTargetBinding target;
        final FileParseRemoteTool tool;
        final FileParseFlowNodeLease lease;
        FileParseToolCompletion completion;
        NativeCallPlan originalPlan;

        Fixture() { this(10L); }
        Fixture(Long appId) {
            var scope = new FileParseFlowScope(7L, appId);
            when(run.owner()).thenReturn(new FileParseFlowOwner.StageOwner(scope, 100L, FileParseStageCode.PREPROCESS));
            when(run.generation()).thenReturn(1L); when(run.executionWindowNo()).thenReturn(1); when(run.parentJobId()).thenReturn(900L); when(run.activeReceiptId()).thenReturn(500L);
            when(run.id()).thenReturn(200L); when(run.planDigest()).thenReturn(HASH); when(run.deadline()).thenReturn(END);
            when(node.id()).thenReturn(201L); when(node.scope()).thenReturn(scope); when(node.flowRunId()).thenReturn(200L);
            when(node.nodePath()).thenReturn("body"); when(node.currentJobId()).thenReturn(901L);
            when(job.jobId()).thenReturn(901L); when(job.tenantId()).thenReturn(7L); when(job.sourceAppId()).thenReturn(appId);
            when(job.status()).thenReturn(AsyncJobStatus.RUNNING); when(job.executionScope()).thenReturn(ExecutionScope.APP); when(job.attempts()).thenReturn(1);
            var schema = JSON.readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":true}");
            var descriptor = new FileParseToolDescriptor("remote.fixture", "1", HASH, Set.of(FileParseStageCode.PREPROCESS),
                    Set.of(FileParseExecutionTarget.IN_PROCESS), schema, schema, schema, FileParseToolDescriptor.EffectClass.EXTERNAL_CALL,
                    FileParseToolDescriptor.ResourceLimits.defaults(), Set.of(), FileParseToolDescriptor.ReplayContract.NATIVE_FACT_VERIFY, Set.of(), Set.of(),
                    "remote-fixture/v1", new FileParseToolDescriptor.RetryContract(Set.of(), 1, true, true), Set.of(FileParseToolDescriptor.PortGrant.REMOTE_TOOL));
            tool = new FileParseRemoteTool() {
                public FileParseToolDescriptor descriptor() { return descriptor; }
                public VerifiedRemoteExecution.Producer producer() { return VerifiedRemoteExecution.Producer.MANAGED_FUNCTION; }
                public FileParseToolResult project(FileParseToolInput declared, FileParseToolCompletion returned, Map<String, AcceptedArtifactRef> files) {
                    return FileParseToolResult.success(returned.result().value());
                }
            };
            target = new FileParseFlowToolTargetBinding(appId, "remote.fixture", "1", CanonicalJson.sha256Hex(JSON.valueToTree(Map.of())),
                    FileParseFlowToolTargetBinding.Kind.REMOTE_TOOL, "tool.fixture", "registered-1", HASH, HASH,
                    new ExpressionImplementationManifest(Map.of("remote", "sha256:" + HASH), Map.of(), Map.of()));
            var plan = mock(FileParseFlowPlan.class); when(plan.digest()).thenReturn(HASH); when(plan.stageCode()).thenReturn(FileParseStageCode.PREPROCESS);
            when(plan.definition()).thenReturn(FileParseFlowDefinition.parse("""
                    {"schemaVersion":"file-parse-tool-flow/v1","body":{"type":"TOOL","id":"remote","tool":{"code":"remote.fixture","version":"1"},"inputs":{},"parameters":{},"retry":{"maxAttempts":1}}}
                    """));
            when(plan.targetBindings()).thenReturn(Map.of("remote", target));
            when(plans.resolve(run)).thenReturn(new FileParseFlowPlanResolver.Resolved(plan, false, false));
            when(resources.tryAcquire(any(), eq(cpu), eq(END))).thenReturn(cpuPermit);
            when(resources.tryAcquire(any(), eq(vendor), eq(END))).thenReturn(vendorPermit);
            var authority = new FlowExecutionAuthority(0, 1, 900L, 1, END, 901L, 1, null, null,
                    CanonicalJson.sha256Hex(JSON.valueToTree(input)), HASH, END);
            lease = new FileParseFlowNodeLease(new FlowNodeRef(new FileParseFlowRunRef(scope, 200L), 201L), 202L, 1, authority, "lease-token", "job:901:attempt:1");
            when(nativeCalls.reserve(any(), any(), any())).thenAnswer(call -> {
                var planArg = call.getArgument(1, NativeCallPlan.class); var operation = call.getArgument(2, NativeCallOperation.class);
                var prepared = operation.prepare("fixture:real-native-boundary", planArg);
                return new FileParseFlowNativeCallRepository.Reservation(prepared.reference(), planArg, "fixture:real-native-boundary", prepared.dispatchGranted());
            });
        }

        FileParseRemoteToolInvocation invocation() {
            return new FileParseRemoteToolInvocation((r, n, selected, declared, actualJob) -> binding(), plans,
                    new FileParseFlowNativeCallService(nativeCalls), new FileParseRemoteToolCompletionService(execution -> {
                        assertThat(execution.nativeId()).isEqualTo(300L);
                        return java.util.Optional.of(new FileParseRemoteToolSourcePort.Stored(completion.identity(), originalPlan, List.of(),
                                new NativeCallOutcome.KnownReturned(completion.identity().nativeReference(), JSON.valueToTree(completion)), completion));
                    }), resources, cpu, runner);
        }

        FileParseRemoteToolInvocation.Binding binding() {
            return new FileParseRemoteToolInvocation.Binding(target, vendor, Duration.ofSeconds(60), current -> {
                if (!active.get()) throw new IllegalStateException("stale owner");
            }, (current, plan) -> new NativeCallOperation() {
                final FileParseFlowRuntimeRecords.NativeReference reference = new FileParseFlowRuntimeRecords.NativeReference(
                        "MANAGED_FUNCTION_INVOCATION", 300L, FileParseFlowRuntimeRecords.NativeUse.DISPATCH, plan.slot(), HASH);
                public String nativeKind() { return "MANAGED_FUNCTION_INVOCATION"; }
                public FileParseToolDescriptor.PortGrant requiredGrant() { return FileParseToolDescriptor.PortGrant.REMOTE_TOOL; }
                public Preparation prepare(String identity, NativeCallPlan selected) {
                    originalPlan = selected;
                    var header = new FileParseToolInvocation.Identity(identity, run.owner(), 200L, 201L, 202L, 1, 0, 1, 900L, 901L, 1, 1,
                            500L, null, null, "remote.fixture", "1", HASH, lease.authority().inputDigest(), reference, NOW, END);
                    completion = new FileParseToolCompletion(FileParseToolInvocation.VERSION, header,
                            new FileParseToolCompletion.Result(JSON.readTree("{\"ok\":true}"), null), List.of());
                    return new Preparation(reference, true);
                }
                public void verify(FileParseFlowRuntimeRecords.NativeReference ref, String identity, NativeCallPlan selected) { }
                public NativeCallOutcome dispatch(FileParseFlowRuntimeRecords.NativeReference ref, NativeCallPlan selected) { dispatched.incrementAndGet(); return lookup(ref, selected); }
                public NativeCallOutcome lookup(FileParseFlowRuntimeRecords.NativeReference ref, NativeCallPlan selected) {
                    return unknown.get() ? new NativeCallOutcome.Unknown(ref, "NATIVE_PENDING") : new NativeCallOutcome.KnownReturned(ref, JSON.valueToTree(completion));
                }
            }, (current, returned) -> { accepted.incrementAndGet(); return tool.project(input, returned, Map.of()); });
        }

        public void close() { runner.close(); }
    }

    private static FileParseResourcePolicy policy(String code) {
        return new FileParseResourcePolicy(false, Set.of(), code, 2, 2, 100, Duration.ofMinutes(1), Duration.ofSeconds(1), 1);
    }

    @Test void nativeDispatchRequiresPreclaimCpuAndVendorAdmissionAndPreservesTheWireInputDigest() {
        try (var f = new Fixture(); var prepared = f.invocation().prepare(f.run, f.node, f.tool, f.input, f.job, END)) {
            assertThat(prepared.input()).isSameAs(f.input); assertThat(prepared.input().artifacts()).isEmpty();
            verifyNoInteractions(f.nativeCalls); assertThat(f.dispatched).hasValue(0);
            var result = prepared.execute(f.lease);
            assertThat(result.value().path("ok").booleanValue()).isTrue(); assertThat(f.dispatched).hasValue(1); assertThat(f.accepted).hasValue(1);
            verify(f.resources).markNativeDispatched(eq(f.vendorPermit), any());
            verify(f.resources, atLeastOnce()).confirmOwnedNativeOutcome(eq(7L), eq(10L), any(), eq(100L), any(), any());
        }
    }

    @Test void unavailableVendorQuotaCannotClaimOrDispatchAndReleasesTheUnusedCpuPermit() {
        try (var f = new Fixture()) {
            when(f.resources.tryAcquire(any(), eq(f.vendor), eq(END))).thenThrow(new FileParseResourceWait(NOW.plusSeconds(1)));
            assertThatThrownBy(() -> f.invocation().prepare(f.run, f.node, f.tool, f.input, f.job, END)).isInstanceOf(FileParseResourceWait.class);
            verify(f.resources).release(f.cpuPermit, true); verifyNoInteractions(f.nativeCalls); assertThat(f.dispatched).hasValue(0);
        }
    }

    @Test void unknownNativeEffectIsNotProjectedAndKeepsVendorOccupancy() {
        try (var f = new Fixture()) {
            f.unknown.set(true);
            try (var prepared = f.invocation().prepare(f.run, f.node, f.tool, f.input, f.job, END)) {
                assertThat(prepared.execute(f.lease).failure().kind()).isEqualTo(FileParseToolResult.FailureKind.UNKNOWN);
                assertThat(prepared.completedForAdmission()).isFalse();
            }
            assertThat(f.accepted).hasValue(0); verify(f.resources).release(f.vendorPermit, false);
        }
    }

    @Test void aLostCurrentOwnerAfterAdmissionCannotPrepareANativeEffect() {
        try (var f = new Fixture(); var prepared = f.invocation().prepare(f.run, f.node, f.tool, f.input, f.job, END)) {
            f.active.set(false);
            assertThatThrownBy(() -> prepared.execute(f.lease)).hasMessage("stale owner");
            verifyNoInteractions(f.nativeCalls); assertThat(f.dispatched).hasValue(0); assertThat(f.accepted).hasValue(0);
        }
    }
}
