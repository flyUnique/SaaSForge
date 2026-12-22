package io.saasforge.metadatachange.application;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatachange.application.MetadataWriteTransaction;
import io.saasforge.metadatachange.core.MetadataChangeCommand;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataResourceRegistry;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.port.MetadataOwnedResourceAccessPolicy;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/** Exact-owner history access without changing the original session, actor or audit entry. */
public final class OwnedMetadataChangeService {
    private final MetadataRevisionRepository repository;
    private final MetadataResourceRegistry registry;
    private final MetadataOwnerAuthorizationPort authority;
    private final Clock clock;

    public OwnedMetadataChangeService(MetadataRevisionRepository repository, MetadataResourceRegistry registry,
            MetadataOwnerAuthorizationPort authority, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.registry = Objects.requireNonNull(registry);
        this.authority = Objects.requireNonNull(authority);
        this.clock = Objects.requireNonNull(clock);
    }

    public MetadataRevision append(SecurityContext original, NativeMetadataOwner owner, MetadataChangeCommand command) {
        MetadataWriteTransaction.requireWriteTransaction();
        require(original, owner, command.identity(), true);
        if (command.operation() == MetadataOperation.RESTORE) require(original, owner, command.identity(), false);
        return MetadataRevisionAppendSupport.append(original, command, repository, registry, clock);
    }

    public Optional<MetadataRevision> find(SecurityContext original, NativeMetadataOwner owner, MetadataIdentity identity, Long id) {
        if (id == null || id <= 0) throw new IllegalArgumentException("METADATA_OWNED_REVISION_ID_REQUIRED");
        require(original, owner, identity, false);
        return switch (identity.scope()) {
            case APP -> repository.findApp(identity.appId(), identity.resourceType(), identity.resourceKey(), id);
            case TENANT -> repository.findTenant(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey(), id);
            case GLOBAL -> repository.findGlobal(identity.resourceType(), identity.resourceKey(), id);
        };
    }

    public Optional<MetadataRevision> latest(SecurityContext original, NativeMetadataOwner owner, MetadataIdentity identity) {
        require(original, owner, identity, false);
        var page = switch (identity.scope()) {
            case APP -> repository.listApp(identity.appId(), identity.resourceType(), identity.resourceKey(), 0, 1);
            case TENANT -> repository.listTenant(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey(), 0, 1);
            case GLOBAL -> repository.listGlobal(identity.resourceType(), identity.resourceKey(), 0, 1);
        };
        return page.items().stream().findFirst();
    }

    public Optional<MetadataRevision> findVersion(SecurityContext original, NativeMetadataOwner owner, MetadataIdentity identity, long version) {
        if (version <= 0) throw new IllegalArgumentException("METADATA_OWNED_SOURCE_VERSION_REQUIRED");
        require(original, owner, identity, false);
        return switch (identity.scope()) {
            case APP -> repository.findAppVersion(identity.appId(), identity.resourceType(), identity.resourceKey(), version);
            case TENANT -> repository.findTenantVersion(identity.appId(), identity.tenantId(), identity.resourceType(), identity.resourceKey(), version);
            case GLOBAL -> repository.findGlobalVersion(identity.resourceType(), identity.resourceKey(), version);
        };
    }

    private void require(SecurityContext original, NativeMetadataOwner owner, MetadataIdentity identity, boolean write) {
        Objects.requireNonNull(owner); Objects.requireNonNull(identity);
        if (original == null || original.actor().actorType() != PrincipalType.SYS_USER
                || original.authMethod() != AuthenticationMethod.BEARER
                || !owner.scope().equals(identity.scope()) || !Objects.equals(owner.appId(), identity.appId())
                || !Objects.equals(owner.tenantId(), identity.tenantId())
                || identity.scope() != MetadataScope.GLOBAL && !Objects.equals(original.appId(), owner.appId())) {
            throw new IllegalArgumentException("METADATA_OWNED_IDENTITY_MISMATCH");
        }
        registry.requireStored(identity.resourceType());
        if (!(registry.policy(identity.resourceType()) instanceof MetadataOwnedResourceAccessPolicy policy)
                || !policy.ownedScopes().contains(identity.scope())) {
            throw new IllegalArgumentException("METADATA_OWNED_POLICY_REQUIRED");
        }
        String permission = write ? policy.ownedWritePermission() : policy.ownedReadPermission();
        if (permission == null || permission.isBlank()) throw new IllegalArgumentException("METADATA_OWNED_PERMISSION_REQUIRED");
        var authorized = authority.requireAllowed(original, owner, permission);
        if (authorized == null || !authorized.owner().equals(owner)) {
            throw new IllegalArgumentException("METADATA_OWNED_AUTHORIZATION_MISMATCH");
        }
    }
}
