package io.saasforge.app.iam.directory;

import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.event.listener.DomainEventListener;
import io.saasforge.event.model.EventDispatchMode;
import io.saasforge.event.model.EventEnvelope;
import io.saasforge.event.model.StandardEventContext;
import io.saasforge.iam.core.directory.ExternalIdentityStateChanged;
import io.saasforge.iam.port.directory.ExternalIdentityRepository;
import io.saasforge.security.AppContextResolver;
import java.util.Objects;

/** Runs in the identity mutation transaction, so rebinding cannot resurrect its old sessions. */
public final class ExternalIdentitySessionListener implements DomainEventListener {
    private final RefreshSessionService sessions;
    private final ExternalIdentityRepository identities;
    private final AppContextResolver apps;
    public ExternalIdentitySessionListener(RefreshSessionService sessions, ExternalIdentityRepository identities, AppContextResolver apps) {
        this.sessions = Objects.requireNonNull(sessions); this.identities = Objects.requireNonNull(identities); this.apps = Objects.requireNonNull(apps);
    }
    public String listenerName() { return "iam-external-identity-session-revocation"; }
    public String eventType() { return ExternalIdentityStateChanged.EVENT_TYPE; }
    public EventDispatchMode dispatchMode() { return EventDispatchMode.SYNC_IN_TX; }
    public void onEvent(EventEnvelope envelope) {
        Long identityId = InternalIdStrings.requirePositive(Objects.toString(envelope.payload().get("externalIdentityId"), null));
        String sourceCode = Objects.toString(envelope.payload().get("sourceCode"), null);
        var context = StandardEventContext.from(envelope.context(), apps);
        var identity = identities.findById(context.tenantId(), identityId).orElseThrow();
        if (!identity.sourceKey().sourceCode().equals(sourceCode)) { throw new IllegalArgumentException("External identity event source mismatch"); }
        sessions.revokeExternalIdentityGlobally(sourceCode, identityId, identity.authenticationVersion(), "event:" + envelope.eventId());
    }
}
