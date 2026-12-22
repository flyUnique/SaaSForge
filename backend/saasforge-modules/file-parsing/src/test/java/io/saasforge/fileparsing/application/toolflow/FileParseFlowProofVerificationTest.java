package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowState;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPlanResolver;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofMetadataPort;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowProofRepository;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class FileParseFlowProofVerificationTest {
    @Test void verifiesActualAttemptAndOutputAndRejectsChangedEnvelopeOrRecomputedValue() {
        try (var f = new FileParseFlowControlHarness(FileParseToolFlowTestRuntime.node("inspect", "inspect", "{}"))) {
            f.settle(); f.succeed("inspect", "{\"nativeTextLength\":95}"); f.settle();
            var n = f.nodes.values().iterator().next().node();
            var result = FileParseToolResult.success(f.nodes.get(n.instanceKey()).output().json());
            var inputDigest = CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(new FileParseToolInput(Map.of(), Map.of(), List.of())));
            var descriptor = FileParseToolFlowTestRuntime.tool("inspect", FileParseToolFlowTestRuntime.EMPTY, FileParseToolFlowTestRuntime.NUMERIC_OUTPUT).descriptor();
            var old = f.run;
            var run = new FileParseFlowRuntimeRecords.FlowRunSnapshot(old.id(), old.owner(), old.definition(), old.planDigest(), old.inputDigest(),
                    old.planSnapshot(), old.inputPayload(), FileParseFlowState.SUCCEEDED, old.generation(), old.ownerGeneration(), old.parentJobId(),
                    old.activeReceiptId(), old.executionWindowNo(), old.deadline(), old.budget(), old.requester(), old.executionRef(), old.createdAt(),
                    old.updatedAt(), old.versionNo(), n.resultDigest(), null, null);
            var attempt = new FileParseFlowRuntimeRecords.AttemptSnapshot(n.acceptedAttemptId(), n.scope(), run.id(), n.id(), 1, run.owner().kind(),
                    run.owner().ownerId(), run.ownerGeneration(), 1, run.parentJobId(), 900L, 1, run.activeReceiptId(), null, null, 1, "actual-lease",
                    run.createdAt().plusSeconds(60), run.deadline(), inputDigest, FileParseFlowCompiler.descriptorDigest(descriptor),
                    FileParseFlowRuntimeRecords.AttemptOutcome.SUCCEEDED, null,
                    new FileParseFlowRuntimeRecords.Payload(JsonContractSupport.strictMapper().valueToTree(result), 262144), null, n.resultDigest(),
                    null, null, null, "async-job:900", run.createdAt(), run.createdAt().plusSeconds(1));
            var snapshot = new FileParseFlowProofRepository.Snapshot(run, f.facts(), List.of(attempt), List.of(), List.of());
            var pureCalls = new AtomicInteger();
            var suppliedValue = new java.util.concurrent.atomic.AtomicInteger(95);
            FileParseTool pure = new FileParseTool() {
                @Override public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor() { return descriptor; }
                @Override public FileParseToolResult execute(FileParseToolInput input, FileParseToolExecutionContext context) {
                    assertThat(context).isInstanceOf(FileParseToolExecutionContext.Pure.class); pureCalls.incrementAndGet();
                    return FileParseToolResult.success(JsonContractSupport.strictMapper().valueToTree(Map.of("nativeTextLength", suppliedValue.get())));
                }
            };
            var metadata = mock(FileParseFlowProofMetadataPort.class);
            var verifier = new FileParseFlowProofVerifier((owner, ref) -> snapshot,
                    ignored -> new FileParseFlowPlanResolver.Resolved(f.plan, false, false), new FileParseToolRegistry(List.of(pure)), metadata, JsonContractSupport.strictMapper());
            var proof = new FileParseFlowProof(1, run.owner(), run.id(), run.planDigest(), run.inputDigest(), run.resultDigest(),
                    List.of(new FileParseFlowProof.NodeFact(n.id(), attempt.id(), inputDigest, n.resultDigest(), attempt.toolDigest(), null)), List.of(), List.of());
            var verified = verifier.verify(run.owner(), proof);
            assertThat(verified.result()).isEqualTo(result);
            assertThat(JsonContractSupport.strictMapper().valueToTree(verified).path("input"))
                    .as("initial quality reuse needs the independently verified immutable Stage input")
                    .isEqualTo(run.inputPayload().json());
            verify(metadata).verifyOwner(run);
            var evidence=JsonContractSupport.strictMapper().createObjectNode().put("kind","DEBUG_RETAINED_FILE");
            var reuse=new FileParseFlowRuntimeRecords.DecisionSnapshot(55L,n.scope(),run.id(),n.id(),attempt.id(),1,
                    FileParseFlowRuntimeRecords.DecisionType.REUSE,"debug-file/55",null,inputDigest,attempt.toolDigest(),CanonicalJson.sha256Hex(evidence),
                    new FileParseFlowRuntimeRecords.Payload(evidence,262144),77L,88L,null,run.createdAt(),"async-job:900");
            var forged=new FileParseFlowProofRepository.Snapshot(run,f.facts(),List.of(attempt),List.of(reuse),List.of());
            var productionReuse=new FileParseFlowProofVerifier((owner,ref) -> forged,ignored -> new FileParseFlowPlanResolver.Resolved(f.plan,false,false),
                    new FileParseToolRegistry(List.of(pure)),metadata,JsonContractSupport.strictMapper());
            assertThatThrownBy(() -> productionReuse.prove(run.owner(),new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(run.owner().scope(),run.id())))
                    .hasMessage("FLOW_PROOF_INVALID");
            var changed = new FileParseFlowProof(1, run.owner(), run.id(), run.planDigest(), run.inputDigest(), "b".repeat(64), proof.nodes(), List.of(), List.of());
            assertThatThrownBy(() -> verifier.verify(run.owner(), changed)).isInstanceOf(IllegalArgumentException.class);
            suppliedValue.set(96);
            assertThatThrownBy(() -> verifier.verify(run.owner(), proof)).isInstanceOf(IllegalArgumentException.class);
            assertThat(pureCalls).hasValue(2);
        }
    }
}
