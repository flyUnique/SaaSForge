package io.saasforge.app.sandbox.fileparsing;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseRemoteToolSourceSnapshot;
import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseToolEnvelopeCodec;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallOutcome;
import io.saasforge.fileparsing.core.toolflow.nativecall.NativeCallPlan;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.VerifiedRemoteExecution;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowNodeLease;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowExecutionAuthority;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowNodeRef;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeReference;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NativeUse;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.application.execution.SandboxExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionCall;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionResult;
import io.saasforge.sandbox.application.execution.SandboxNativeExecutionService;
import io.saasforge.sandbox.application.file.SandboxFileReadResult;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxNativeExecutionRepository;
import io.saasforge.sandbox.provider.SandboxContentDigests;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Controlled adapter sources; actual Sandbox producer/protected read proofs have PostgreSQL tests. */
class FileParsingSandboxToolExecutorTest {
    static final String HASH = "a".repeat(64);
    static final Instant NOW = Instant.parse("2026-10-31T10:00:00Z");
    final FileParseFlowScope scope = new FileParseFlowScope(7L, 10L);
    final SandboxRuntimeScope sandboxScope = new SandboxRuntimeScope(7L, 10L);
    final FileParseFlowOwner owner = new FileParseFlowOwner.StageOwner(scope, 100L, FileParseStageCode.EXTRACT);
    final NativeCallPlan plan = new NativeCallPlan("SANDBOX_EXECUTION", "runner", "1", HASH, HASH, "tool", 1, NOW.plusSeconds(30));
    final FileParseFlowNodeLease lease = new FileParseFlowNodeLease(new FlowNodeRef(new FileParseFlowRunRef(scope, 200L), 201L), 202L, 1,
            new FlowExecutionAuthority(0, 1, 900L, 1, NOW.plusSeconds(30), 901L, 1, null, null, HASH, HASH, NOW.plusSeconds(30)), "lease", "actual-job:901:1");
    final FileParseRemoteToolSourceSnapshot snapshot = new FileParseRemoteToolSourceSnapshot(
            new FileParseRemoteToolSourceSnapshot.Coordinates(owner, 200L, 201L, 202L, 1, 0, 1, 900L, 901L, 1, 1, 500L, null, null, "remote.fixture", "1", HASH), plan, List.of(), NOW);
    final NativeReference reference = new NativeReference("SANDBOX_EXECUTION", 300L, NativeUse.DISPATCH, "tool:1", HASH);
    final SandboxNativeExecutionCall.Target target = new SandboxNativeExecutionCall.Target("FILE_PARSE_TOOL", "actual-owner", "FILE_PARSE_TOOL", "python", 1, "small", 1, "route", 1,
            new SandboxResourceScopes(MetadataScope.APP, MetadataScope.APP, MetadataScope.APP), "sha256:" + HASH, "sha256:" + HASH, "sha256:" + HASH, HASH, Set.of("result.json"), 1024, 1024);
    final SandboxNativeExecutionCall call = new SandboxNativeExecutionCall(sandboxScope, "native:original", 901L, 1, AsyncJobRequester.system(), lease.executionRef(), "runner", "1", HASH, HASH,
            target, JsonContractSupport.strictMapper().valueToTree(snapshot), NOW, plan.deadline());
    final SandboxNativeExecutionRepository repository = mock(SandboxNativeExecutionRepository.class);
    final SandboxNativeExecutionService service = mock(SandboxNativeExecutionService.class);
    final FileParseToolEnvelopeCodec codec = new FileParseToolEnvelopeCodec(JsonContractSupport.strictMapper());
    final FileParseToolCompletion completion = new FileParseToolCompletion("file-parse-tool/v1", snapshot.identity("native:original", reference),
            new FileParseToolCompletion.Result(JsonContractSupport.strictMapper().readTree("{\"actual\":true}"), null), List.of());
    SandboxNativeExecutionResult raw(String body) {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return new SandboxNativeExecutionResult(new SandboxExecutionResult(SandboxExecutionResult.Status.SUCCEEDED, 400L, 401L, 402L, 0, Map.of(), List.of(), Map.of(), null, false),
                List.of(new SandboxFileReadResult(400L, 403L, List.of(404L), new SandboxWorkspacePath("result.json"), bytes, bytes.length, SandboxContentDigests.sha256(bytes))));
    }
    SandboxNativeExecutionRepository.Fact fact(SandboxNativeExecutionRepository.State state, SandboxNativeExecutionResult raw) {
        return new SandboxNativeExecutionRepository.Fact(300L, call, "actual-producer", state, state == SandboxNativeExecutionRepository.State.RESERVED ? null : HASH, raw,
                raw == null ? null : HASH, null, state == SandboxNativeExecutionRepository.State.UNKNOWN ? "CONTROLLED_UNKNOWN" : null);
    }
    FileParsingSandboxToolExecutor executor(AtomicInteger authority) {
        return new FileParsingSandboxToolExecutor(lease, snapshot, target, AsyncJobRequester.system(), repository, service, codec,
                authority::incrementAndGet, identity -> {throw new AssertionError("no body for a returned source");});
    }
    @Test void knownNativeRawIsDecodedWithoutAnotherExecutionOrBodyBuild() {
        var stored = fact(SandboxNativeExecutionRepository.State.RETURNED, raw(codec.writeToolCompletion(completion)));
        when(repository.find(sandboxScope, 300L)).thenReturn(Optional.of(stored));
        when(service.lookup(stored)).thenReturn(stored);
        var authority = new AtomicInteger();
        var operation = executor(authority);
        operation.verify(reference, "native:original", plan);
        var returned = operation.dispatch(reference, plan);
        assertThat(returned).isInstanceOf(NativeCallOutcome.KnownReturned.class);
        assertThat(operation.lookup(reference, plan)).isEqualTo(returned);
        assertThat(authority).hasValue(0);
        verify(service, never()).dispatch(any(), any());
    }
    @Test void aNewAcceptanceAttemptReadsTheOriginalReturnWithoutRewritingItsIdentity() {
        var stored = fact(SandboxNativeExecutionRepository.State.RETURNED, raw(codec.writeToolCompletion(completion)));
        when(repository.find(sandboxScope, 300L)).thenReturn(Optional.of(stored));
        when(service.lookup(stored)).thenReturn(stored);
        var a = lease.authority();
        var next = new FileParseFlowNodeLease(lease.node(), 203L, 2,
                new FlowExecutionAuthority(a.ownerGeneration(), a.flowGeneration(), a.parentJobId(), a.executionWindowNo(), a.deadline(),
                        a.childJobId(), 2, null, null, HASH, HASH, a.leaseUntil()), "new-lease", "actual-job:901:2");
        var nextSnapshot = new FileParseRemoteToolSourceSnapshot(new FileParseRemoteToolSourceSnapshot.Coordinates(owner, 200L, 201L, 203L, 2, 0, 1,
                900L, 901L, 2, 1, 500L, null, null, "remote.fixture", "1", HASH), plan, List.of(), NOW.plusSeconds(1));
        var operation = new FileParsingSandboxToolExecutor(next, nextSnapshot, target, AsyncJobRequester.system(), repository, service, codec,
                () -> {throw new AssertionError("no fresh authority for source reading");}, identity -> {throw new AssertionError("no body on reuse");}, pending -> {throw new AssertionError("no new output reservation on reuse");});
        operation.verify(reference, "native:original", plan);
        var reused = new NativeReference(reference.kind(), reference.id(), NativeUse.REUSE, reference.slot(), reference.targetBindingDigest());
        var returned = operation.lookup(reused, plan);
        assertThat(returned).isInstanceOf(NativeCallOutcome.KnownReturned.class);
        assertThat(returned.reference()).isEqualTo(reused);
        assertThat(JsonContractSupport.readContract(((NativeCallOutcome.KnownReturned) returned).value(), FileParseToolCompletion.class).identity())
                .isEqualTo(completion.identity());
        verify(service, never()).dispatch(any(), any());
    }
    @Test void missingOrForeignSourceCannotBeAcceptedAndNeverStartsSandbox() {
        var operation = executor(new AtomicInteger());
        when(repository.find(sandboxScope, 300L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> operation.lookup(reference, plan)).hasMessage("REMOTE_TOOL_NATIVE_SOURCE_MISSING");
        verifyNoInteractions(service);
    }
    @Test void unknownIsReadOnlyAndAnEchoCannotClearIt() {
        var unknown = fact(SandboxNativeExecutionRepository.State.UNKNOWN, null);
        when(repository.find(sandboxScope, 300L)).thenReturn(Optional.of(unknown));
        var source = new FileParsingSandboxToolSource(repository, codec);
        var locator = new VerifiedRemoteExecution(VerifiedRemoteExecution.Producer.SANDBOX, scope, 300L, CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(completion)));
        var accepted = new io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService(source).accept(locator, completion);
        assertThat(accepted).isInstanceOf(NativeCallOutcome.Unknown.class);
        verifyNoInteractions(service);
    }
    @Test void originalLateRawRemainsReadableWithoutRecreatingCurrentAuthority() {
        var unknown = fact(SandboxNativeExecutionRepository.State.UNKNOWN, null);
        when(repository.find(sandboxScope, 300L)).thenReturn(Optional.of(unknown));
        when(repository.findKnownResult(unknown)).thenReturn(Optional.of(raw(codec.writeToolCompletion(completion))));
        var source = new FileParsingSandboxToolSource(repository, codec);
        var locator = new VerifiedRemoteExecution(VerifiedRemoteExecution.Producer.SANDBOX, scope, 300L, CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(completion)));
        assertThat(new io.saasforge.fileparsing.application.toolflow.runtime.FileParseRemoteToolCompletionService(source).accept(locator, completion))
                .isInstanceOf(NativeCallOutcome.KnownReturned.class);
        verify(repository, never()).returned(any(), any());
        verifyNoInteractions(service);
    }
    @Test void originalReadOnlyInspectionDoesNotConfirmCapacityOrRenewAnyCaller() {
        var stored = fact(SandboxNativeExecutionRepository.State.RETURNED, raw(codec.writeToolCompletion(completion)));
        when(repository.find(sandboxScope, 300L)).thenReturn(Optional.of(stored));
        var resources = mock(io.saasforge.fileparsing.port.FileParseResourceAdmission.class);
        var run = mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.FlowRunSnapshot.class);
        when(run.owner()).thenReturn(owner); when(run.id()).thenReturn(200L);
        var node = mock(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.NodeSnapshot.class);
        when(node.id()).thenReturn(201L);
        var attempt = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.AttemptSnapshot(202L, scope, 200L, 201L, 1,
                owner.kind(), 100L, 0, 1, 900L, 901L, 1, 500L, null, null, 1, "lease", NOW.plusSeconds(30), NOW.plusSeconds(30), HASH, HASH,
                io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords.AttemptOutcome.RUNNING,
                reference, null, null, null, null, null, null, lease.executionRef(), NOW, null);
        var preparation = new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(600L, plan, reference, call.callIdentity());
        var candidate = new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.Candidate(run, node, attempt, List.of(preparation));
        var inspection = new FileParsingSandboxNativeInspection(repository, codec, resources);
        assertThat(inspection.readOnly(candidate, preparation)).isInstanceOf(NativeCallOutcome.KnownReturned.class);
        verifyNoInteractions(resources, service);
        verify(repository, never()).returned(any(), any());
        var forged = new io.saasforge.fileparsing.port.toolflow.FileParseFlowRecoveryRepository.NativePreparation(600L, plan, reference, "forged");
        assertThatThrownBy(() -> inspection.readOnly(candidate, forged)).hasMessage("REMOTE_TOOL_NATIVE_SOURCE_DRIFT");
        inspection.inspect(candidate, preparation);
        verify(resources).confirmOwnedNativeOutcome(any(), any(), any(), any(), any(), any());
    }
    @Test void wrongOriginalHeaderOrStageV3RawIsRejectedAfterKnownNativeReturn() {
        for (String body : List.of(codec.writeToolCompletion(completion).replace("\"attemptId\":\"202\"", "\"attemptId\":\"203\""),
                "{\"contractVersion\":\"file-parse-stage/v3\"}")) {
            var stored = fact(SandboxNativeExecutionRepository.State.RETURNED, raw(body));
            assertThatThrownBy(() -> FileParsingSandboxToolSource.stored(stored, stored.result(), codec)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
