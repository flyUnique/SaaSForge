package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;

import java.util.List;
import java.util.Objects;

/** Authority remains in actual run/attempt/native rows; this is an immutable reference envelope. */
public record FileParseFlowProof(int version, FileParseFlowOwner owner, Long flowRunId, String planDigest,
        String inputDigest, String outputDigest, List<NodeFact> nodes, List<DecisionFact> decisions, List<Dependency> dependencies) {
    public FileParseFlowProof {
        if (version != 1) throw new IllegalArgumentException("unsupported flow proof");
        Objects.requireNonNull(owner); flowRunId = FileParseFlowContracts.positiveId(flowRunId);
        planDigest = FileParseFlowContracts.digest(planDigest); inputDigest = FileParseFlowContracts.digest(inputDigest);
        outputDigest = FileParseFlowContracts.digest(outputDigest); nodes = List.copyOf(nodes); decisions = List.copyOf(decisions); dependencies = List.copyOf(dependencies);
        if (nodes.size() > 50000 || decisions.size() > 100000 || dependencies.size() > 100000) throw new IllegalArgumentException("proof reference budget exceeded");
    }
    public record NodeFact(Long nodeId, Long attemptId, String inputDigest, String outputDigest, String toolDigest, Long reusedFromAttemptId) {
        public NodeFact {
            nodeId = FileParseFlowContracts.positiveId(nodeId); attemptId = FileParseFlowContracts.positiveId(attemptId);
            inputDigest = FileParseFlowContracts.digest(inputDigest); outputDigest = FileParseFlowContracts.digest(outputDigest); toolDigest = FileParseFlowContracts.digest(toolDigest);
            if (reusedFromAttemptId != null) FileParseFlowContracts.positiveId(reusedFromAttemptId);
        }
    }
    public record DecisionFact(Long decisionId, String kind, String digest) {
        public DecisionFact { decisionId = FileParseFlowContracts.positiveId(decisionId); kind = FileParseFlowContracts.text(kind, "decision kind"); digest = FileParseFlowContracts.digest(digest); }
    }
    public record Dependency(String kind, Long referenceId, String role, String digest) {
        public Dependency { kind = FileParseFlowContracts.text(kind, "reference kind"); referenceId = FileParseFlowContracts.positiveId(referenceId); role = FileParseFlowContracts.text(role, "reference role"); digest = FileParseFlowContracts.digest(digest); }
    }
}
