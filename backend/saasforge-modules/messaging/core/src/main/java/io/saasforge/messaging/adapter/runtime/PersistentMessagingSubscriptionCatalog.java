package io.saasforge.messaging.adapter.runtime;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessagingNodeIdentity;
import io.saasforge.messaging.core.MessagingTargetResolver;
import io.saasforge.messaging.core.ResolvedSubscription;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.service.MessagingConfigurationErrors;
import io.saasforge.messaging.port.config.MessagingSubscriptionCatalog;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.messaging.port.config.MessagingSubscriptionRuntimeRepository;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.util.Optional;
public class PersistentMessagingSubscriptionCatalog implements MessagingSubscriptionCatalog {
    private final MessagingSubscriptionRuntimeRepository runtime;
    private final MessagingSubscriptionRepository subscriptions;
    private final MessagingTargetResolver targets;
    private final io.saasforge.messaging.port.config.MessagingConfigurationReadRepository reads;
    public PersistentMessagingSubscriptionCatalog(MessagingSubscriptionRuntimeRepository runtime,MessagingSubscriptionRepository subscriptions,MessagingTargetResolver targets,io.saasforge.messaging.port.config.MessagingConfigurationReadRepository reads) { this.runtime=runtime;this.subscriptions=subscriptions;this.targets=targets;this.reads=reads; }
    @Override public List<MessagingSubscription> assigned(MessagingNodeIdentity node,Long afterId,int limit) { return runtime.assigned(node,afterId,limit); }
    @Override public Optional<MessagingSubscription> current(MessagingNodeIdentity node,MetadataOwner owner,Long id) { return runtime.current(node,owner,id); }
    @Override @Transactional public ResolvedSubscription resolve(MessagingNodeIdentity node,MessagingSubscription candidate) {
        var current=runtime.current(node,candidate.owner(),candidate.id()).orElseThrow(MessagingConfigurationErrors::unavailable);
        var revision=subscriptions.findRevision(current.owner(),current.activeRevisionId()).filter(value -> value.subscriptionId().equals(current.id())).orElseThrow(MessagingConfigurationErrors::unavailable);
        var target=targets.configurationTarget(node,current.owner(),revision.binding().revisionId());
        var locked=subscriptions.lock(current.owner(),current.id()).orElseThrow(MessagingConfigurationErrors::unavailable);
        if (locked.status()!=MessagingConfigurationStatus.ACTIVE || !revision.id().equals(locked.activeRevisionId()) || !node.workerGroup().equals(locked.workerGroup())) throw MessagingConfigurationErrors.conflict();
        return new ResolvedSubscription(locked,revision,target,reads.draining(locked.owner(),locked.id()));
    }
}
