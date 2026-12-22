package io.saasforge.fileparsing.application.toolflow.stage;

import io.saasforge.fileparsing.application.toolflow.proof.FileParseFlowProofVerifier;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.quality.FileParseQualityFlowProjection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowStageInvocation;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowStageExecutionPort;
import io.saasforge.fileparsing.port.toolflow.FileParseProjectionStageFlowPort;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Native group entry, real durable execution and independent read-only proof acceptance. */
public final class FileParseProductionProjectionFlows implements FileParseProjectionStageFlowPort {
    private static final String DEADLINE = "_fileParseFlowTickDeadline";
    private final FileParseStageContractRegistry contracts;
    private final FileParseProjectionFrames frames;
    private final FileParseFlowStageExecutionPort execution;
    private final FileParseFlowProofVerifier proofs;
    private final ObjectMapper json;
    private final Clock clock;
    public FileParseProductionProjectionFlows(FileParseStageContractRegistry contracts, FileParseProjectionFrames frames,
            FileParseFlowStageExecutionPort execution, FileParseFlowProofVerifier proofs, ObjectMapper json, Clock clock) {
        this.contracts = Objects.requireNonNull(contracts); this.frames = Objects.requireNonNull(frames);
        this.execution = Objects.requireNonNull(execution); this.proofs = Objects.requireNonNull(proofs);
        this.json = Objects.requireNonNull(json); this.clock = Objects.requireNonNull(clock);
    }
    @Override public FileParseProcessorContext begin(FileParseProcessorContext context) {
        Instant stop = clock.instant().plusSeconds(2);
        if (context.safeInputs().containsKey(DEADLINE)) {
            var existing = deadline(context);
            if (existing.isBefore(stop)) stop = existing;
        }
        var inputs = new LinkedHashMap<>(context.safeInputs()); inputs.put(DEADLINE, stop.toString());
        return new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(), context.stageCode(),
                inputs, context.safeParameters(), context.workspace(), context.workspaceWriter(), context.stageReceiptId());
    }
    @Override public FileParseQualityFlowProjection.Output execute(FileParseProcessorContext context, FileParseQualityFlowProjection.Input input) {
        if (!(context.safeInputs().get("stageAttempt") instanceof Integer attempt) || attempt < 1)
            throw new IllegalArgumentException("FLOW_PARENT_ATTEMPT_REQUIRED");
        require(context.stageCode() == input.stage().stageCode() && input.stage().frozenFlow() != null);
        var scope = new FileParseExecutionScope(context.tenantId(), context.sourceAppId(), context.requestId());
        var owner = new FileParseFlowOwner.StageOwner(new FileParseFlowScope(scope.tenantId(), scope.sourceAppId()), scope.requestId(), context.stageCode(), input.groupId());
        var effective = new FileParseProcessorContext(context.tenantId(), context.sourceAppId(), context.requestId(), context.stageCode(),
                context.safeInputs(), input.stage().safeParameters(), context.workspace(), context.workspaceWriter(), context.stageReceiptId());
        var body = new java.util.function.Supplier<JsonNode>() {
            private JsonNode value;
            @Override public JsonNode get() {
                if (value == null) value = json.createObjectNode().set("projection", input.selected().isEmpty()
                        ? frames.buildStandalone(scope, input) : frames.build(scope, input));
                return value.deepCopy();
            }
        };
        var contract = contracts.require(context.stageCode());
        var admitted = contract.prepareProjection(effective, input.groupId(), body);
        require(owner.equals(admitted.owner()) && input.stage().frozenFlow().plan().digest().equals(admitted.plan().digest()));
        Instant stop = context.safeInputs().containsKey(DEADLINE) ? deadline(context) : clock.instant().plusSeconds(2);
        var completed = execution.execute(new FileParseFlowStageInvocation(admitted, attempt, stop));
        var proof = completed.proof();
        require(owner.equals(proof.owner()) && admitted.plan().digest().equals(proof.planDigest())
                && admitted.input().digest().equals(proof.inputDigest()) && digest(body.get()).equals(proof.inputDigest())
                && digest(completed.output().value()).equals(proof.outputDigest()));
        var verified = proofs.verify(owner, proof);
        require(digest(verified.input()).equals(proof.inputDigest()) && digest(verified.result().value()).equals(proof.outputDigest()));
        var accepted = contract.finish(effective, proof, verified.result());
        require(accepted.outcome() == io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        var output = json.valueToTree(accepted.safePayload());
        require(digest(output).equals(proof.outputDigest()));
        require(output.isObject() && Set.copyOf(output.propertyNames()).equals(Set.of("projection")) && output.path("projection").isObject());
        return new FileParseQualityFlowProjection.Output(output.path("projection"), json.valueToTree(proof));
    }
    private static Instant deadline(FileParseProcessorContext context) {
        if (!(context.safeInputs().get(DEADLINE) instanceof String text)) throw new IllegalArgumentException("FLOW_COORDINATION_STOP_INVALID");
        return Instant.parse(text);
    }
    private static String digest(JsonNode value) { return CanonicalJson.sha256Hex(value); }
    private static void require(boolean valid) { if (!valid) throw new IllegalArgumentException("FLOW_PROJECTION_COMPLETION_MISMATCH"); }
}
