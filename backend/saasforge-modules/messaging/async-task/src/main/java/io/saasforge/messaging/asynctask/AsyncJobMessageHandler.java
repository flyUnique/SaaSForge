package io.saasforge.messaging.asynctask;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobWorker;
import io.saasforge.asynctask.port.AsyncJobExecutionDispatcher;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.port.MessageHandler;
import io.saasforge.messaging.port.MessageFrameProvenance;

import java.util.Objects;

public final class AsyncJobMessageHandler implements MessageHandler, MessageFrameProvenance {

    private static final String CONSUMER_CODE = "async-job";

    private final AsyncJobWorker worker;
    private final ObjectMapper objectMapper;
    private final AsyncJobExecutionDispatcher executionDispatcher;

    private final io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService targets;
    public AsyncJobMessageHandler(AsyncJobWorker worker,ObjectMapper objectMapper,
            io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService targets,AsyncJobExecutionDispatcher executionDispatcher) {
        this.worker=Objects.requireNonNull(worker);this.objectMapper=Objects.requireNonNull(objectMapper);
        this.targets=Objects.requireNonNull(targets);this.executionDispatcher=executionDispatcher;
    }

    @Override
    public String consumerCode() {
        return CONSUMER_CODE;
    }

    @Override
    public String channelCode() {
        return MessagingAsyncJobMessagePublisher.CHANNEL_CODE;
    }

    @Override
    public void handle(MessageEnvelope envelope) {
        var job = verifiedJob(envelope);
        Long jobId = job.jobId();
        if (executionDispatcher != null && executionDispatcher.supportsSpecializedExecution(job)) {
            executionDispatcher.tryExecute(job, () -> worker.runById(jobId));
            return;
        }
        worker.runById(jobId);
    }

    @Override
    public void requireProvenance(MessageEnvelope envelope) {
        verifiedJob(envelope);
    }

    private AsyncJob verifiedJob(MessageEnvelope envelope) {
        AsyncJobMessagingPayload payload = deserialize(Objects.requireNonNull(envelope, "envelope must not be null"));
        Long jobId;
        try {
            jobId = Long.valueOf(payload.jobId());
        } catch (NumberFormatException invalid) {
            throw new MessageException("invalid async job message identity");
        }
        if (jobId <= 0 || !MessagingAsyncJobMessagePublisher.messageKey(jobId).equals(envelope.messageKey())) {
            throw new MessageException("async job message key does not match the payload");
        }
        var job = worker.findById(jobId)
                .orElseThrow(() -> new MessageException("async job referenced by message does not exist"));
        if (envelope.executionScope() != job.executionScope()
                || !Objects.equals(envelope.tenantId(), job.tenantId())
                || !Objects.equals(envelope.sourceAppId(), job.sourceAppId())) {
            throw new MessageException("async job scope does not match message context");
        }
        targets.requireMatches(job,envelope);
        return job;
    }

    private AsyncJobMessagingPayload deserialize(MessageEnvelope envelope) {
        try {
            return objectMapper.readValue(envelope.payload(), AsyncJobMessagingPayload.class);
        } catch (JacksonException exception) {
            throw new MessageException("failed to deserialize async job message", exception);
        }
    }
}
