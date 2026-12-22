package io.saasforge.messaging.core.config.service;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.messaging.core.MessagePublishMode;
import io.saasforge.messaging.core.config.BrokerDestinationSettings;
import io.saasforge.messaging.core.config.ConnectionRevisionReference;
import io.saasforge.messaging.core.config.MessagingBinding;
import io.saasforge.messaging.core.config.MessagingBindingRevision;
import io.saasforge.messaging.core.config.MessagingConfigurationAction;
import io.saasforge.messaging.core.config.MessagingConfigurationActionType;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import io.saasforge.messaging.port.config.MessagingBindingRepository;
import io.saasforge.messaging.port.config.MessagingChannelCatalog;
import io.saasforge.messaging.port.config.MessagingConfigurationActionWriter;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.SystemMessageTargetCatalog;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

public class MessagingBindingService {
    private final MessagingBindingRepository bindings;
    private final MessagingConnectionRepository connections;
    private final MessagingConfigurationActionWriter actions;
    private final SystemMessageTargetCatalog systemTargets;
    private final MessagingChannelCatalog channels;
    private final Clock clock;
    private final LongSupplier ids;
    private final List<io.saasforge.messaging.port.config.MessagingBindingReferenceContributor> references;

    public MessagingBindingService(MessagingBindingRepository bindings, MessagingConnectionRepository connections,
            MessagingConfigurationActionWriter actions, SystemMessageTargetCatalog systemTargets,
            MessagingChannelCatalog channels, Clock clock, LongSupplier ids) {
        this(bindings, connections, actions, systemTargets, channels, clock, ids, List.of());
    }

