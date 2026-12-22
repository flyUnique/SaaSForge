package io.saasforge.app.metadatachange.adapter.sandbox;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProfileRow;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.resourceId;

public final class SandboxProfileMetadataVersionProvider implements MetadataVersionProvider {
    private final SandboxConfigurationRepository versions;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public SandboxProfileMetadataVersionProvider(SandboxConfigurationRepository versions, MetadataSnapshotCodec codec) {
        this.versions = versions;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.GLOBAL), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_ALIAS, java.util.Set.of(MetadataScope.APP, MetadataScope.GLOBAL), "SANDBOX_PROFILE_PUBLISHED_VERSION", false, false, "SANDBOX_PROFILE_PUBLICATION_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "SANDBOX_PROFILE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "sandbox:config:read");
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = versions.findProfileHistory(MetadataScope.valueOf(identity.scope().name()), identity.appId(), identity.resourceKey(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = versions.pageProfileHistory(MetadataScope.valueOf(identity.scope().name()), identity.appId(), identity.resourceKey(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(), versions.countProfileHistory(MetadataScope.valueOf(identity.scope().name()), identity.appId(), identity.resourceKey()));
    }
    private SandboxProfileRow parent(MetadataIdentity identity) {
        var parent = versions.latestProfileHistory(MetadataScope.valueOf(identity.scope().name()), identity.appId(), identity.resourceKey()).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (parent.scope() != MetadataScope.valueOf(identity.scope().name()) || !Objects.equals(parent.appId(), identity.appId()) || !parent.code().equals(identity.resourceKey())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, SandboxProfileRow parent, SandboxProfileRow row) {
        var version = row;
        if (version.scope() != MetadataScope.valueOf(identity.scope().name()) || !Objects.equals(version.appId(), identity.appId())
                || !version.code().equals(identity.resourceKey())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("digest", version.digest());
        fields.put("ttlSeconds", version.ttlSeconds());
        fields.put("networkAllowed", version.networkAllowed());
        fields.put("backgroundProcessAllowed", version.backgroundProcessAllowed());
        return support.revision(identity, version.id(), version.version(),
                version.updatedByType() == io.saasforge.security.PrincipalType.SYS_USER ? version.updatedById() : null,
                version.updatedAt(), version.enabled() ? "ENABLED" : "DISABLED", null,
                version.digest(), 1, fields);
    }
}
