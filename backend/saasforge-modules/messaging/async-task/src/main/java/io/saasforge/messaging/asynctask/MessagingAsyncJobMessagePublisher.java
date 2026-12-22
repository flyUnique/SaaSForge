package io.saasforge.messaging.asynctask;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.port.AsyncJobMessagePublisher;
import io.saasforge.messaging.core.MessageException;
import io.saasforge.messaging.core.MessagePublishCommand;
import io.saasforge.messaging.port.MessagePublisher;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.Objects;

public final class MessagingAsyncJobMessagePublisher implements AsyncJobMessagePublisher {

    static final String CHANNEL_CODE = "async-job";

    private final MessagePublisher messagePublisher;
    private final ObjectMapper objectMapper;
    private final io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService targets;
    private final org.springframework.transaction.support.TransactionOperations admissionTransaction;

    public MessagingAsyncJobMessagePublisher(MessagePublisher messagePublisher, ObjectMapper objectMapper,
            io.saasforge.messaging.asynctask.core.AsyncJobTargetBindingService targets,
            org.springframework.transaction.support.TransactionOperations admissionTransaction) {
        this.messagePublisher = Objects.requireNonNull(messagePublisher, "messagePublisher must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.targets=Objects.requireNonNull(targets);this.admissionTransaction=Objects.requireNonNull(admissionTransaction);
    }

    static String messageKey(Long jobId) { return CHANNEL_CODE+":"+jobId; }

    @Override public void admit(io.saasforge.asynctask.core.AsyncJobAdmission admission) { targets.accept(admission); }

    @Override public void publish(AsyncJob job) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) publishNow(job);
        else admissionTransaction.executeWithoutResult(status -> publishNow(job));
    }
    private void publishNow(AsyncJob job) {
        var target=targets.restore(Objects.requireNonNull(job));
        messagePublisher.publishRequired(new MessagePublishCommand(job.executionScope(),CHANNEL_CODE,messageKey(job.jobId()),job.tenantId(),job.sourceAppId(),
                job.traceId(),Map.of("messageType",CHANNEL_CODE),serialize(job),new io.saasforge.messaging.core.MessageTargetSelector.AdmittedTarget(target.reference())));
    }

    private String serialize(AsyncJob job) {
        try {
            return objectMapper.writeValueAsString(new AsyncJobMessagingPayload(String.valueOf(job.jobId())));
        } catch (JacksonException exception) {
            throw new MessageException("failed to serialize async job message", exception);
        }
    }
}
