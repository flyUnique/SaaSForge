package io.saasforge.externalautomation.application;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.JsonValues;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.security.ExecutionScope;

import java.util.Map;
import java.util.Objects;
import java.util.Set;

final class ExternalAutomationJobPayloadSupport {

    static io.saasforge.externalautomation.core.CredentialIdentity identity(Map<String,Object> payload) {
        return new io.saasforge.externalautomation.core.CredentialIdentity(
                io.saasforge.common.json.LongValueContract.positiveString(payload.get("credentialId"),"credentialId"),
                io.saasforge.common.json.LongValueContract.positiveString(payload.get("materialVersion"),"materialVersion"),
                io.saasforge.common.json.LongValueContract.positiveString(payload.get("accountBindingGeneration"),"accountBindingGeneration"));
    }
    private ExternalAutomationJobPayloadSupport() {
    }

    static void requireApplicationJob(AsyncJob job, String jobType) {
        Objects.requireNonNull(job, "job must not be null");
        if (job.executionScope() != ExecutionScope.APP || !jobType.equals(job.jobType())) {
            throw new IllegalArgumentException("external automation requires its declared App scoped job type");
        }
    }

    static void requireCurrentAcceptance(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        ExecutionScope.APP.validate(job.tenantId(), job.sourceAppId());
        if (LongValueContract.nonNegativeNumber(job.payload().get("acceptanceVersion"), "acceptanceVersion") != 3) {
            throw new IllegalArgumentException("external automation requires acceptanceVersion 3");
        }
    }

    static String text(Object value, String name) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException(name + " must be a nonblank string");
        }
        return text;
    }

    static Map<String, Object> map(Object value, String name) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(name + " must be a JSON object");
        }
        return JsonValues.immutableJsonMap(map, name);
    }

    static void requireKeys(Map<String, Object> payload, Set<String> keys) {
        if (!payload.keySet().equals(keys)) {
            throw new IllegalArgumentException("external automation job payload must contain its complete declared fields");
        }
    }
}
