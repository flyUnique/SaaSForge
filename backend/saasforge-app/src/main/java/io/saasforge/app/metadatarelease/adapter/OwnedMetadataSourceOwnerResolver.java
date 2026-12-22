package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import java.util.Objects;

/** Explicit source ownership; the owning module independently refreshes its read authority. */
public final class OwnedMetadataSourceOwnerResolver {
    private final IamAuthenticationService authentication;
    public OwnedMetadataSourceOwnerResolver(IamAuthenticationService authentication) { this.authentication = Objects.requireNonNull(authentication); }
    public NativeMetadataOwner resolve(ReleaseAccess original, ArtifactKey key) {
        Objects.requireNonNull(original); Objects.requireNonNull(key);
        if (original.actor().type() != PrincipalType.SYS_USER || original.securityContext().authMethod() != AuthenticationMethod.BEARER
                || !key.metadataScope().equals("GLOBAL") && !original.appCode().equals(key.appCode())) throw denied();
        return switch (key.metadataScope()) {
            case "GLOBAL" -> new NativeMetadataOwner(MetadataScope.GLOBAL, null, null);
            case "APP" -> new NativeMetadataOwner(MetadataScope.APP, original.appId(), null);
            case "TENANT" -> {
                var matches = authentication.availableTenants(original.actor().id(), original.appId()).stream()
                        .filter(value -> value.tenantCode().equals(key.tenantCode())).toList();
                if (matches.size() != 1) throw denied();
                yield new NativeMetadataOwner(MetadataScope.TENANT, original.appId(), matches.getFirst().tenantId());
            }
            default -> throw denied();
        };
    }
    public ArtifactKey key(ReleaseAccess access, NativeMetadataOwner owner, String type, String code) {
        if (owner.scope().equals(MetadataScope.GLOBAL)) throw denied();
        if (!owner.appId().equals(access.appId())) throw denied();
        String tenantCode = null;
        if (owner.scope().equals(MetadataScope.TENANT)) {
            var tenants = authentication.availableTenants(access.actor().id(), access.appId()).stream()
                    .filter(value -> value.tenantId().equals(owner.tenantId())).toList();
            if (tenants.size() != 1) throw denied();
            tenantCode = tenants.getFirst().tenantCode();
        }
        var key = new ArtifactKey(type, owner.scope().name(), access.appCode(), tenantCode, code);
        if (!resolve(access, key).equals(owner)) throw denied();
        return key;
    }
    private static IllegalArgumentException denied() { return new IllegalArgumentException("METADATA_RELEASE_SOURCE_OWNER_DENIED"); }
}
