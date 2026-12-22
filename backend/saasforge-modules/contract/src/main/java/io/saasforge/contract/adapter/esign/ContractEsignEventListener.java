package io.saasforge.contract.adapter.esign;

import io.saasforge.common.json.LongValueContract;
import io.saasforge.contract.application.ContractApplicationService;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ContractEsignEventListener implements DomainEventListener {

    public static final String LISTENER_NAME = "contract.esign-events";

    private final ContractSigningApplicationService signingService;
    private final AppContextResolver appContextResolver;

    public ContractEsignEventListener(
            ContractSigningApplicationService signingService,
            AppContextResolver appContextResolver
    ) {
        this.signingService = Objects.requireNonNull(signingService, "signingService");
        this.appContextResolver = Objects.requireNonNull(appContextResolver, "appContextResolver");
    }

    @Override
    public String listenerName() {
        return LISTENER_NAME;
    }

    @Override
    public String eventType() {
        return WILDCARD_EVENT_TYPE;
    }

    @Override
    public EventDispatchMode dispatchMode() {
        return EventDispatchMode.SYNC_IN_TX;
    }

    @Override
    public void onEvent(EventEnvelope envelope) {
        Objects.requireNonNull(envelope, "envelope must not be null");
        if (!supported(envelope.eventType())) {
            return;
        }
        Map<String, Object> payload = envelope.payload();
        if (!ContractApplicationService.INSTANCE_BIZ_TYPE.equals(optionalText(payload, "bizType"))) {
            return;
        }
        Long contractId = LongValueContract.positiveString(payload.get("bizId"), "esign event bizId");
        long flowId = LongValueContract.nonNegativeNumber(payload.get("flowId"), "esign event flowId");
        if (flowId == 0) {
            throw new IllegalArgumentException("esign event flowId must be positive");
        }
        if (!"esign_flow".equals(envelope.aggregateType())
                || !Long.toString(flowId).equals(envelope.aggregateId())) {
            throw new IllegalArgumentException("esign event aggregate must match flowId");
        }
        SecurityContext context = systemContext(envelope);
        switch (envelope.eventType()) {
            case "esign.signer.sign-url-ready" -> signingService.markSignerSignUrlReady(
                    context, contractId, flowId, text(payload, "signerKey"), text(payload, "signUrl"),
                    instant(payload, "signUrlExpiresAt")
            );
            case "esign.signer.signed" -> signingService.markSignerSigned(
                    context, contractId, flowId, text(payload, "signerKey"), instant(payload, "signedAt")
            );
            case "esign.flow.completed" -> signingService.markSigned(
                    context, contractId, flowId, null, instant(payload, "completedAt")
            );
            case "esign.flow.archived" -> signingService.markSigned(
                    context, contractId, flowId, text(payload, "signedFileCode"), instant(payload, "archivedAt")
            );
            case "esign.flow.rejected" -> signingService.markSignRejected(
                    context, contractId, flowId, optionalText(payload, "rejectedSignerKey"),
                    optionalText(payload, "rejectReason"), instant(payload, "rejectedAt")
            );
            case "esign.flow.expired" -> signingService.markSignExpired(
                    context, contractId, flowId, instant(payload, "expiresAt")
            );
            case "esign.flow.cancelled" -> signingService.markCancelled(
                    context, contractId, flowId, instant(payload, "cancelledAt")
            );
            case "esign.flow.failed" -> signingService.markSigningAttemptFailed(
                    context, contractId, flowId, optionalText(payload, "lastError")
            );
            default -> {
            }
        }
    }

    private static boolean supported(String eventType) {
        return Set.of(
                "esign.signer.sign-url-ready", "esign.signer.signed", "esign.flow.completed",
                "esign.flow.archived", "esign.flow.rejected", "esign.flow.expired", "esign.flow.cancelled",
                "esign.flow.failed"
        ).contains(eventType);
    }

    private SecurityContext systemContext(EventEnvelope envelope) {
        StandardEventContext eventContext = StandardEventContext.from(envelope.context(), appContextResolver);
        Long tenantId = eventContext.tenantId();
        String eventId = envelope.eventId();
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("event id must not be blank");
        }
        return SecurityContext.systemExecution(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant " + tenantId, 0L),
                eventContext.sourceAppContext(),
                eventContext.traceId() == null ? "trace-contract-esign" : eventContext.traceId(),
                "event:" + eventId
        );
    }

    private static String text(Map<String, Object> payload, String key) {
        String value = optionalText(payload, key);
        if (value == null) {
            throw new IllegalArgumentException("esign event " + key + " must not be blank");
        }
        return value;
    }

    private static String optionalText(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    private static Instant instant(Map<String, Object> payload, String key) {
        Object value = payload.get(key);
        if (value instanceof Instant instant) return instant;
        if (value instanceof String text && !text.isBlank()) return Instant.parse(text);
        throw new IllegalArgumentException("esign event " + key + " must be an instant");
    }
}
