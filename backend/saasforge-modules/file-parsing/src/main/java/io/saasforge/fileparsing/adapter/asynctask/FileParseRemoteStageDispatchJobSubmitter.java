package io.saasforge.fileparsing.adapter.asynctask;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageDispatchSubmitter;
import io.saasforge.fileparsing.application.pipeline.FileParseRemoteStageDispatchJobPayload;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;

import java.util.Objects;

public class FileParseRemoteStageDispatchJobSubmitter implements FileParseRemoteStageDispatchSubmitter {

    public static final String BIZ_TYPE = FileParseRemoteStageDispatchJobPayload.BIZ_TYPE;

    private final AsyncJobService asyncJobService;
    private final FileParsingProperties.RemoteDispatch properties;

    public FileParseRemoteStageDispatchJobSubmitter(
            AsyncJobService asyncJobService,
            FileParsingProperties properties
    ) {
        this.asyncJobService = Objects.requireNonNull(asyncJobService, "asyncJobService must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null").getRemoteDispatch();
    }

    @Override
    public void submit(AsyncJob sourceJob, FileParseStageReceiptSnapshot receipt) {
        AsyncJob requiredSourceJob = Objects.requireNonNull(sourceJob, "sourceJob must not be null");
        FileParseStageReceiptSnapshot requiredReceipt = Objects.requireNonNull(receipt, "receipt must not be null");
        requireReceiptMatchesSourceJob(requiredSourceJob, requiredReceipt);
        if (!properties.isEnabled()) {
            return;
        }
        asyncJobService.submitOrGet(new SubmitAsyncJobCommand(
                requiredReceipt.tenantId(),
                requiredReceipt.sourceAppId(),
                FileParseRemoteStageDispatchAsyncJobHandler.JOB_TYPE,
                BIZ_TYPE,
                requiredReceipt.receiptId().toString(),
                FileParseRemoteStageDispatchJobPayload.of(requiredReceipt).toMap(),
                properties.getMaxAttempts(),
                idempotencyKey(requiredReceipt),
                properties.getTriggerMode(),
                requiredSourceJob.priority(),
                properties.getTimeout()
        ), new AsyncJobRequester(
                requiredSourceJob.requestedBy().actorType(),
                requiredSourceJob.requestedBy().actorId()
        ));
    }

    private static void requireReceiptMatchesSourceJob(
            AsyncJob sourceJob,
            FileParseStageReceiptSnapshot receipt
    ) {
        if (!sourceJob.tenantId().equals(receipt.tenantId())
                || !sourceJob.sourceAppId().equals(receipt.sourceAppId())
                || !sourceJob.jobId().equals(receipt.asyncJobId())
                || Math.max(1, sourceJob.attempts()) != receipt.jobAttempt()) {
            throw new IllegalStateException("file parse stage receipt does not match source async job");
        }
    }

    private static String idempotencyKey(FileParseStageReceiptSnapshot receipt) {
        return "file-parsing:remote-dispatch:" + receipt.sourceAppId() + ":" + receipt.receiptId();
    }
}
