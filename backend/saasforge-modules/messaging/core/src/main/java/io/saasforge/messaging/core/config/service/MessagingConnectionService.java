package io.saasforge.messaging.core.config.service;

import io.saasforge.metadata.MetadataOwner;
import io.saasforge.messaging.core.config.BrokerConnectionSettings;
import io.saasforge.messaging.core.config.CredentialUpdate;
import io.saasforge.messaging.core.config.SecretChange;
import io.saasforge.messaging.core.config.MessagingConfigurationAction;
import io.saasforge.messaging.core.config.MessagingConfigurationActionType;
import io.saasforge.messaging.core.config.MessagingConfigurationQuery;
import io.saasforge.messaging.core.config.MessagingConfigurationStatus;
import io.saasforge.messaging.core.config.MessagingConnection;
import io.saasforge.messaging.core.config.MessagingConnectionRevision;
import io.saasforge.messaging.core.config.MessagingCredentialKind;
import io.saasforge.messaging.core.config.MessagingPage;
import io.saasforge.messaging.core.config.MessagingResourceKind;
import io.saasforge.messaging.port.config.MessagingConfigurationActionWriter;
import io.saasforge.messaging.port.config.MessagingConnectionRepository;
import io.saasforge.messaging.port.config.MessagingManagedCredentialPort;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.LongSupplier;

public class MessagingConnectionService {
    private final MessagingConnectionRepository repository;
    private final MessagingConfigurationActionWriter actions;
    private final MessagingManagedCredentialPort managed;
    private final Clock clock;
    private final LongSupplier ids;
    private final io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator settingsValidator;

    public MessagingConnectionService(MessagingConnectionRepository repository, MessagingConfigurationActionWriter actions,
            Clock clock, LongSupplier ids, io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator settingsValidator) {
        this(repository, actions, clock, ids, settingsValidator, null);
    }

    public MessagingConnectionService(MessagingConnectionRepository repository, MessagingConfigurationActionWriter actions,
            Clock clock, LongSupplier ids,
            io.saasforge.messaging.port.config.MessagingConnectionSettingsValidator settingsValidator,
            MessagingManagedCredentialPort managed) {
        this.managed = managed;
        this.repository = Objects.requireNonNull(repository);
        this.actions = Objects.requireNonNull(actions);
        this.clock = Objects.requireNonNull(clock);
        this.ids = Objects.requireNonNull(ids);
        this.settingsValidator = Objects.requireNonNull(settingsValidator);
    }

