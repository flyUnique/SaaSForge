package io.saasforge.usage.core;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.usage.UsageMeasurement;
import io.saasforge.usage.UsageRecord;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Immutable append identity survives completion; metric order has no semantic significance. */
public final class UsageFactIdentity {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private UsageFactIdentity() { }
    public static String digest(UsageRecord record) {
        Map<String,Object> fact = new LinkedHashMap<>();
        fact.put("id",record.id()); fact.put("sourceAppId",record.sourceAppId()); fact.put("tenantId",record.tenantId());
        fact.put("sourceType",record.sourceType()); fact.put("resourceType",record.resourceType()); fact.put("resourceId",record.resourceId());
        fact.put("executionReferenceType",record.executionReferenceType()); fact.put("executionReferenceId",record.executionReferenceId());
        fact.put("purpose",record.purpose()); fact.put("fingerprint",record.fingerprint());
        fact.put("requestedByType",record.requestedByType().name()); fact.put("requestedById",record.requestedById()); fact.put("sessionId",record.sessionId());
        fact.put("occurredAt",record.occurredAt().toString()); fact.put("completedAt",record.completedAt()==null?null:record.completedAt().toString());
        fact.put("status",record.status().name()); fact.put("safeCode",record.safeCode()); fact.put("dimensions",record.dimensions());
        fact.put("measurements",record.measurements().stream().sorted(Comparator.comparing(UsageMeasurement::metricCode)).toList());
        return Sha256Digests.framed(JsonContractSupport.canonicalJson(JSON.valueToTree(fact)));
    }
}
