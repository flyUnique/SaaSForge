package io.saasforge.fileparsing.application.delivery;

import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.asynctask.core.SubmitAsyncJobCommand;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.fileparsing.config.FileParseDeliveryProperties;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

public class FileParseCompletionDeliveryListener implements DomainEventListener {
    private final FileParseDeliverySubscriptionRegistry registry;
    private final FileParseDeliveryCredentials credentials;
    private final AsyncJobService jobs;
    private final AppContextResolver apps;
    private final FileParseDeliveryProperties properties;
    private final ObjectMapper mapper;
    private final FileParseCompletionFact.Kind eventKind;

    public FileParseCompletionDeliveryListener(FileParseDeliverySubscriptionRegistry registry, FileParseDeliveryCredentials credentials, AsyncJobService jobs,
            AppContextResolver apps, FileParseDeliveryProperties properties, ObjectMapper mapper) {
        this(registry, credentials, jobs, apps, properties, mapper, FileParseCompletionFact.Kind.CANDIDATE_READY);
    }
    public FileParseCompletionDeliveryListener(FileParseDeliverySubscriptionRegistry registry, FileParseDeliveryCredentials credentials, AsyncJobService jobs,
            AppContextResolver apps, FileParseDeliveryProperties properties, ObjectMapper mapper, FileParseCompletionFact.Kind eventKind) {
        this.credentials = Objects.requireNonNull(credentials);
        this.eventKind = Objects.requireNonNull(eventKind);
        this.registry = Objects.requireNonNull(registry); this.jobs = Objects.requireNonNull(jobs);
        this.apps = Objects.requireNonNull(apps); this.properties = Objects.requireNonNull(properties);
        this.mapper = Objects.requireNonNull(mapper);
    }
    @Override public String listenerName() { return "file-parsing-completion-delivery-" + eventKind.name().toLowerCase(java.util.Locale.ROOT); }
    @Override public String eventType() { return eventKind.eventType(); }
    @Override public boolean supports(String type) {
        return eventKind.eventType().equals(type);
    }
    @Override public EventDispatchMode dispatchMode() { return EventDispatchMode.MQ_ASYNC; }

    @Override @Transactional
    public void onEvent(EventEnvelope envelope) {
        if (!supports(envelope.eventType())) { return; }
        var context = StandardEventContext.from(envelope.context(), apps);
        var kind = FileParseCompletionFact.Kind.fromEventType(envelope.eventType());
        for (var subscription : registry.subscriptions(context.sourceAppId(), context.tenantId())) {
            if (!subscription.appId().equals(context.sourceAppId()) || !subscription.tenantId().equals(context.tenantId())) {
                throw new IllegalArgumentException("subscription registry scope mismatch");
            }
            var payload = FileParseDeliveryJobPayload.fromEvent(envelope, subscription.code(), apps, mapper);
            if (matchingJobExists(payload, context, envelope.aggregateId(), subscription.id())) continue;
            var accepted = credentials.admit(subscription, kind);
            // An earlier admission may have committed while this listener waited for the owner lock.
            if (matchingJobExists(payload, context, envelope.aggregateId(), subscription.id()) || accepted.isEmpty()) continue;
            if (payload.canonicalBody().getBytes(StandardCharsets.UTF_8).length > properties.getMaxBodyBytes()) {
                throw new IllegalArgumentException("file parse completion body too large");
            }
            var winner = jobs.submitOrGet(new SubmitAsyncJobCommand(context.tenantId(), context.sourceAppId(),
                    FileParseDeliveryJobPayload.JOB_TYPE, FileParseDeliveryJobPayload.BIZ_TYPE,
                    envelope.aggregateId(), payload.accepted(accepted.orElseThrow()).toMap(), properties.getMaxAttempts(),
                    payload.idempotencyKey(),
                    AsyncJobTriggerMode.SCHEDULED, 0, properties.getRequestTimeout().plusSeconds(5), null, true),
                    AsyncJobRequester.system());
            payload.requireMatchingJob(winner, context, envelope.aggregateId(), subscription.id(), mapper);
        }
    }

    private boolean matchingJobExists(FileParseDeliveryJobPayload payload, StandardEventContext context,
            String businessId, Long subscriptionId) {
        var existing = jobs.findByIdempotencyKey(ExecutionScope.APP, context.tenantId(), context.sourceAppId(),
                payload.idempotencyKey());
        existing.ifPresent(job -> payload.requireMatchingJob(job, context, businessId, subscriptionId, mapper));
        return existing.isPresent();
    }
}
