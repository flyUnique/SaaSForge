package io.saasforge.fileparsing.adapter.ai;

import io.saasforge.ai.core.AiInvocationPayloadContext;
import io.saasforge.ai.core.AiInvocationStatus;
import io.saasforge.ai.core.AiInvocationType;
import io.saasforge.ai.port.AiInvocationPayloadCodec;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugAiSourceEvidencePort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.Objects;

/** Reads only retained RESPONSE payloads. Historical request credentials are never decoded. */
public final class AiModuleFileParseDebugSourceEvidenceAdapter implements FileParseDebugAiSourceEvidencePort {
    private final AiInvocationRepository invocations;
    private final AiInvocationPayloadCodec payloads;
    private final JsonMapper json = io.saasforge.common.json.JsonContractSupport.strictMapper();
    public AiModuleFileParseDebugSourceEvidenceAdapter(AiInvocationRepository invocations, AiInvocationPayloadCodec payloads) {
        this.invocations = Objects.requireNonNull(invocations); this.payloads = Objects.requireNonNull(payloads);
    }
    @Override public Proof verify(Scope scope, Long sourceRequestId, Long invocationId, JsonNode rawResponse) {
        var value = invocations.findById(scope.sourceAppId(),scope.tenantId(),invocationId).orElseThrow(AiModuleFileParseDebugSourceEvidenceAdapter::invalid);
        if (!value.sourceAppId().equals(scope.sourceAppId()) || !value.tenantId().equals(scope.tenantId())
                || !value.id().equals(invocationId) || value.invocationType() != AiInvocationType.AGENT_MODEL_TURN
                || value.status() != AiInvocationStatus.SUCCEEDED || !"FILE_PARSE_REQUEST".equals(value.bizType())
                || !sourceRequestId.toString().equals(value.bizId()) || value.completedAt() == null || value.attemptCount() < 1
                || value.idempotencyKey() == null || value.responsePayload() == null
                || !"FINAL".equals(json.readTree(value.resultSummaryPayload()).path("status").asText())) throw invalid();
        if (rawResponse != null && (!invocationId.toString().equals(rawResponse.path("invocationId").asText())
                || !Objects.equals(value.providerRequestId(),rawResponse.path("providerRequestId").asText(null))
                || !rawResponse.has("output"))) throw invalid();
        if (value.responsePayload().payload() != null && value.responseRedactedAt() == null) {
            var response = payloads.decode(new AiInvocationPayloadContext(scope.sourceAppId(),scope.tenantId(),invocationId,
                    AiInvocationType.AGENT_MODEL_TURN,AiInvocationPayloadContext.Purpose.RESPONSE),value.responsePayload());
            var output = response.has("plannerOutput") ? response.path("plannerOutput") : response;
            if ("FINAL".equals(output.path("outcome").asText())) output = output.path("assistant");
            if (rawResponse != null && !CanonicalJson.sha256Hex(output).equals(CanonicalJson.sha256Hex(rawResponse.path("output")))) throw invalid();
        }
        return new Proof(value.id(),value.sourceAppId(),value.tenantId(),sourceRequestId,value.invocationType().name(),value.providerCode(),
                value.modelName(),value.idempotencyKey(),value.attemptCount(),value.providerRequestId(),value.responsePayload().fingerprint().digest(),value.completedAt());
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("DEBUG_SOURCE_INVALID_AI_INVOCATION"); }
}
