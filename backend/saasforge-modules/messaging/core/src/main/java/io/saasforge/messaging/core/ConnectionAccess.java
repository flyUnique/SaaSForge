package io.saasforge.messaging.core;

import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import io.saasforge.metadata.MetadataOwner;

import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/** The SDK sees material only inside a bounded use callback. The generation contains no secret. */
public record ConnectionAccess(Key key, BrokerConnectionSettings settings, MaterialLease lease, Runnable checkGeneration,
                               MaterialLease managementLease) {
    public ConnectionAccess(Key key, BrokerConnectionSettings settings, MaterialLease lease, Runnable checkGeneration) {
        this(key, settings, lease, checkGeneration, null);
    }
    public ConnectionAccess {
        Objects.requireNonNull(key);
        Objects.requireNonNull(settings);
        Objects.requireNonNull(lease);
        Objects.requireNonNull(checkGeneration);
    }

    /** Local protocol fixtures and protocols awaiting the managed credential cutover. */
    public ConnectionAccess(Long connectionId, Long revisionId, MetadataOwner owner, BrokerConnectionSettings settings,
            Supplier<BrokerCredentials> material) {
        this(new Key(owner, connectionId, revisionId, null), settings, new MaterialLease() {
            @Override public <T> T withMaterial(Function<BrokerCredentials, T> use) { return use.apply(material.get()); }
            @Override public void admit() { material.get(); }
        }, () -> { });
    }

    public Long connectionId() { return key.connectionId(); }
    public Long revisionId() { return key.revisionId(); }
    public MetadataOwner owner() { return key.owner(); }

    public <T> T withMaterial(Function<BrokerCredentials, T> use) { return lease.withMaterial(use); }

    public void admit() { lease.admit(); }

    public <T> T withManagementMaterial(Function<BrokerCredentials, T> use) {
        if (managementLease == null) throw new IllegalStateException("RabbitMQ management credential binding required");
        return managementLease.withMaterial(use);
    }

    public void requireSubscription(ResolvedSubscription subscription) {
        Objects.requireNonNull(subscription, "subscription required");
        var target = subscription.target();
        if (!connectionId().equals(target.reference().connectionId()) || !revisionId().equals(target.reference().connectionRevisionId())
                || !owner().equals(target.connectionOwner()) || !settings.equals(target.settings())) {
            throw new IllegalArgumentException("subscription does not match the actual connection revision");
        }
    }

    public interface MaterialLease {
        <T> T withMaterial(Function<BrokerCredentials, T> use);
        void admit();
    }

    public record Key(MetadataOwner owner, Long connectionId, Long revisionId, Generation generation,
                      Generation managementGeneration) {
        public Key(MetadataOwner owner, Long connectionId, Long revisionId, Generation generation) {
            this(owner, connectionId, revisionId, generation, null);
        }

        public Key {
            MessagingConfigValues.owner(owner);
            MessagingConfigValues.id(connectionId);
            MessagingConfigValues.id(revisionId);
        }

        public boolean usesBinding(MetadataOwner bindingOwner, Long bindingId, long bindingGeneration) {
            return owner.equals(bindingOwner) && (matches(generation, bindingId, bindingGeneration)
                    || matches(managementGeneration, bindingId, bindingGeneration));
        }

        private static boolean matches(Generation value, Long id, long generation) {
            return value != null && value.bindingId().equals(id) && value.bindingGeneration() == generation;
        }
    }

    public record Generation(Long bindingId, long bindingGeneration, long materialVersion, long policyGeneration) {
        public Generation {
            MessagingConfigValues.id(bindingId);
            if (bindingGeneration <= 0 || materialVersion <= 0 || policyGeneration <= 0) {
                throw new IllegalArgumentException("positive credential generation required");
            }
        }
    }

    @Override public String toString() { return "ConnectionAccess[key=" + key + ",credentials=REDACTED]"; }
}
