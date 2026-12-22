package io.saasforge.iam.core.directory;

import io.saasforge.event.model.DomainEvent;

import java.util.Map;

public record ExternalIdentityStateChanged(Long identityId, String sourceCode) implements DomainEvent {
    public static final String EVENT_TYPE = "iam.external-identity.state-changed";
    public String eventType() { return EVENT_TYPE; }
    public String aggregateType() { return "sys_user_external_identity"; }
    public String aggregateId() { return identityId.toString(); }
    public Map<String, Object> payload() { return Map.of("externalIdentityId", identityId.toString(), "sourceCode", sourceCode); }
}
