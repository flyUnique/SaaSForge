package io.saasforge.messaging.core.config.service;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.MessageBrokerType;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.BindingRevisionReference;
import io.saasforge.messaging.core.config.MessagingBindingRevision;
import io.saasforge.messaging.core.config.MessagingConfigValues;
import io.saasforge.messaging.core.config.MessagingConfigurationAction;
import io.saasforge.messaging.core.config.MessagingConfigurationActionType;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingGroupNames;
import io.saasforge.messaging.core.config.MessagingInitialPosition;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import io.saasforge.messaging.core.config.MessagingSubscription;
import io.saasforge.messaging.core.config.MessagingSubscriptionRevision;
import io.saasforge.messaging.core.config.SubscriptionSettings;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingConfigurationActionWriter;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingHandlerCatalog;
import io.saasforge.messaging.port.config.MessagingSubscriptionRepository;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.LongSupplier;

public class MessagingSubscriptionService {
    private final MessagingSubscriptionRepository subscriptions;
    private final MessagingBindingRepository bindings;
    private final MessagingConnectionRepository connections;
    private final MessagingConfigurationActionWriter actions;
    private final MessagingHandlerCatalog handlers;
    private final Clock clock;
    private final LongSupplier ids;
    private final io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator settingsValidator;

