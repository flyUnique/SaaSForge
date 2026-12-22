package io.saasforge.metadatarelease.adapter.publication.mybatis;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationHead;
import io.saasforge.metadatarelease.core.publication.MetadataInstallationSelection;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationHeadRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class MybatisMetadataPublicationHeadRepository implements MetadataPublicationHeadRepository {
    private final MetadataPublicationHeadMapper mapper;

    public MybatisMetadataPublicationHeadRepository(MetadataPublicationHeadMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public Optional<MetadataPublicationHead> find(MetadataIdentity identity) {
        return Optional.ofNullable(mapper.find(Objects.requireNonNull(identity, "identity"))).map(MetadataPublicationHeadEntity::toDomain);
    }

    @Override
    public Optional<MetadataPublicationHead> lock(MetadataIdentity identity) {
        MetadataWriteTransaction.requireWriteTransaction();
        return Optional.ofNullable(mapper.lock(Objects.requireNonNull(identity, "identity"))).map(MetadataPublicationHeadEntity::toDomain);
    }

    @Override public boolean wasPublished(MetadataIdentity identity, Long revisionId) {
        Objects.requireNonNull(identity, "identity");
        if (revisionId == null || revisionId <= 0) throw new IllegalArgumentException("Positive stored revision required");
        return mapper.wasPublished(identity, revisionId);
    }

    @Override
    public List<MetadataPublicationHead> findAll(List<MetadataIdentity> identities) {
        Objects.requireNonNull(identities, "identities");
        if (identities.size() > 100) throw new IllegalArgumentException("At most 100 publication identities required");
        if (identities.isEmpty()) return List.of();
        var identity = Objects.requireNonNull(identities.getFirst(), "identity");
        for (var item : identities) {
            if (item == null || item.scope() != identity.scope() || !Objects.equals(item.appId(), identity.appId())
                    || !Objects.equals(item.tenantId(), identity.tenantId()) || !item.resourceType().equals(identity.resourceType())) {
                throw new IllegalArgumentException("One explicit publication namespace required for batch lookup");
            }
        }
        return mapper.findAll(identity, identities.stream().map(MetadataIdentity::resourceKey).distinct().toList())
                .stream().map(MetadataPublicationHeadEntity::toDomain).toList();
    }

    @Override
    public List<MetadataPublicationHead> list(MetadataScope scope, Long appId, Long tenantId, String resourceType, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) throw new IllegalArgumentException("Nonnegative offset and limit from 1 to 100 required");
        var namespace = new MetadataIdentity(scope, appId, tenantId, resourceType, "namespace-validation");
        return mapper.list(namespace, offset, limit).stream().map(MetadataPublicationHeadEntity::toDomain).toList();
    }

    @Override
    public void stage(MetadataPublicationHead head, long expectedVersion) {
        MetadataWriteTransaction.requireWriteTransaction();
        requireNextVersion(head, expectedVersion);
        if (head.draftRevisionId() == null || (expectedVersion == 0 && head.publishedRevisionId() != null)) {
            throw new IllegalArgumentException("Stage requires a draft and cannot initialize a published pointer");
        }
        int changed = expectedVersion == 0 ? mapper.insertDraft(head) : mapper.stage(head, expectedVersion);
        requireChanged(changed);
    }

    @Override
    public void publish(MetadataPublicationHead head, Long revisionId, long expectedVersion, Long actorId, Instant at) {
        MetadataWriteTransaction.requireWriteTransaction();
        requireNextVersion(head, expectedVersion);
        if (expectedVersion == 0 || revisionId == null || revisionId <= 0 || head.draftRevisionId() != null
                || !Objects.equals(head.publishedRevisionId(), revisionId) || actorId == null || actorId <= 0 || at == null) {
            throw new IllegalArgumentException("Exact staged revision, trusted SYS_USER actor and publication time required");
        }
        requireChanged(mapper.publish(head, revisionId, expectedVersion));
        if (mapper.appendAction(MybatisPlusIdGenerator.nextId(), head, revisionId, actorId, at) != 1) {
            throw new IllegalStateException("Publication action was not appended");
        }
    }

    @Override
    public void selectInstallation(MetadataInstallationSelection selection) {
        MetadataWriteTransaction.requireWriteTransaction();
        Objects.requireNonNull(selection, "selection");
        var current = lock(selection.identity()).orElse(null);
        if (!Objects.equals(current, selection.before())) requireChanged(0);
        if (selection.kind() == MetadataInstallationSelection.Kind.RESTORE && !mapper.canRestore(selection)) requireChanged(0);
        var after = selection.after();
        requireChanged(current == null ? mapper.insertSelection(after) : mapper.selectInstallation(after, current));
        if (mapper.appendSelectionAction(MybatisPlusIdGenerator.nextId(), selection, after) != 1) {
            throw new IllegalStateException("Installation selection action was not appended");
        }
    }

    private static void requireNextVersion(MetadataPublicationHead head, long expectedVersion) {
        Objects.requireNonNull(head, "head");
        if (expectedVersion < 0 || expectedVersion == Long.MAX_VALUE || head.versionNo() != expectedVersion + 1) {
            throw new IllegalArgumentException("Publication head must advance expected version by one");
        }
    }

    private static void requireChanged(int changed) {
        if (changed != 1) throw new ApplicationException(ErrorType.CONFLICT, "METADATA_PUBLICATION_VERSION_CONFLICT", "Publication changed; reload the selected revision");
    }
}
