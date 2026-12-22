package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;

/** Native permission ownership and shadowing are qualified once, identically for portable source families. */
final class OwnedSourcePermissionRequirements {
    private final IamPermissionBindingCatalog permissions;
    private final PortableArtifactJson json;
    OwnedSourcePermissionRequirements(IamPermissionBindingCatalog permissions, PortableArtifactJson json) {
        this.permissions = Objects.requireNonNull(permissions); this.json = Objects.requireNonNull(json);
    }
    EnvironmentRequirement requirement(NativeMetadataOwner owner, String logicalKey, String sourceCode) {
        var scopes = new ArrayList<NativeMetadataOwner>(); scopes.add(owner);
        if (owner.scope().equals(MetadataScope.TENANT)) scopes.add(new NativeMetadataOwner(MetadataScope.APP, owner.appId(), null));
        if (!owner.scope().equals(MetadataScope.GLOBAL)) scopes.add(new NativeMetadataOwner(MetadataScope.GLOBAL, null, null));
        for (var scope : scopes) {
            var found = permissions.findExact(scope, sourceCode); if (found.isEmpty()) continue;
            var definition = found.get();
            if (!definition.owner().equals(scope) || !definition.code().equals(sourceCode) || !definition.status().equals("ACTIVE")) throw invalid();
            var contract = json.canonicalJson(Map.of("schemaVersion", 1, "resourceCode", definition.resourceCode(), "actionCode", definition.actionCode(), "permissionType", definition.permissionType()));
            return new EnvironmentRequirement(logicalKey, "PERMISSION", contract, json.digest(contract));
        }
        throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("METADATA_SOURCE_PERMISSION_UNAVAILABLE"); }
}
