package io.saasforge.managedfunction.domain;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.common.persistence.DatabaseTimestampPrecision;
import io.saasforge.managedfunction.application.ManagedFunctionTargetSnapshot;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/** Immutable owning invocation coordinates. Transport payloads and callback credentials are transient. */
public record ManagedFunctionNativeCall(Long tenantId, Long sourceAppId, String callIdentity,
        Long jobId, int jobAttempt, AsyncJobRequester requestedBy, String executionReference,
        String functionCode, ManagedFunctionTargetSnapshot target, String inputDigest, String targetBindingDigest,
        JsonNode sourceSnapshot, Instant issuedAt, Instant deadline) {
    public ManagedFunctionNativeCall {
        positive(tenantId); positive(sourceAppId); positive(jobId); Objects.requireNonNull(requestedBy); Objects.requireNonNull(target);
        if (jobAttempt < 1 || requestedBy.actorType() == io.saasforge.security.PrincipalType.ANONYMOUS) throw invalid();
        text(callIdentity,200); text(executionReference,200); text(functionCode,128); hash(inputDigest); hash(targetBindingDigest);
        issuedAt=DatabaseTimestampPrecision.microseconds(Objects.requireNonNull(issuedAt));
        deadline=DatabaseTimestampPrecision.microseconds(Objects.requireNonNull(deadline));
        if (!deadline.isAfter(issuedAt) || !target.enabled() || target.weight()<1) throw invalid();
        sourceSnapshot=JsonContractSupport.canonicalTree(Objects.requireNonNull(sourceSnapshot));
        if (!sourceSnapshot.isObject() || JsonContractSupport.canonicalJson(sourceSnapshot).getBytes(StandardCharsets.UTF_8).length>65536) throw invalid();
    }
    @Override public JsonNode sourceSnapshot() { return sourceSnapshot.deepCopy(); }
    public String digest() { return Sha256Digests.bytes(JsonContractSupport.canonicalJson(JsonContractSupport.strictMapper().valueToTree(this)).getBytes(StandardCharsets.UTF_8)); }
    private static void positive(Long id) { if(id==null || id<1) throw invalid(); }
    private static void hash(String value) { if(value==null || !value.matches("[a-f0-9]{64}")) throw invalid(); }
    private static void text(String value,int max) { if(value==null || value.isBlank() || value.length()>max || !value.equals(value.trim())) throw invalid(); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("FUNCTION_NATIVE_CALL_INVALID"); }
}
