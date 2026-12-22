package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FlowDelta;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowProofTest {
    @Test void acceptedRootMustRecheckTheCompleteFallbackPrefixWithoutExecutingTools() {
        try (var f = completedFallback()) {
            var before = java.util.Map.copyOf(f.nodes);
            assertThat(f.reducer.verifyAccepted(f.run, f.plan, f.facts()).output().json().path("nativeTextLength").asInt()).isEqualTo(95);
            assertThat(f.nodes).isEqualTo(before);
            f.decisions.entrySet().removeIf(entry -> entry.getValue().type() == FileParseFlowRuntimeRecords.DecisionType.FALLBACK_PREFIX);
            assertThatThrownBy(() -> f.reducer.verifyAccepted(f.run, f.plan, f.facts()))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void internallyConsistentReplacementOfTheRootCandidateDoesNotReplaceItsChildren() {
        try (var f = completedFallback()) {
            var root = f.nodes.values().stream().filter(value -> value.node().nodePath().equals("body")).findFirst().orElseThrow();
            var n = root.node();
            var output = FileParseFlowControlHarness.payload("{\"nativeTextLength\":999}");
            var replacement = new FileParseFlowRuntimeRecords.NodeSnapshot(n.id(), n.scope(), n.flowRunId(), n.nodePath(), n.instanceKey(),
                    n.parentNodeId(), n.itemKey(), n.itemOrder(), n.kind(), n.state(), n.currentAttempt(), n.activationNo(), n.currentJobId(),
                    n.acceptedAttemptId(), n.reuseDecisionId(), io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(output.json()),
                    n.nextRunAt(), n.errorType(), n.errorCode(), n.executionRef(), n.createdAt(), n.updatedAt(), n.versionNo());
            f.nodes.put(n.instanceKey(), new FileParseFlowRuntimeRecords.NodeFact(replacement, output, null, root.quality(), null, false, null));
            assertThatThrownBy(() -> f.reducer.verifyAccepted(f.run, f.plan, f.facts())).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static FileParseFlowControlHarness completedFallback() {
        var f = new FileParseFlowControlHarness(FileParseFlowFallbackTest.fallback("{\"minimumTextLength\":80}"));
        f.settle();
        f.succeed("native-tool", null, "{\"nativeTextLength\":12}", FileParseFlowControlHarness.quality(12, null, false));
        f.settle();
        f.succeed("ocr-tool", "{\"nativeTextLength\":95}");
        assertThat(f.settle().status()).isEqualTo(FlowDelta.Status.COMPLETE);
        return f;
    }
}
