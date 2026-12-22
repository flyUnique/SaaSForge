package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.application.request.FileParseRequestSubmissionService;
import io.saasforge.security.ExecutionScope;

import java.util.Map;

/** Current immutable pipeline selection; request lifecycle and execution read the same contract. */
public record FileParsePipelineJobPayload(
        Long requestId,
        String profileCode,
        Long profileVersionId,
        int profileVersionNo,
        String businessHandlerCode,
        String inputFileCode,
        String inputDigest,
        String bizType,
        String bizId
) {

    public FileParsePipelineJobPayload {
        if (requestId == null || requestId <= 0 || profileVersionId == null || profileVersionId <= 0 || profileVersionNo <= 0) {
            throw new IllegalArgumentException("pipeline request and profile version must be positive");
        }
        profileCode = text(profileCode, "profileCode");
        businessHandlerCode = text(businessHandlerCode, "businessHandlerCode");
        inputFileCode = text(inputFileCode, "inputFileCode");
        inputDigest = text(inputDigest, "inputDigest");
        bizType = text(bizType, "bizType");
        bizId = text(bizId, "bizId");
    }

    public static FileParsePipelineJobPayload from(AsyncJob job) {
        if (job.executionScope() != ExecutionScope.APP || !FileParseRequestSubmissionService.JOB_TYPE.equals(job.jobType())) {
            throw new IllegalArgumentException("file parse pipeline requires its declared App scoped job type");
        }
        Map<String, Object> values = job.payload();
        FileParsePipelineJobPayload payload = new FileParsePipelineJobPayload(
                LongValueContract.positiveString(values.get("requestId"), "requestId"),
                text(values.get("profileCode"), "profileCode"),
                LongValueContract.positiveString(values.get("profileVersionId"), "profileVersionId"),
                Math.toIntExact(LongValueContract.nonNegativeNumber(values.get("profileVersionNo"), "profileVersionNo")),
                text(values.get("businessHandlerCode"), "businessHandlerCode"),
                text(values.get("inputFileCode"), "inputFileCode"),
                text(values.get("inputDigest"), "inputDigest"),
                text(values.get("bizType"), "bizType"), text(values.get("bizId"), "bizId"));
        if (!payload.bizType().equals(job.bizType()) || !payload.bizId().equals(job.bizId())) {
            throw new IllegalArgumentException("file parse job business reference must match its pipeline selection");
        }
        return payload;
    }

    public Map<String, Object> toMap() {
        return Map.of("requestId", requestId.toString(), "profileCode", profileCode,
                "profileVersionId", profileVersionId.toString(), "profileVersionNo", profileVersionNo,
                "businessHandlerCode", businessHandlerCode, "inputFileCode", inputFileCode,
                "inputDigest", inputDigest, "bizType", bizType, "bizId", bizId);
    }

    private static String text(Object value, String name) {
        if (!(value instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("file parse job payload " + name + " must be a nonblank string");
        }
        return text;
    }
}