    public MessagingBindingService(MessagingBindingRepository bindings, MessagingConnectionRepository connections,
            MessagingConfigurationActionWriter actions, SystemMessageTargetCatalog systemTargets,
            MessagingChannelCatalog channels, Clock clock, LongSupplier ids,
            List<io.saasforge.messaging.port.config.MessagingBindingReferenceContributor> references) {
        this.references = List.copyOf(references);
        this.bindings = Objects.requireNonNull(bindings);
        this.connections = Objects.requireNonNull(connections);
        this.actions = Objects.requireNonNull(actions);
        this.systemTargets = Objects.requireNonNull(systemTargets);
        this.channels = Objects.requireNonNull(channels);
        this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids);
    }

    @Transactional
    public MessagingBinding create(SecurityContext context, MetadataOwner owner, String code, String name,
            String channel, ConnectionRevisionReference reference, BrokerDestinationSettings destination, MessagePublishMode mode) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "binding", "write");
        requireMode(channel, mode);
        if (bindings.findByCode(owner, code).isPresent()) throw MessagingConfigurationErrors.conflict();
        var connection = connectionRevision(context, owner, channel, reference, false);
        destination.validateFor(connection.settings().brokerType());
        Instant now = clock.instant();
        Long id = ids.getAsLong();
        Long revisionId = ids.getAsLong();
        var revision = new MessagingBindingRevision(revisionId, owner, id, 1, reference, connection.connectionId(),
                connection.settings().brokerType(), destination, mode, actor, now);
        var root = new MessagingBinding(id, owner, code, name, channel, false, MessagingConfigurationStatus.DISABLED,
                null, 1, 0, actor, now, actor, now);
        bindings.insert(root);
        bindings.insertRevision(revision);
        action(context, root, MessagingConfigurationActionType.CREATE, null, revisionId, now);
        return root;
    }

    @Transactional(readOnly = true)
    public MessagingBinding get(SecurityContext context, MetadataOwner owner, Long id) {
        MessagingConfigurationAccess.require(context, owner, "binding", "read");
        return bindings.find(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
    }

    @Transactional(readOnly = true)
    public MessagingPage<MessagingBinding> page(SecurityContext context, MetadataOwner owner, MessagingConfigurationQuery query) {
        MessagingConfigurationAccess.require(context, owner, "binding", "read");
        return bindings.page(owner, query);
    }

    @Transactional(readOnly = true)
    public MessagingPage<MessagingBindingRevision> revisions(SecurityContext context, MetadataOwner owner, Long id, int pageNo, int pageSize) {
        get(context, owner, id);
        return bindings.revisions(owner, id, pageNo, pageSize);
    }

    @Transactional
    public MessagingBinding revise(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion,
            String name, ConnectionRevisionReference reference, BrokerDestinationSettings destination, MessagePublishMode mode) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "binding", "write");
        var before = bindings.find(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        requireMode(before.channelCode(), mode);
        var connection = connectionRevision(context, owner, before.channelCode(), reference, false);
        destination.validateFor(connection.settings().brokerType());
        var root = locked(owner, id, expectedVersion);
        var previous = bindings.revisions(owner, id, 1, 1).items().getFirst();
        Instant now = clock.instant();
        Long revisionId = ids.getAsLong();
        var revision = new MessagingBindingRevision(revisionId, owner, id, root.latestRevisionNo() + 1, reference,
                connection.connectionId(), connection.settings().brokerType(), destination, mode, actor, now);
        var revised = copy(root, name, root.defaultTarget(), root.status(), root.activeRevisionId(), revision.revisionNo(), actor, now);
        bindings.insertRevision(revision);
        if (!bindings.update(revised, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, revised, MessagingConfigurationActionType.SAVE_REVISION, previous.id(), revisionId, now);
        return revised;
    }

    @Transactional
    public MessagingBinding disable(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion) {
        return transition(context, owner, id, expectedVersion, MessagingConfigurationStatus.DISABLED, MessagingConfigurationActionType.DISABLE, "disable");
    }

    @Transactional
    public MessagingBinding archive(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion) {
        return transition(context, owner, id, expectedVersion, MessagingConfigurationStatus.ARCHIVED, MessagingConfigurationActionType.ARCHIVE, "archive");
    }

    private MessagingBinding transition(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion,
            MessagingConfigurationStatus status, MessagingConfigurationActionType actionType, String permission) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "binding", permission);
        var before = bindings.find(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        bindings.lockDefaultChannel(owner, before.channelCode());
        var root = bindings.lock(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        if (root.versionNo() != expectedVersion) throw MessagingConfigurationErrors.conflict();
        if (root.status() == status) return root;
        if (root.status() == MessagingConfigurationStatus.ARCHIVED) throw MessagingConfigurationErrors.unavailable();
        if (status == MessagingConfigurationStatus.ARCHIVED
                && (root.defaultTarget() || root.status() == MessagingConfigurationStatus.ACTIVE || bindings.hasActiveReferences(owner, id)
                    || references.stream().anyMatch(reference -> reference.hasPublishedReference(owner, root.code())))) {
            throw MessagingConfigurationErrors.conflict();
        }
        Instant now = clock.instant();
        var changed = copy(root, root.name(), root.defaultTarget(), status, root.activeRevisionId(), root.latestRevisionNo(), actor, now);
        if (!bindings.update(changed, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, changed, actionType, root.activeRevisionId(), root.activeRevisionId(), now);
        return changed;
    }

    @Transactional
    public MessagingBinding activate(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion, Long revisionId) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "binding", "activate");
        var before = bindings.find(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        bindings.lockDefaultChannel(owner, before.channelCode());
        var revision = bindings.findRevision(owner, revisionId).filter(value -> value.bindingId().equals(id))
                .orElseThrow(MessagingConfigurationErrors::notFound);
        connectionRevision(context, owner, before.channelCode(), revision.connection(), true);
        var root = locked(owner, id, expectedVersion);
        requireMode(root.channelCode(), revision.publishMode());
        if (root.status() == MessagingConfigurationStatus.ACTIVE && revisionId.equals(root.activeRevisionId())) return root;
        Instant now = clock.instant();
        var active = copy(root, root.name(), root.defaultTarget(), MessagingConfigurationStatus.ACTIVE,
                revisionId, root.latestRevisionNo(), actor, now);
        if (!bindings.update(active, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, active, MessagingConfigurationActionType.ACTIVATE, root.activeRevisionId(), revisionId, now);
        return active;
    }

    @Transactional
    public MessagingBinding setDefault(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "binding", "default");
        var candidate = bindings.find(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        bindings.lockDefaultChannel(owner, candidate.channelCode());
        candidate = bindings.find(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        if (candidate.versionNo() != expectedVersion) throw MessagingConfigurationErrors.conflict();
        if (candidate.status() != MessagingConfigurationStatus.ACTIVE) throw MessagingConfigurationErrors.unavailable();
        var old = bindings.findDefault(owner, candidate.channelCode()).orElse(null);
        List<MessagingBinding> roots = new ArrayList<>(List.of(candidate));
        if (old != null && !old.id().equals(candidate.id())) roots.add(old);
        var revisions = roots.stream().map(value -> bindings.findRevision(owner, value.activeRevisionId())
                .orElseThrow(MessagingConfigurationErrors::notFound)).sorted(Comparator.comparing(MessagingBindingRevision::connectionId)).toList();
        for (var revision : revisions) {
            if (revision.bindingId().equals(candidate.id())) {
                var connection = connectionRevision(context, owner, candidate.channelCode(), revision.connection(), false);
                var parent = connections.find(connection.owner(), connection.connectionId()).orElseThrow(MessagingConfigurationErrors::notFound);
                if (parent.status() != MessagingConfigurationStatus.ACTIVE) throw MessagingConfigurationErrors.unavailable();
            } else {
                // Replacing a selection does not require the old connection to remain executable.
                connections.lock(revision.connection().owner(), revision.connectionId()).orElseThrow(MessagingConfigurationErrors::notFound);
            }
        }
        roots.sort(Comparator.comparing(MessagingBinding::id));
        for (var root : roots) locked(owner, root.id(), root.versionNo());
        if (candidate.defaultTarget()) return candidate;
        Instant now = clock.instant();
        if (old != null) {
            var cleared = copy(old, old.name(), false, old.status(), old.activeRevisionId(), old.latestRevisionNo(), actor, now);
            if (!bindings.update(cleared, old.versionNo())) throw MessagingConfigurationErrors.conflict();
            action(context, cleared, MessagingConfigurationActionType.SET_DEFAULT, old.activeRevisionId(), null, now);
        }
        var selected = copy(candidate, candidate.name(), true, candidate.status(), candidate.activeRevisionId(), candidate.latestRevisionNo(), actor, now);
        if (!bindings.update(selected, candidate.versionNo())) throw MessagingConfigurationErrors.conflict();
        action(context, selected, MessagingConfigurationActionType.SET_DEFAULT, null, selected.activeRevisionId(), now);
        return selected;
    }

    @Transactional
    public MessagingBinding clearDefault(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "binding", "default");
        var before = bindings.find(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        bindings.lockDefaultChannel(owner, before.channelCode());
        var root = locked(owner, id, expectedVersion);
        if (!root.defaultTarget()) return root;
        Instant now = clock.instant();
        var cleared = copy(root, root.name(), false, root.status(), root.activeRevisionId(), root.latestRevisionNo(), actor, now);
        if (!bindings.update(cleared, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, cleared, MessagingConfigurationActionType.SET_DEFAULT, root.activeRevisionId(), null, now);
        return cleared;
    }

    private MessagingConnectionRevision connectionRevision(SecurityContext context, MetadataOwner owner, String channel,
            ConnectionRevisionReference reference, boolean activeRequired) {
        if (!owner.equals(reference.owner()) && reference.owner().scope() != MetadataScope.GLOBAL) {
            throw MessagingConfigurationErrors.forbidden();
        }
        if (owner.scope() == MetadataScope.GLOBAL && reference.owner().scope() != MetadataScope.GLOBAL) {
            throw MessagingConfigurationErrors.forbidden();
        }
        var revision = connections.findRevision(reference.owner(), reference.revisionId())
                .orElseThrow(MessagingConfigurationErrors::notFound);
        MessagingConnection root = connections.lock(reference.owner(), revision.connectionId())
                .orElseThrow(MessagingConfigurationErrors::notFound);
        if (!owner.equals(reference.owner())) systemTargets.requireGlobalConnectionUse(context, owner, channel, root);
        if (root.status() == MessagingConfigurationStatus.ARCHIVED
                || (activeRequired && root.status() != MessagingConfigurationStatus.ACTIVE)) throw MessagingConfigurationErrors.unavailable();
        if (activeRequired && !revision.id().equals(root.activeRevisionId())
                && !connections.wasActivated(root.owner(), root.id(), revision.id())) throw MessagingConfigurationErrors.unavailable();
        return revision;
    }

    private void requireMode(String channel, MessagePublishMode mode) {
        if (channels.requireChannel(channel).reliableRequired() && mode != MessagePublishMode.RELIABLE_OUTBOX) {
            throw new IllegalArgumentException("channel requires RELIABLE_OUTBOX");
        }
    }

    private MessagingBinding locked(MetadataOwner owner, Long id, long expectedVersion) {
        var root = bindings.lock(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        if (root.versionNo() != expectedVersion) throw MessagingConfigurationErrors.conflict();
        if (root.status() == MessagingConfigurationStatus.ARCHIVED) throw MessagingConfigurationErrors.unavailable();
        return root;
    }

    private static MessagingBinding copy(MessagingBinding root, String name, boolean isDefault,
            MessagingConfigurationStatus status, Long active, long latest, Long actor, Instant now) {
        return new MessagingBinding(root.id(), root.owner(), root.code(), name, root.channelCode(), isDefault, status,
                active, latest, root.versionNo() + 1, root.createdBy(), root.createdAt(), actor, now);
    }

    private void action(SecurityContext context, MessagingBinding root, MessagingConfigurationActionType type, Long before, Long after, Instant now) {
        actions.append(new MessagingConfigurationAction(ids.getAsLong(), root.owner(), MessagingResourceKind.BINDING,
                root.id(), type, before, after, context.actor().actorId(), context.appId(), context.tenantId(), now));
    }
}
