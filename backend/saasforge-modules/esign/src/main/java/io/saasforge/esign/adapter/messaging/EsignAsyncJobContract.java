package io.saasforge.esign.adapter.messaging;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.esign.domain.EsignFlow;
import io.saasforge.security.ExecutionScope;

import java.util.Objects;

/** The persisted job identity is distinct from, and must agree with, its explicit flow payload. */
final class EsignAsyncJobContract {
    private EsignAsyncJobContract() {
    }

    static Long flowId(AsyncJob job) {
        Objects.requireNonNull(job, "job must not be null");
        if (job.executionScope() != ExecutionScope.APP || job.sourceAppId() == null || job.sourceAppId() <= 0) {
            throw new IllegalArgumentException("esign async job requires an explicit App execution scope");
        }
        Long flowId = LongValueContract.positiveString(job.payload().get("flowId"), "flowId");
        if (!"esign_flow".equals(job.bizType()) || !flowId.toString().equals(job.bizId())) {
            throw new IllegalArgumentException("flowId must match the persisted esign flow business reference");
        }
        return flowId;
    }

    static void requireOwner(AsyncJob job, EsignFlow flow) {
        if (!job.tenantId().equals(flow.tenantId()) || !job.sourceAppId().equals(flow.sourceAppId())) {
            throw new IllegalArgumentException("esign flow App and tenant scope must match its async job");
        }
    }

    static boolean providerSmsNoticeEnabled(AsyncJob job) {
        Object value = job.payload().get("providerSmsNoticeEnabled");
        if ("true".equals(value)) {
            return true;
        }
        if ("false".equals(value)) {
            return false;
        }
        throw new IllegalArgumentException("providerSmsNoticeEnabled must explicitly be the string true or false for provider flow creation");
    }
}
