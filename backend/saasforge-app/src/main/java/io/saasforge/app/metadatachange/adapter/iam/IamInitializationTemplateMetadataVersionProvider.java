package io.saasforge.app.metadatachange.adapter.iam;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.iam.core.initialization.IamTenantAppInitializationRepository;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplate;
import io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateVersion;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.core.NativeMetadataVersionSupport;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.security.SecurityContext;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.Set;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.notFound;
import static io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport.resourceId;

public final class IamInitializationTemplateMetadataVersionProvider implements MetadataVersionProvider {
    private final IamTenantAppInitializationRepository versions;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;
    public IamInitializationTemplateMetadataVersionProvider(IamTenantAppInitializationRepository versions, MetadataSnapshotCodec codec) {
        this.versions = versions;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.EXPLICIT_REVISION, java.util.Set.of(MetadataScope.APP), "INITIALIZATION_TEMPLATE_REFERENCE", false, false, "INITIALIZATION_PLAN_PINS_TEMPLATE", null);
    }
    @Override public String resourceType() { return "IAM_INITIALIZATION_TEMPLATE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        io.saasforge.iam.application.IamInitializationTargetAccess.require(context, identity.appId(), "read");
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        return getForTargetApp(context, identity, revisionId);
    }
    public MetadataRevision getForTargetApp(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireTarget(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = versions.findExactVersion(identity.appId(), parent.templateId(), revisionId).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!revisionId.equals(version.versionId())) throw notFound();
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        return listForTargetApp(context, identity, pageNo, pageSize);
    }
    public MetadataRevisionPage listForTargetApp(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireTarget(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = versions.pageExactVersions(identity.appId(), parent.templateId(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(), versions.countExactVersions(identity.appId(), parent.templateId()));
    }
    private void requireTarget(SecurityContext context, MetadataIdentity identity) {
        if (identity.scope() != MetadataScope.APP || !resourceType().equals(identity.resourceType())) throw notFound();
        io.saasforge.iam.application.IamInitializationTargetAccess.require(context, identity.appId(), "read");
    }
    private IamTenantAppInitializationTemplate parent(MetadataIdentity identity) {
        var parent = versions.findExactTemplate(identity.appId(), resourceId(identity)).orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!identity.appId().equals(parent.appId()) || !resourceId(identity).equals(parent.templateId())) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, IamTenantAppInitializationTemplate parent, IamTenantAppInitializationTemplateVersion row) {
        var version = row;
        if (!identity.appId().equals(version.appId()) || !parent.templateId().equals(version.templateId())) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("description", version.description());
        fields.put("roles", version.roles());
        fields.put("dataScopes", version.dataScopes());
        fields.put("rolePermissionGrants", version.rolePermissionGrants());
        fields.put("roleDataScopeGrants", version.roleDataScopeGrants());
        return support.revision(identity, version.versionId(), version.versionNo(),
                version.createdByType() == io.saasforge.security.PrincipalType.SYS_USER ? version.createdById() : null,
                version.createdAt(), version.status().name(), version.versionId().equals(parent.activeVersionId())
                        && parent.status() == io.saasforge.iam.core.initialization.IamTenantAppInitializationTemplateStatus.ACTIVE
                        && version.status() == io.saasforge.iam.core.initialization.IamTenantAppInitializationVersionStatus.PUBLISHED,
                version.versionId() + ":" + support.snapshot(1, fields).digest(), 1, fields);
    }
}
