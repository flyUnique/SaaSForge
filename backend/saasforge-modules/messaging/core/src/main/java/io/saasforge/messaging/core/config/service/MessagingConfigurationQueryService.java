package io.saasforge.messaging.core.config.service;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagingSubscriptionObservation;
import io.saasforge.messaging.core.config.MessagingConfigurationAction;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.MessagingReferenceSummary;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConfigurationReadRepository;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

@Transactional(readOnly=true)
public class MessagingConfigurationQueryService {
    private final MessagingConnectionRepository connections;
    private final MessagingBindingRepository bindings;
    private final MessagingSubscriptionRepository subscriptions;
    private final MessagingConfigurationReadRepository reads;
    private final Clock clock;
    private final Duration heartbeatTimeout;
    public MessagingConfigurationQueryService(MessagingConnectionRepository connections,MessagingBindingRepository bindings,
            MessagingSubscriptionRepository subscriptions,MessagingConfigurationReadRepository reads,Clock clock,Duration heartbeatTimeout) {
        this.connections=Objects.requireNonNull(connections);this.bindings=Objects.requireNonNull(bindings);this.subscriptions=Objects.requireNonNull(subscriptions);
        this.reads=Objects.requireNonNull(reads);this.clock=Objects.requireNonNull(clock);this.heartbeatTimeout=Objects.requireNonNull(heartbeatTimeout);
        if (heartbeatTimeout.isZero() || heartbeatTimeout.isNegative()) throw new IllegalArgumentException("positive observation heartbeat timeout required");
    }
    public MessagingPage<MessagingConfigurationAction> actions(SecurityContext context,MetadataOwner owner,MessagingResourceKind kind,Long id,int pageNo,int pageSize) {
        readable(context,owner,kind,id);new MessagingConfigurationQuery(null,null,pageNo,pageSize);
        return reads.actions(owner,kind,id,pageNo,pageSize);
    }
    public boolean draining(SecurityContext context,MetadataOwner owner,Long id) {
        readable(context,owner,MessagingResourceKind.SUBSCRIPTION,id);
        return reads.draining(owner,id);
    }
    public MessagingReferenceSummary references(SecurityContext context,MetadataOwner owner,MessagingResourceKind kind,Long id) {
        readable(context,owner,kind,id);
        return reads.references(owner,kind,id).orElseThrow(MessagingConfigurationErrors::notFound);
    }
    public MessagingPage<NodeObservation> observations(SecurityContext context,MetadataOwner owner,Long id,int pageNo,int pageSize) {
        readable(context,owner,MessagingResourceKind.SUBSCRIPTION,id);new MessagingConfigurationQuery(null,null,pageNo,pageSize);
        var page=reads.observations(owner,id,pageNo,pageSize);var now=clock.instant();
        return new MessagingPage<>(page.items().stream().map(row -> new NodeObservation(row,row.effectiveStatus(now,heartbeatTimeout))).toList(),page.total(),page.pageNo(),page.pageSize());
    }
    private void readable(SecurityContext context,MetadataOwner owner,MessagingResourceKind kind,Long id) {
        MessagingConfigurationAccess.require(context,owner,Objects.requireNonNull(kind).name().toLowerCase(Locale.ROOT),"read");
        boolean exists=switch(kind) {
            case CONNECTION -> connections.find(owner,id).isPresent();
            case BINDING -> bindings.find(owner,id).isPresent();
            case SUBSCRIPTION -> subscriptions.find(owner,id).isPresent();
        };
        if (!exists) throw MessagingConfigurationErrors.notFound();
    }
    public record NodeObservation(MessagingSubscriptionObservation observation,String effectiveStatus) { }
}
