package io.saasforge.ai.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.LongValueContract;

/** The exact dedicated AI job contract, shared by execution and terminal delivery. */
final class AiInvocationJobPayload {

    private AiInvocationJobPayload() {
    }

    static Long invocationId(AsyncJob job) {
        if (job.payload().size() != 1 || !job.payload().containsKey("invocationId")) {
            throw new IllegalArgumentException("AI job payload is invalid");
        }
        Long id = LongValueContract.positiveString(job.payload().get("invocationId"), "invocationId");
        if (!"ai_invocation".equals(job.bizType()) || !id.toString().equals(job.bizId())) {
            throw new IllegalArgumentException("AI invocationId does not match the job business reference");
        }
        return id;
    }
}
