package io.saasforge.metadatarelease.core;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.BindingSnapshot;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.security.PrincipalType;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.Objects;

/** Separates source tenant provenance, original operation context, and an independently authorized target owner. */
public final class InstallationOwnerResolver {
    private static final PortableArtifactJson JSON = new PortableArtifactJson();
    private final MetadataOwnerAuthorizationPort authorization;
    private final EnvironmentBindingRegistry bindings;

    public InstallationOwnerResolver(MetadataOwnerAuthorizationPort authorization,EnvironmentBindingRegistry bindings) {
        this.authorization = Objects.requireNonNull(authorization,"authorization");
        this.bindings = Objects.requireNonNull(bindings,"bindings");
    }

    public NativeMetadataOwner resolve(ReleaseAccess access,PortableArtifact artifact,Map<String,BindingSnapshot> snapshots) {
        Objects.requireNonNull(artifact,"artifact");
        return resolve(access, artifact.ref().key(), artifact.environmentRequirements(), snapshots, ReleasePreflightService.INSTALL_PERMISSION);
    }

    public NativeMetadataOwner resolve(ReleaseAccess access, ArtifactKey source, java.util.List<EnvironmentRequirement> requirements,
            Map<String,BindingSnapshot> snapshots, String permission) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw new IllegalStateException("RELEASE_OWNER_RESOLUTION_IN_TRANSACTION");
        Objects.requireNonNull(access,"access"); Objects.requireNonNull(source,"source"); Objects.requireNonNull(snapshots,"snapshots");
        if (access.actor().type() != PrincipalType.SYS_USER || !access.securityContext().hasPermission(permission))
            throw new IllegalArgumentException("RELEASE_TARGET_OWNER_DENIED");
        if (!source.metadataScope().equals("GLOBAL") && !access.appCode().equals(source.appCode()))
            throw new IllegalArgumentException("RELEASE_APP_SCOPE_MISMATCH");
        NativeMetadataOwner owner = switch (source.metadataScope()) {
            case "GLOBAL" -> {
                if (!access.securityContext().isSuperAdmin()) throw new IllegalArgumentException("RELEASE_GLOBAL_OWNER_DENIED");
                yield new NativeMetadataOwner(MetadataScope.GLOBAL,null,null);
            }
            case "APP" -> new NativeMetadataOwner(MetadataScope.APP,access.appId(),null);
            case "TENANT" -> {
                var expected = tenantRequirement(source);
                if (!requirements.contains(expected))
                    throw new IllegalArgumentException("RELEASE_TARGET_OWNER_REQUIREMENT_MISSING");
                var snapshot = snapshots.get(expected.logicalKey());
                if (snapshot == null || !expected.logicalKey().equals(snapshot.logicalKey()) || !(snapshot.value() instanceof BindingValue.Tenant))
                    throw new IllegalArgumentException("RELEASE_TARGET_OWNER_BINDING_REQUIRED");
                if (!bindings.revalidate(new BindingScope(access,new NativeMetadataOwner(MetadataScope.APP,access.appId(),null),permission),expected,snapshot.target()).valid())
                    throw new IllegalArgumentException("RELEASE_TARGET_OWNER_BINDING_CHANGED");
                yield new NativeMetadataOwner(MetadataScope.TENANT,access.appId(),((BindingValue.Tenant) snapshot.value()).tenantId());
            }
            default -> throw new IllegalArgumentException("RELEASE_TARGET_OWNER_SCOPE_INVALID");
        };
        authorization.requireAllowed(access.securityContext(),owner,permission);
        return owner;
    }

    public static EnvironmentRequirement tenantRequirement(ArtifactKey source) {
        if (!source.metadataScope().equals("TENANT")) throw new IllegalArgumentException("RELEASE_TENANT_REQUIREMENT_SCOPE_INVALID");
        var contract = JSON.canonicalJson(Map.of("sourceAppCode",source.appCode(),"sourceTenantCode",source.tenantCode()));
        var digest = JSON.digest(contract);
        return new EnvironmentRequirement("owner:tenant:"+digest,"TENANT",contract,digest);
    }
}
