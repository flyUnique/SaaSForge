package io.saasforge.fileparsing.application.delivery;

import io.saasforge.asynctask.core.AsyncJob;
import io.saasforge.asynctask.core.AsyncJobRequester;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.core.AsyncJobTriggerMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionEvent;
import io.saasforge.fileparsing.core.delivery.FileParseCompletionFact;
import io.saasforge.fileparsing.core.delivery.FileParseDeliverySubscription;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.ExecutionScope;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Durable payload contains only validated references. Endpoint and credential are resolved on every attempt. */
public record FileParseDeliveryJobPayload(String eventId, String eventType, String subscriptionCode,
        String canonicalBody, Admission admission) {
    public static final String JOB_TYPE = "FILE_PARSE_COMPLETION_DELIVERY";
    public static final String BIZ_TYPE = "FILE_PARSE_COMPLETION_DELIVERY";
    public static final String IDEMPOTENCY_PREFIX = "file-parse-delivery:";

    public record Admission(Long subscriptionId, long subscriptionVersion, String configurationDigest,
            Long bindingId, long bindingGeneration, Long credentialId, long credentialPolicyGeneration,
            long materialVersion) {
        public Admission {
            if (subscriptionId == null || subscriptionId <= 0 || subscriptionVersion < 0
                    || configurationDigest == null || !configurationDigest.matches("[0-9a-f]{64}")
                    || bindingId == null || bindingId <= 0 || bindingGeneration <= 0 || credentialId == null
                    || credentialId <= 0 || credentialPolicyGeneration <= 0 || materialVersion <= 0) {
                throw new IllegalArgumentException("invalid delivery admission");
            }
        }

        public boolean matches(FileParseDeliverySubscription subscription) {
            return subscriptionId.equals(subscription.id()) && subscriptionVersion == subscription.versionNo()
                    && configurationDigest.equals(subscription.definition().digest())
                    && bindingId.equals(subscription.bindingId());
        }
    }

    public Map<String, Object> toMap() {
        var accepted = java.util.Objects.requireNonNull(admission);
        return Map.ofEntries(Map.entry("eventId", eventId), Map.entry("eventType", eventType),
                Map.entry("subscriptionCode", subscriptionCode), Map.entry("canonicalBody", canonicalBody),
                Map.entry("subscriptionId", accepted.subscriptionId().toString()),
                Map.entry("subscriptionVersion", Long.toString(accepted.subscriptionVersion())),
                Map.entry("configurationDigest", accepted.configurationDigest()),
                Map.entry("bindingId", accepted.bindingId().toString()),
                Map.entry("bindingGeneration", Long.toString(accepted.bindingGeneration())),
                Map.entry("credentialId", accepted.credentialId().toString()),
                Map.entry("credentialPolicyGeneration", Long.toString(accepted.credentialPolicyGeneration())),
                Map.entry("materialVersion", Long.toString(accepted.materialVersion())));
    }

    public FileParseDeliveryJobPayload accepted(Admission accepted) {
        return new FileParseDeliveryJobPayload(eventId, eventType, subscriptionCode, canonicalBody, accepted);
    }

    public String idempotencyKey() {
        return IDEMPOTENCY_PREFIX + eventId + ":" + subscriptionCode;
    }

    void requireMatchingJob(AsyncJob job, StandardEventContext context, String businessId, Long subscriptionId,
            ObjectMapper mapper) {
        if (!isOwned(job) || !context.tenantId().equals(job.tenantId()) || !context.sourceAppId().equals(job.sourceAppId())
                || !businessId.equals(job.bizId()) || !idempotencyKey().equals(job.idempotencyKey())) {
            throw identityConflict();
        }
        var eventFields = Map.of("eventId", eventId, "eventType", eventType, "subscriptionCode", subscriptionCode,
                "canonicalBody", canonicalBody);
        if (!eventFields.entrySet().stream().allMatch(field -> field.getValue().equals(job.payload().get(field.getKey())))) {
            throw identityConflict();
        }
        // Terminal historical deliveries retain their original exact payload and idempotency identity.
        if (job.payload().equals(eventFields)) {
            if (!Set.of(AsyncJobStatus.SUCCEEDED, AsyncJobStatus.FAILED, AsyncJobStatus.CANCELLED, AsyncJobStatus.TIMEOUT)
                    .contains(job.status())) throw identityConflict();
            return;
        }
        try {
            var saved = fromJob(job, mapper);
            if (!subscriptionId.equals(saved.admission().subscriptionId())) throw identityConflict();
        } catch (RuntimeException invalid) {
            throw identityConflict();
        }
    }

    private static IllegalArgumentException identityConflict() {
        return new IllegalArgumentException("file parse delivery identity already used");
    }

    private static boolean isOwned(AsyncJob job) {
        return job.executionScope() == ExecutionScope.APP && JOB_TYPE.equals(job.jobType()) && BIZ_TYPE.equals(job.bizType())
                && job.triggerMode() == AsyncJobTriggerMode.SCHEDULED && job.triggerReference() == null
                && AsyncJobRequester.system().equals(job.requestedBy());
    }

    public static FileParseDeliveryJobPayload fromEvent(EventEnvelope envelope, String subscriptionCode,
            AppContextResolver apps, ObjectMapper mapper) {
        StandardEventContext context = StandardEventContext.from(envelope.context(), apps);
        Map<String, Object> payload = envelope.payload();
        requireOptionalScope(payload, "sourceAppId", context.sourceAppId());
        requireOptionalScope(payload, "tenantId", context.tenantId());
        FileParseCompletionFact fact = fact(payload, context.tenantId(), context.sourceAppId(), envelope.eventType());
        if (envelope.schemaVersion() != 1 || !FileParseCompletionEvent.AGGREGATE_TYPE.equals(envelope.aggregateType())
                || !fact.scope().requestId().toString().equals(envelope.aggregateId())) {
            throw new IllegalArgumentException("invalid file parse completion envelope");
        }
        return create(envelope.eventId(), envelope.eventType(), subscriptionCode, fact, mapper);
    }

    public static FileParseDeliveryJobPayload fromJob(AsyncJob job, ObjectMapper mapper) {
        if (!isOwned(job)) {
            throw new IllegalArgumentException("invalid delivery job identity");
        }
        String body = text(job.payload(), "canonicalBody");
        if (body.length() > 65536) { throw new IllegalArgumentException("delivery body too large"); }
        JsonNode node = mapper.readTree(body);
        if (!node.isObject()) { throw new IllegalArgumentException("invalid delivery body"); }
        Map<String, Object> values = new LinkedHashMap<>();
        node.properties().forEach(entry -> values.put(entry.getKey(), entry.getValue().isTextual()
                ? entry.getValue().textValue() : entry.getValue().toString()));
        if (!job.sourceAppId().toString().equals(values.get("sourceAppId"))
                || !job.tenantId().toString().equals(values.get("tenantId"))
                || !job.bizId().equals(values.get("requestId")) || !"1".equals(values.get("schemaVersion"))) {
            throw new IllegalArgumentException("delivery body scope mismatch");
        }
        String eventId = text(job.payload(), "eventId");
        String eventType = text(job.payload(), "eventType");
        if (!eventId.equals(values.get("eventId")) || !eventType.equals(values.get("eventType"))) {
            throw new IllegalArgumentException("delivery body event mismatch");
        }
        var result = create(eventId, eventType, text(job.payload(), "subscriptionCode"),
                fact(values, job.tenantId(), job.sourceAppId(), eventType), mapper);
        var fields = job.payload();
        result = result.accepted(new Admission(positive(fields, "subscriptionId", true),
                LongValueContract.nonNegativeString(fields.get("subscriptionVersion"), "subscriptionVersion"),
                text(fields, "configurationDigest"), positive(fields, "bindingId", true),
                positive(fields, "bindingGeneration", true), positive(fields, "credentialId", true),
                positive(fields, "credentialPolicyGeneration", true), positive(fields, "materialVersion", true)));
        if (!result.canonicalBody().equals(body) || !fields.equals(result.toMap())
                || !result.idempotencyKey().equals(job.idempotencyKey())) {
            throw new IllegalArgumentException("invalid delivery body fields");
        }
        return result;
    }

    private static FileParseDeliveryJobPayload create(String eventId, String eventType, String subscriptionCode,
            FileParseCompletionFact fact, ObjectMapper mapper) {
        FileParseCompletionFact.requireSafeReference(eventId);
        if (eventId.length() > 80) { throw new IllegalArgumentException("completion event identity too long"); }
        if (subscriptionCode == null || !subscriptionCode.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}")) {
            throw new IllegalArgumentException("invalid subscription code");
        }
        Map<String, Object> body = new LinkedHashMap<>(new FileParseCompletionEvent(fact).payload());
        body.put("eventId", eventId);
        body.put("eventType", eventType);
        body.put("schemaVersion", 1);
        body.put("tenantId", fact.scope().tenantId().toString());
        body.put("sourceAppId", fact.scope().sourceAppId().toString());
        return new FileParseDeliveryJobPayload(eventId, eventType, subscriptionCode,
                CanonicalJson.toCanonicalString(mapper.valueToTree(body)), null);
    }

    private static FileParseCompletionFact fact(Map<String, Object> payload, Long tenantId, Long appId, String type) {
        return new FileParseCompletionFact(new FileParseExecutionScope(tenantId, appId, positive(payload, "requestId", true)),
                FileParseCompletionFact.Kind.fromEventType(type), positive(payload, "resultId", false),
                positive(payload, "candidateItemId", false), positive(payload, "reviewId", false),
                optionalText(payload, "resultDigest"), text(payload, "status"), Instant.parse(text(payload, "occurredAt")),
                text(payload, "executionReference"), null);
    }
    private static void requireOptionalScope(Map<String, Object> payload, String key, Long expected) {
        if (payload.containsKey(key) && !expected.toString().equals(payload.get(key))) {
            throw new IllegalArgumentException("completion payload scope mismatch");
        }
    }
    private static Long positive(Map<String, Object> values, String key, boolean required) {
        String value = required ? text(values, key) : optionalText(values, key);
        if (value == null) { return null; }
        if (!value.matches("[1-9][0-9]{0,18}")) { throw new IllegalArgumentException("invalid completion identity"); }
        return Long.valueOf(value);
    }
    private static String optionalText(Map<String, Object> values, String key) {
        if (!values.containsKey(key)) { return null; }
        return text(values, key);
    }
    private static String text(Map<String, Object> values, String key) {
        if (!(values.get(key) instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("invalid delivery reference");
        }
        return text;
    }
}