    public MessagingSubscriptionService(MessagingSubscriptionRepository subscriptions, MessagingBindingRepository bindings,
            MessagingConnectionRepository connections, MessagingConfigurationActionWriter actions,
            MessagingHandlerCatalog handlers, Clock clock, LongSupplier ids, io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator settingsValidator) {
        this.subscriptions = Objects.requireNonNull(subscriptions);
        this.bindings = Objects.requireNonNull(bindings);
        this.connections = Objects.requireNonNull(connections);
        this.actions = Objects.requireNonNull(actions);
        this.handlers = Objects.requireNonNull(handlers);
        this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids);
        this.settingsValidator = Objects.requireNonNull(settingsValidator);
    }

    @Transactional
    public MessagingSubscription create(SecurityContext context, MetadataOwner owner, String code, String name,
            String workerGroup, BindingRevisionReference reference, SubscriptionSettings settings) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "subscription", "write");
        var target = target(owner, reference, settings, false);
        if (subscriptions.findByCode(owner, code).isPresent()) throw MessagingConfigurationErrors.conflict();
        Instant now = clock.instant();
        Long id = ids.getAsLong();
        Long revisionId = ids.getAsLong();
        String assignedGroup = MessagingConfigValues.workerGroup(workerGroup);
        var revision = revision(revisionId, owner, id, 1, reference, target.connectionId(), assignedGroup, settings, actor, now);
        var root = new MessagingSubscription(id, owner, code, name, assignedGroup, MessagingConfigurationStatus.DISABLED,
                null, 1, 0, actor, now, actor, now);
        subscriptions.insert(root);
        subscriptions.insertRevision(revision);
        action(context, root, MessagingConfigurationActionType.CREATE, null, revisionId, now);
        return root;
    }

    @Transactional
    public MessagingSubscription revise(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion,
            String name, String workerGroup, BindingRevisionReference reference, SubscriptionSettings settings) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "subscription", "write");
        var target = target(owner, reference, settings, false);
        var root = locked(owner, id, expectedVersion);
        var previous = subscriptions.revisions(owner, id, 1, 1).items().getFirst();
        var previousTarget = bindings.findRevision(previous.binding().owner(), previous.binding().revisionId())
                .orElseThrow(MessagingConfigurationErrors::notFound);
        if (!previous.settings().consumerCode().equals(settings.consumerCode())
                || !Objects.equals(previous.settings().groupName(), settings.groupName())
                || !Objects.equals(previous.settings().queueName(), settings.queueName())
                || !previousTarget.connectionId().equals(target.connectionId())
                || !previousTarget.destination().equals(target.destination())) {
            throw new IllegalArgumentException("Group, Queue or target changes require a new subscription identity");
        }
        Instant now = clock.instant();
        Long revisionId = ids.getAsLong();
        String assignedGroup = workerGroup == null || workerGroup.isBlank()
                ? previous.workerGroup() : MessagingConfigValues.code(workerGroup);
        var revision = revision(revisionId, owner, id, root.latestRevisionNo() + 1, reference, target.connectionId(), assignedGroup, settings, actor, now);
        var changed = new MessagingSubscription(id, owner, root.code(), name, root.workerGroup(), root.status(),
                root.activeRevisionId(), revision.revisionNo(), root.versionNo() + 1, root.createdBy(), root.createdAt(), actor, now);
        subscriptions.insertRevision(revision);
        if (!subscriptions.update(changed, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, changed, MessagingConfigurationActionType.SAVE_REVISION, previous.id(), revisionId, now);
        return changed;
    }

    @Transactional
    public MessagingSubscription activate(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion, Long revisionId) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "subscription", "activate");
        var revision = subscriptions.findRevision(owner, revisionId).filter(value -> value.subscriptionId().equals(id))
                .orElseThrow(MessagingConfigurationErrors::notFound);
        target(owner, revision.binding(), revision.settings(), true);
        var root = locked(owner, id, expectedVersion);
        if (root.status() == MessagingConfigurationStatus.ACTIVE && revisionId.equals(root.activeRevisionId())) return root;
        Instant now = clock.instant();
        var changed = new MessagingSubscription(id, owner, root.code(), root.name(), revision.workerGroup(),
                MessagingConfigurationStatus.ACTIVE, revisionId, root.latestRevisionNo(), root.versionNo() + 1,
                root.createdBy(), root.createdAt(), actor, now);
        if (!subscriptions.update(changed, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, changed, MessagingConfigurationActionType.ACTIVATE, root.activeRevisionId(), revisionId, now);
        return changed;
    }

    @Transactional
    public MessagingSubscription drain(SecurityContext context,MetadataOwner owner,Long id,long expectedVersion) {
        Long actor=MessagingConfigurationAccess.require(context,owner,"subscription","drain");
        var root=locked(owner,id,expectedVersion);
        if (root.status()!=MessagingConfigurationStatus.ACTIVE) throw MessagingConfigurationErrors.unavailable();
        Instant now=clock.instant();
        var changed=new MessagingSubscription(id,owner,root.code(),root.name(),root.workerGroup(),root.status(),root.activeRevisionId(),
                root.latestRevisionNo(),root.versionNo()+1,root.createdBy(),root.createdAt(),actor,now);
        if (!subscriptions.update(changed,expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context,changed,MessagingConfigurationActionType.DRAIN,root.activeRevisionId(),root.activeRevisionId(),now);
        return changed;
    }

    @Transactional
    public MessagingSubscription disable(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion) {
        return transition(context, owner, id, expectedVersion, MessagingConfigurationStatus.DISABLED, MessagingConfigurationActionType.DISABLE, "disable");
    }

    @Transactional
    public MessagingSubscription archive(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion) {
        return transition(context, owner, id, expectedVersion, MessagingConfigurationStatus.ARCHIVED, MessagingConfigurationActionType.ARCHIVE, "archive");
    }

    private MessagingSubscription transition(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion,
            MessagingConfigurationStatus status, MessagingConfigurationActionType actionType, String permission) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "subscription", permission);
        var root = subscriptions.lock(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        if (root.versionNo() != expectedVersion) throw MessagingConfigurationErrors.conflict();
        if (root.status() == status) return root;
        if (root.status() == MessagingConfigurationStatus.ARCHIVED) throw MessagingConfigurationErrors.unavailable();
        if (status == MessagingConfigurationStatus.ARCHIVED
                && (root.status() == MessagingConfigurationStatus.ACTIVE || subscriptions.hasActiveReferences(owner, id))) {
            throw MessagingConfigurationErrors.conflict();
        }
        Instant now = clock.instant();
        var changed = new MessagingSubscription(id, owner, root.code(), root.name(), root.workerGroup(), status,
                root.activeRevisionId(), root.latestRevisionNo(), root.versionNo() + 1, root.createdBy(), root.createdAt(), actor, now);
        if (!subscriptions.update(changed, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, changed, actionType, root.activeRevisionId(), root.activeRevisionId(), now);
        return changed;
    }

    @Transactional(readOnly = true)
    public MessagingSubscription get(SecurityContext context, MetadataOwner owner, Long id) {
        MessagingConfigurationAccess.require(context, owner, "subscription", "read");
        return subscriptions.find(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
    }

    @Transactional(readOnly = true)
    public MessagingPage<MessagingSubscription> page(SecurityContext context, MetadataOwner owner, MessagingConfigurationQuery query) {
        MessagingConfigurationAccess.require(context, owner, "subscription", "read");
        return subscriptions.page(owner, query);
    }

    @Transactional(readOnly = true)
    public MessagingPage<MessagingSubscriptionRevision> revisions(SecurityContext context, MetadataOwner owner, Long id, int pageNo, int pageSize) {
        get(context, owner, id);
        return subscriptions.revisions(owner, id, pageNo, pageSize);
    }

    private MessagingBindingRevision target(MetadataOwner owner, BindingRevisionReference reference,
            SubscriptionSettings settings, boolean activeRequired) {
        if (!owner.equals(reference.owner())) throw MessagingConfigurationErrors.forbidden();
        var revision = bindings.findRevision(reference.owner(), reference.revisionId())
                .orElseThrow(MessagingConfigurationErrors::notFound);
        var connection = connections.findRevision(revision.connection().owner(), revision.connection().revisionId())
                .orElseThrow(MessagingConfigurationErrors::notFound);
        var connectionRoot = connections.lock(connection.owner(), connection.connectionId())
                .orElseThrow(MessagingConfigurationErrors::notFound);
        var root = bindings.lock(owner, revision.bindingId()).orElseThrow(MessagingConfigurationErrors::notFound);
        if (root.status() == MessagingConfigurationStatus.ARCHIVED || connectionRoot.status() == MessagingConfigurationStatus.ARCHIVED
                || (activeRequired && (root.status() != MessagingConfigurationStatus.ACTIVE
                || connectionRoot.status() != MessagingConfigurationStatus.ACTIVE))) throw MessagingConfigurationErrors.unavailable();
        if (!revision.connectionId().equals(connection.connectionId()) || revision.brokerType() != connection.settings().brokerType()) {
            throw MessagingConfigurationErrors.unavailable();
        }
        if (activeRequired && ((!revision.id().equals(root.activeRevisionId()) && !bindings.wasActivated(owner, root.id(), revision.id()))
                || (!connection.id().equals(connectionRoot.activeRevisionId())
                && !connections.wasActivated(connection.owner(), connection.connectionId(), connection.id())))) {
            throw MessagingConfigurationErrors.unavailable();
        }
        settingsValidator.validate(connection.settings());
        if (connection.settings() instanceof io.saasforge.messaging.core.config.RabbitConnectionSettings rabbit) rabbit.requireSubscriptionVerification();
        settings.validateFor(revision.brokerType());
        if (!handlers.requireHandler(settings.consumerCode()).channelCode().equals(root.channelCode())) {
            throw new IllegalArgumentException("registered Handler does not handle this channel");
        }
        if (revision.publishMode() == MessagePublishMode.RELIABLE_OUTBOX && revision.brokerType() != MessageBrokerType.RABBITMQ
                && settings.initialPosition() != MessagingInitialPosition.EARLIEST) {
            throw new IllegalArgumentException("reliable subscriptions require EARLIEST for new Groups");
        }
        return revision;
    }

    private MessagingSubscription locked(MetadataOwner owner, Long id, long expectedVersion) {
        var root = subscriptions.lock(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        if (root.versionNo() != expectedVersion) throw MessagingConfigurationErrors.conflict();
        if (root.status() == MessagingConfigurationStatus.ARCHIVED) throw MessagingConfigurationErrors.unavailable();
        return root;
    }

    private static MessagingSubscriptionRevision revision(Long id, MetadataOwner owner, Long parent, long number,
            BindingRevisionReference reference, Long connection, String workerGroup, SubscriptionSettings settings, Long actor, Instant now) {
        return new MessagingSubscriptionRevision(id, owner, parent, number, reference, connection, workerGroup, settings,
                MessagingGroupNames.qualify(owner, parent, settings.groupName()), MessagingGroupNames.qualify(owner, parent, settings.queueName()), actor, now);
    }

    private void action(SecurityContext context, MessagingSubscription root, MessagingConfigurationActionType type, Long before, Long after, Instant now) {
        actions.append(new MessagingConfigurationAction(ids.getAsLong(), root.owner(), MessagingResourceKind.SUBSCRIPTION,
                root.id(), type, before, after, context.actor().actorId(), context.appId(), context.tenantId(), now));
    }
}
