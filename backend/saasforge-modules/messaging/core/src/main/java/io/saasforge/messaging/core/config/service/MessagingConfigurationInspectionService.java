package io.saasforge.messaging.core.config.service;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagingProbeRegistry;
import io.saasforge.messaging.core.ConnectionAccess;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.config.BrokerCredentials;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.port.BrokerClientFactory;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingManagedCredentialPort;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Objects;

/** Network inspection runs outside configuration transactions and never reuses a probe client. */
public class MessagingConfigurationInspectionService {
    private final MessagingConnectionRepository connections;
    private final java.util.Map<MessageBrokerType,BrokerClientFactory> factories;
    private final Clock clock;
    private final MessagingManagedCredentialPort managed;
    private final MessagingProbeRegistry probes;

    public MessagingConfigurationInspectionService(MessagingConnectionRepository connections,
            List<BrokerClientFactory> factories, Clock clock, MessagingManagedCredentialPort managed, MessagingProbeRegistry probes) {
        this.managed = managed;
        this.probes = probes;
        this.connections=Objects.requireNonNull(connections);this.clock=Objects.requireNonNull(clock);
        var registered=new EnumMap<MessageBrokerType,BrokerClientFactory>(MessageBrokerType.class);
        for (var factory:factories) if (registered.putIfAbsent(factory.brokerType(),factory)!=null) throw new IllegalArgumentException("duplicate Broker client factory");
        this.factories=java.util.Map.copyOf(registered);
    }
    public ProbeResult probe(SecurityContext context,MetadataOwner owner,Long connectionId,Long revisionId) {
        MessagingConfigurationAccess.require(context,owner,"connection","test");
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("connection probe requires no active transaction");
        var connection=connections.find(owner,connectionId).filter(root -> root.status()!=MessagingConfigurationStatus.ARCHIVED).orElseThrow(MessagingConfigurationErrors::notFound);
        var revision=connections.findRevision(owner,revisionId).filter(row -> row.connectionId().equals(connection.id())).orElseThrow(MessagingConfigurationErrors::notFound);
        long started=System.nanoTime();
        try {
            var factory=factories.get(connection.brokerType());
            if (factory==null || probes==null) throw MessagingConfigurationErrors.unavailable();
            ConnectionAccess access;
            if (managed != null && managed.manages(revision.settings())) {
                access = managed.access(revision, new MessagingManagedCredentialPort.Probe(context));
            } else {
                if (revision.settings().credentialKind() != MessagingCredentialKind.NONE) {
                    throw MessagingConfigurationErrors.unavailable();
                }
                access = new ConnectionAccess(connectionId, revisionId, owner, revision.settings(), BrokerCredentials::none);
            }
            probes.probe(factory, access);
            return new ProbeResult(true,null,clock.instant(),elapsed(started));
        } catch (RuntimeException failure) {
            return new ProbeResult(false,"MESSAGING_CONNECTION_PROBE_FAILED",clock.instant(),elapsed(started));
        }
    }
    private static long elapsed(long started) { return java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started); }
    public record ProbeResult(boolean connected,String errorCode,Instant checkedAt,long durationMillis) { }
}