    @Transactional
    public MessagingConnection create(SecurityContext context, MetadataOwner owner, String code, String name,
            BrokerConnectionSettings settings, CredentialUpdate update) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "connection", "write");
        settingsValidator.validate(Objects.requireNonNull(settings, "settings are required"));
        if (repository.findByCode(owner, code).isPresent()) throw MessagingConfigurationErrors.conflict();
        Long id = ids.getAsLong();
        Long revisionId = ids.getAsLong();
        Instant now = clock.instant();
        boolean managedConnection = validateCredentials(settings, update);
        var revision = new MessagingConnectionRevision(revisionId, owner, id, 1, settings, null, actor, now);
        var root = new MessagingConnection(id, owner, code, name, settings.brokerType(), MessagingConfigurationStatus.DISABLED,
                null, 1, 0, actor, now, actor, now);
        repository.insert(root);
        repository.insertRevision(revision);
        if (managedConnection) managed.bind(context, revision, update, null);
        action(context, root, MessagingConfigurationActionType.CREATE, null, revisionId, now);
        return root;
    }

    @Transactional(readOnly = true)
    public MessagingConnection get(SecurityContext context, MetadataOwner owner, Long id) {
        MessagingConfigurationAccess.require(context, owner, "connection", "read");
        return repository.find(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
    }

    @Transactional(readOnly = true)
    public MessagingPage<MessagingConnection> page(SecurityContext context, MetadataOwner owner, MessagingConfigurationQuery query) {
        MessagingConfigurationAccess.require(context, owner, "connection", "read");
        return repository.page(owner, query);
    }

    @Transactional(readOnly = true)
    public MessagingPage<MessagingConnectionRevision> revisions(SecurityContext context, MetadataOwner owner,
            Long id, int pageNo, int pageSize) {
        get(context, owner, id);
        return repository.revisions(owner, id, pageNo, pageSize);
    }

    @Transactional
    public MessagingConnection revise(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion,
            String name, BrokerConnectionSettings settings, CredentialUpdate update) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "connection", "write");
        var root = locked(owner, id, expectedVersion);
        settingsValidator.validate(settings);
        if (settings.brokerType() != root.brokerType()) throw new IllegalArgumentException("connection broker type is immutable");
        var previous = repository.revisions(owner, id, 1, 1).items().getFirst();
        Long revisionId = ids.getAsLong();
        Instant now = clock.instant();
        boolean managedConnection = validateCredentials(settings, update);
        var revision = new MessagingConnectionRevision(revisionId, owner, id, root.latestRevisionNo() + 1,
                settings, null, actor, now);
        var revised = new MessagingConnection(id, owner, root.code(), name, root.brokerType(), root.status(),
                root.activeRevisionId(), revision.revisionNo(), root.versionNo() + 1,
                root.createdBy(), root.createdAt(), actor, now);
        repository.insertRevision(revision);
        if (managedConnection) managed.bind(context, revision, update, previous);
        if (!repository.update(revised, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, revised, MessagingConfigurationActionType.SAVE_REVISION, previous.id(), revisionId, now);
        return revised;
    }

    @Transactional
    public MessagingConnection activate(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion, Long revisionId) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "connection", "activate");
        var root = locked(owner, id, expectedVersion);
        var revision = repository.findRevision(owner, revisionId).filter(value -> value.connectionId().equals(id))
                .orElseThrow(MessagingConfigurationErrors::notFound);
        settingsValidator.validate(revision.settings());
        if (isManaged(revision.settings())) {
            managed.requireActivatable(context, revision);
        } else if (revision.settings().credentialKind() != MessagingCredentialKind.NONE) {
            throw MessagingConfigurationErrors.unavailable();
        }
        if (root.status() == MessagingConfigurationStatus.ACTIVE && revisionId.equals(root.activeRevisionId())) return root;
        Instant now = clock.instant();
        var changed = new MessagingConnection(id, owner, root.code(), root.name(), root.brokerType(),
                MessagingConfigurationStatus.ACTIVE, revisionId, root.latestRevisionNo(), root.versionNo() + 1,
                root.createdBy(), root.createdAt(), actor, now);
        if (!repository.update(changed, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, changed, MessagingConfigurationActionType.ACTIVATE, root.activeRevisionId(), revisionId, now);
        return changed;
    }

    @Transactional
    public MessagingConnection disable(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion) {
        return transition(context, owner, id, expectedVersion, MessagingConfigurationStatus.DISABLED,
                MessagingConfigurationActionType.DISABLE, "disable");
    }

    @Transactional
    public MessagingConnection archive(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion) {
        return transition(context, owner, id, expectedVersion, MessagingConfigurationStatus.ARCHIVED,
                MessagingConfigurationActionType.ARCHIVE, "archive");
    }

    private MessagingConnection transition(SecurityContext context, MetadataOwner owner, Long id, long expectedVersion,
            MessagingConfigurationStatus status, MessagingConfigurationActionType actionType, String permission) {
        Long actor = MessagingConfigurationAccess.require(context, owner, "connection", permission);
        var root = repository.lock(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        if (root.versionNo() != expectedVersion) throw MessagingConfigurationErrors.conflict();
        if (root.status() == status) return root;
        if (root.status() == MessagingConfigurationStatus.ARCHIVED) throw MessagingConfigurationErrors.unavailable();
        if (status == MessagingConfigurationStatus.ARCHIVED
                && (root.status() == MessagingConfigurationStatus.ACTIVE || repository.hasActiveReferences(owner, id))) {
            throw MessagingConfigurationErrors.conflict();
        }
        Instant now = clock.instant();
        var changed = new MessagingConnection(id, owner, root.code(), root.name(), root.brokerType(), status,
                root.activeRevisionId(), root.latestRevisionNo(), root.versionNo() + 1, root.createdBy(), root.createdAt(), actor, now);
        if (!repository.update(changed, expectedVersion)) throw MessagingConfigurationErrors.conflict();
        action(context, changed, actionType, root.activeRevisionId(), root.activeRevisionId(), now);
        return changed;
    }

    private MessagingConnection locked(MetadataOwner owner, Long id, long expectedVersion) {
        var root = repository.lock(owner, id).orElseThrow(MessagingConfigurationErrors::notFound);
        if (root.versionNo() != expectedVersion) throw MessagingConfigurationErrors.conflict();
        if (root.status() == MessagingConfigurationStatus.ARCHIVED) throw MessagingConfigurationErrors.unavailable();
        return root;
    }

    public boolean credentialConfigured(MessagingConnectionRevision revision) {
        return isManaged(revision.settings()) && managed.configured(revision);
    }

    private boolean isManaged(BrokerConnectionSettings settings) {
        return managed != null && managed.manages(settings);
    }

    private boolean validateCredentials(BrokerConnectionSettings settings, CredentialUpdate update) {
        Objects.requireNonNull(update, "credential update is required");
        if (isManaged(settings)) return true;
        if (settings.credentialKind() != MessagingCredentialKind.NONE || update.change() == SecretChange.BIND) {
            throw MessagingConfigurationErrors.unavailable();
        }
        return false;
    }

    private void action(SecurityContext context, MessagingConnection root, MessagingConfigurationActionType type,
            Long before, Long after, Instant now) {
        actions.append(new MessagingConfigurationAction(ids.getAsLong(), root.owner(), MessagingResourceKind.CONNECTION,
                root.id(), type, before, after, context.actor().actorId(), context.appId(), context.tenantId(), now));
    }
}
