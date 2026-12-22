package io.saasforge.credential.core.model;

import io.saasforge.security.SecurityContext;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;

/** Constructed only by trusted entry adapters; never deserialized from a public request. */
public record CredentialUseContext(CredentialScope scope, CredentialScope consumerScope, CredentialConsumerRef consumer,
        String purpose, URI target, Instant deadline, CredentialExecution execution, long consumerVersion,
        CredentialConsumerPolicy consumerPolicy, Long bindingGeneration) {
    /** The tenant HTTP path keeps the actual request URI and the existing consumer CAS. */
    public CredentialUseContext(SecurityContext securityContext, CredentialConsumerRef consumer, String purpose,
            URI target, Instant deadline, String executionReference, long consumerVersion) {
        this(new CredentialScope(securityContext.appId(), securityContext.tenantId()),
                new CredentialScope(securityContext.appId(), securityContext.tenantId()), consumer, purpose,
                target, deadline, new CredentialExecution.App(securityContext, executionReference), consumerVersion, null, null);
    }

    public CredentialUseContext(CredentialScope scope, CredentialScope consumerScope, CredentialConsumerRef consumer,
            String purpose, CredentialConsumerPolicy consumerPolicy, Instant deadline, CredentialExecution execution,
            long bindingGeneration) {
        this(scope, consumerScope, consumer, purpose, null, deadline, execution,
                consumerPolicy.revision(), consumerPolicy, bindingGeneration);
    }

    public CredentialUseContext {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(consumerScope);
        Objects.requireNonNull(consumer);
        Objects.requireNonNull(deadline);
        Objects.requireNonNull(execution);
        if (purpose == null || !purpose.matches("[A-Z][A-Z0-9_]{0,31}")) {
            throw new IllegalArgumentException("CREDENTIAL_PURPOSE_INVALID");
        }
        if (consumerVersion < 0) throw new IllegalArgumentException("CREDENTIAL_CONSUMER_VERSION_INVALID");
        if (consumerPolicy == null) {
            if (!(execution instanceof CredentialExecution.App app) || !scope.equals(consumerScope)
                    || !scope.equals(new CredentialScope(app.sourceAppId(), app.tenantId())) || bindingGeneration != null) {
                throw new IllegalArgumentException("CREDENTIAL_LEGACY_USE_INVALID");
            }
            CredentialTarget.https(target);
        } else if (target != null || consumerVersion != consumerPolicy.revision() || bindingGeneration == null
                || bindingGeneration <= 0) {
            throw new IllegalArgumentException("CREDENTIAL_SCOPED_USE_INVALID");
        }
    }

    public CredentialTarget credentialTarget() {
        return scoped() ? consumerPolicy.target() : CredentialTarget.https(target);
    }

    public String executionReference() { return execution.reference(); }

    public boolean scoped() { return consumerPolicy != null; }

    public SecurityContext securityContext() {
        return execution instanceof CredentialExecution.App app ? app.securityContext() : null;
    }

    @Override public String toString() { return "CredentialUseContext[scope=" + scope + ", consumer=" + consumer + "]"; }
}
