package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.security.ExecutionScope;

import java.util.Map;

public record FileParseRemoteStageDispatchJobPayload(
        Long requestId,
        Long parentAsyncJobId,
        Long receiptId,
        String invocationCode,
        FileParseStageCode stageCode,
        int stageOrder,
        int stageAttempt,
        int jobAttempt
) {

    public static final String JOB_TYPE = "file-parsing.remote-stage-dispatch";
    public static final String BIZ_TYPE = "FILE_PARSE_STAGE_RECEIPT";

    public FileParseRemoteStageDispatchJobPayload {
        if (requestId == null || requestId <= 0 || parentAsyncJobId == null || parentAsyncJobId <= 0
                || receiptId == null || receiptId <= 0 || stageCode == null
                || stageOrder <= 0 || stageAttempt <= 0 || jobAttempt <= 0
                || invocationCode == null || invocationCode.isBlank()) {
            throw new IllegalArgumentException("remote stage dispatch requires its complete receipt generation");
        }
    }

    public static FileParseRemoteStageDispatchJobPayload from(AsyncJob job) {
        Map<String, Object> values = job.payload();
        Long receiptId = LongValueContract.positiveString(values.get("receiptId"), "receiptId");
        if (job.executionScope() != ExecutionScope.APP || !JOB_TYPE.equals(job.jobType())
                || !BIZ_TYPE.equals(job.bizType()) || !receiptId.toString().equals(job.bizId())) {
            throw new IllegalArgumentException("remote stage dispatch must match its App scoped receipt business reference");
        }
        if (!(values.get("invocationCode") instanceof String invocationCode)
                || !(values.get("stageCode") instanceof String stageCode)) {
            throw new IllegalArgumentException("remote stage dispatch invocationCode and stageCode must be strings");
        }
        return new FileParseRemoteStageDispatchJobPayload(
                LongValueContract.positiveString(values.get("requestId"), "requestId"),
                LongValueContract.positiveString(values.get("parentAsyncJobId"), "parentAsyncJobId"), receiptId,
                invocationCode, FileParseStageCode.valueOf(stageCode),
                positiveCounter(values.get("stageOrder"), "stageOrder"),
                positiveCounter(values.get("stageAttempt"), "stageAttempt"),
                positiveCounter(values.get("jobAttempt"), "jobAttempt"));
    }

    public static FileParseRemoteStageDispatchJobPayload of(FileParseStageReceiptSnapshot receipt) {
        return new FileParseRemoteStageDispatchJobPayload(receipt.requestId(), receipt.asyncJobId(), receipt.receiptId(),
                receipt.invocationCode(), receipt.stageCode(), receipt.stageOrder(), receipt.stageAttempt(), receipt.jobAttempt());
    }

    public void requireReceipt(FileParseStageReceiptSnapshot receipt, Long tenantId, Long sourceAppId) {
        if (!tenantId.equals(receipt.tenantId()) || !sourceAppId.equals(receipt.sourceAppId())
                || !equals(of(receipt))) {
            throw new IllegalArgumentException("remote dispatch payload does not match its persisted receipt generation");
        }
    }

    public Map<String, Object> toMap() {
        return Map.of("requestId", requestId.toString(), "parentAsyncJobId", parentAsyncJobId.toString(),
                "receiptId", receiptId.toString(), "invocationCode", invocationCode, "stageCode", stageCode.name(),
                "stageOrder", stageOrder, "stageAttempt", stageAttempt, "jobAttempt", jobAttempt);
    }

    private static int positiveCounter(Object value, String name) {
        long counter = LongValueContract.nonNegativeNumber(value, name);
        if (counter == 0 || counter > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(name + " must be a positive int");
        }
        return Math.toIntExact(counter);
    }
}
