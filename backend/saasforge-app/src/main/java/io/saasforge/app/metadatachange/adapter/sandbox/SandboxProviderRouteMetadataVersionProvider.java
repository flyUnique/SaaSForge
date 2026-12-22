package io.saasforge.app.metadatachange.adapter.sandbox;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.sandbox.port.SandboxConfigurationRepository.SandboxProviderRouteRow;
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

public final class SandboxProviderRouteMetadataVersionProvider implements MetadataVersionProvider {
    private final SandboxConfigurationRepository versions;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public SandboxProviderRouteMetadataVersionProvider(SandboxConfigurationRepository versions, MetadataSnapshotCodec codec) {
        this.versions = versions;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.GLOBAL), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_CHANNEL, java.util.Set.of(MetadataScope.APP, MetadataScope.GLOBAL), "SANDBOX_PROVIDER_ROUTE_PRECEDENCE", false, false, "PROVIDER_SELECTION_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "SANDBOX_PROVIDER_ROUTE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, "sandbox:config:read");
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = versions.findProviderRouteHistory(MetadataScope.valueOf(identity.scope().name()), identity.appId(), identity.resourceKey(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = versions.pageProviderRouteHistory(MetadataScope.valueOf(identity.scope().name()), identity.appId(), identity.resourceKey(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(), versions.countProviderRouteHistory(MetadataScope.valueOf(identity.scope().name()), identity.appId(), identity.resourceKey()));
    }
    private SandboxProviderRouteRow parent(MetadataIdentity identity) {
        var parent = versions.latestProviderRouteHistory(MetadataScope.valueOf(identity.scope().name()), identity.appId(), identity.resourceKey()).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (parent.scope() != MetadataScope.valueOf(identity.scope().name()) || !Objects.equals(parent.appId(), identity.appId()) || !parent.code().equals(identity.resourceKey())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, SandboxProviderRouteRow parent, SandboxProviderRouteRow row) {
        var version = row;
        if (version.scope() != MetadataScope.valueOf(identity.scope().name()) || !Objects.equals(version.appId(), identity.appId())
                || !version.code().equals(identity.resourceKey())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("templateScope", version.templateScope());
        fields.put("templateAppId", version.templateAppId());
        fields.put("templateCode", version.templateCode());
        fields.put("templateVersion", version.templateVersion());
        fields.put("templateDigest", version.templateDigest());
        fields.put("providerCode", version.providerCode());
        fields.put("protocolVersion", version.protocolVersion());
        fields.put("routeDigest", version.routeDigest());
        fields.put("routeSnapshot", codec.jsonValue(version.routeSnapshot()));
        return support.revision(identity, version.id(), version.version(),
                version.updatedByType() == io.saasforge.security.PrincipalType.SYS_USER ? version.updatedById() : null,
                version.updatedAt(), version.enabled() ? "ENABLED" : "DISABLED", null,
                version.routeDigest(), 1, fields);
    }
}
