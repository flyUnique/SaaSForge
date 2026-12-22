package io.saasforge.app.im.security;

import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.im.channel.ImBindingProofVerifier;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.iam.application.IamAuthenticationException;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImChannel;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.port.ImIdentityPort;
import io.saasforge.im.port.ImVerifiedBindingProof;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Opaque persisted Agent snapshots restore current IAM authority through the actual bearer session. */
public final class ImIdentityAdapter implements ImIdentityPort {
    private final ImIdentitySnapshotStore store;
    private final AgentCurrentSecurityContextResolver resolver;
    private final ImBindingProofVerifier proofs;
    private final AgentRunIdentitySnapshotFactory snapshots = new AgentRunIdentitySnapshotFactory();

    public ImIdentityAdapter(ImIdentitySnapshotStore store, AgentCurrentSecurityContextResolver resolver,
                             ImBindingProofVerifier proofs) {
        this.store = Objects.requireNonNull(store);
        this.resolver = Objects.requireNonNull(resolver);
        this.proofs = Objects.requireNonNull(proofs);
    }

    @Override
    public ImExecutionIdentity capture(SecurityContext context) {
        ImActor actor = ImActor.from(context);
        SecurityContext current = resolve(snapshots.snapshot(context));
        ImRules.require(actor.equals(ImActor.from(current)), "IM_IDENTITY_MISMATCH");
        return new ImExecutionIdentity(store.save(snapshots.snapshot(current)), actor.scope(), actor.principalId(), actor.sessionId());
    }

    @Override
    public SecurityContext validate(ImExecutionIdentity identity) {
        AgentRunIdentitySnapshot snapshot = store.load(Objects.requireNonNull(identity));
        ImRules.require(snapshot != null && snapshot.sourceAppId().equals(identity.scope().sourceAppId())
                && snapshot.tenantId().equals(identity.scope().tenantId()) && snapshot.principalId().equals(identity.principalId())
                && snapshot.sessionId().equals(identity.sessionId()), "IM_IDENTITY_UNAVAILABLE");
        SecurityContext current = resolve(snapshot);
        identity.matches(ImActor.from(current));
        return current;
    }

    private SecurityContext resolve(AgentRunIdentitySnapshot snapshot) {
        try {
            return resolver.resolve(snapshot);
        } catch (AgentIdentityUnavailableException failure) {
            Throwable cause = failure.getCause();
            if (cause == null || cause instanceof RefreshSessionException || cause instanceof IamAuthenticationException
                    || cause instanceof IamTenantAccessDeniedException) {
                throw new ImException("IM_IDENTITY_UNAVAILABLE");
            }
            // The existing resolver wraps all runtime failures. Only typed denials prove revocation.
            if (cause instanceof RuntimeException runtime) { throw runtime; }
            throw new IllegalStateException("IM_IDENTITY_LOOKUP_UNAVAILABLE", failure);
        }
    }

    @Override
    public ImVerifiedBindingProof verifyBinding(SecurityContext context, ImChannel channel, String externalSubject, String proof) {
        ImActor.from(context);
        return proofs.verify(context, channel, externalSubject, proof);
    }
}
