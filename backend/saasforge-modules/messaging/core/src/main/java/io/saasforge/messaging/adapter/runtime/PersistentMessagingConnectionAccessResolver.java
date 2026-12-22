package io.saasforge.messaging.adapter.runtime;

import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageEnvelope;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.ResolvedMessageTarget;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.messaging.port.config.MessagingConnectionAccessResolver;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingManagedCredentialPort;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.metadata.MetadataScope;

import java.util.Objects;

public final class PersistentMessagingConnectionAccessResolver implements MessagingConnectionAccessResolver {
    private final MessagingTargetResolver targets;
    private final MessagingConnectionRepository connections;
    private final MessagingSubscriptionCatalog catalog;
    private final MessagingManagedCredentialPort managed;

    public PersistentMessagingConnectionAccessResolver(MessagingTargetResolver targets, MessagingConnectionRepository connections,
            MessagingSubscriptionCatalog catalog, MessagingManagedCredentialPort managed) {
        this.targets = Objects.requireNonNull(targets);
        this.connections = Objects.requireNonNull(connections);
        this.catalog = catalog;
        this.managed = managed;
    }

    @Override
    public ConnectionAccess resolve(ResolvedMessageTarget target, MessageEnvelope envelope) {
        requireCurrent(target, envelope);
        var revision = revision(target);
        if (managed != null && managed.manages(revision.settings())) {
            return managed.access(revision, new MessagingManagedCredentialPort.Send(envelope));
        }
        return anonymousAccess(revision, () -> requireCurrent(target, envelope));
    }

    @Override
    public ConnectionAccess resolveSubscription(MessagingNodeIdentity node, ResolvedSubscription subscription) {
        requireSubscription(node, subscription);
        var revision = revision(subscription.target());
        if (managed != null && managed.manages(revision.settings())) {
            return managed.access(revision, new MessagingManagedCredentialPort.Subscribe(node, subscription));
        }
        return anonymousAccess(revision, () -> requireSubscription(node, subscription));
    }

    @Override
    public void admitFrame(MessagingNodeIdentity node, ResolvedSubscription subscription, ConnectionAccess receiving,
            MessageEnvelope envelope) {
        receiving.requireSubscription(subscription);
        var owner = subscription.root().owner();
        if (managed == null || !managed.manages(receiving.settings())) {
            receiving.admit();
            return;
        }
        if (owner.scope() == MetadataScope.APP && !owner.appId().equals(envelope.sourceAppId())) {
            // The dispatcher accounts for a foreign App frame without a credential-use fact for it.
            receiving.checkGeneration().run();
            return;
        }
        var current = managed.access(revision(subscription.target()),
                new MessagingManagedCredentialPort.Frame(node, subscription, envelope));
        if (!current.key().equals(receiving.key())) throw MessagingConfigurationErrors.conflict();
        current.admit();
    }

    private MessagingConnectionRevision revision(ResolvedMessageTarget target) {
        return connections.findRevision(target.connectionOwner(), target.reference().connectionRevisionId())
                .filter(value -> value.connectionId().equals(target.reference().connectionId())
                        && value.settings().equals(target.settings()))
                .orElseThrow(MessagingConfigurationErrors::unavailable);
    }

    private ConnectionAccess anonymousAccess(MessagingConnectionRevision revision, Runnable check) {
        if (revision.settings().credentialKind() != MessagingCredentialKind.NONE) {
            throw MessagingConfigurationErrors.unavailable();
        }
        return new ConnectionAccess(revision.connectionId(), revision.id(), revision.owner(), revision.settings(), () -> {
            check.run();
            return BrokerCredentials.none();
        });
    }

    private void requireSubscription(MessagingNodeIdentity node, ResolvedSubscription source) {
        if (catalog == null) throw new IllegalStateException("durable subscription catalog required");
        var root = catalog.current(node, source.root().owner(), source.root().id()).orElseThrow(MessagingConfigurationErrors::unavailable);
        var current = catalog.resolve(node, root);
        if (!source.revision().id().equals(current.revision().id()) || !source.target().equals(current.target())) {
            throw MessagingConfigurationErrors.unavailable();
        }
    }

    private void requireCurrent(ResolvedMessageTarget target, MessageEnvelope envelope) {
        if (!target.reference().equals(envelope.target())
                || !target.equals(targets.restore(envelope.executionScope(), envelope.tenantId(), envelope.sourceAppId(), target.reference()))) {
            throw MessagingConfigurationErrors.forbidden();
        }
    }
}
