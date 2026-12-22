package io.saasforge.fileparsing.core.toolflow.proof;

import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import java.util.Objects;

/** Returned by the read-only verifier, never deserialized from a Tool response. */
public record VerifiedFlowResult(FileParseFlowProof proof, FileParseFlowPlan plan, FileParseToolResult result,
        tools.jackson.databind.JsonNode input) {
    public VerifiedFlowResult {
        Objects.requireNonNull(proof); Objects.requireNonNull(plan); Objects.requireNonNull(result);
        input = io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.json(input, 20971520);
        if (!proof.planDigest().equals(plan.digest()) || result.failure() != null || result.value() == null
                || !proof.inputDigest().equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(input))
                || !proof.outputDigest().equals(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(result.value())))
            throw new IllegalArgumentException("FLOW_VERIFIED_RESULT_MISMATCH");
    }
    @Override public tools.jackson.databind.JsonNode input() { return input.deepCopy(); }
}
