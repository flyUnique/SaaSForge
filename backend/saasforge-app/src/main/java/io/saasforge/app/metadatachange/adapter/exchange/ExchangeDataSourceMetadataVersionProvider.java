package io.saasforge.app.metadatachange.adapter.exchange;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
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

public final class ExchangeDataSourceMetadataVersionProvider implements MetadataVersionProvider {
    private final ExchangeDataSourceRepository repository;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;

    public ExchangeDataSourceMetadataVersionProvider(ExchangeDataSourceRepository repository, MetadataSnapshotCodec codec) {
        this.repository = repository;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        this.support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.EXPLICIT_REVISION, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "DATA_SOURCE_VERSION_AND_CONFIG_BINDING", false, false, "DATA_SOURCE_REQUIRES_EXPLICIT_QUERY_BINDING", null);
    }
    @Override public String resourceType() { return "EXCHANGE_DATA_SOURCE"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_READ);
        // Native management reserves PLATFORM drafts and history to the current App's super administrator.
        if (identity.scope() == MetadataScope.APP && !context.isSuperAdmin()) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_ACCESS_DENIED", "Platform metadata management requires SUPER_ADMIN");
        }
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = repository.findExactVersion(identity.appId(), identity.tenantId(), parent.dataSourceId(), revisionId)
                .orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!revisionId.equals(version.versionId())) throw notFound();
        var result = revision(identity, parent, version);
        if (!revisionId.equals(result.id())) throw notFound();
        return result;
    }
    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        int offset = NativeMetadataVersionSupport.requirePage(pageNo, pageSize);
        var parent = parent(identity);
        var rows = repository.pageExactVersions(identity.appId(), identity.tenantId(), parent.dataSourceId(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(),
                repository.countExactVersions(identity.appId(), identity.tenantId(), parent.dataSourceId()));
    }
    private ExchangeDataSource parent(MetadataIdentity identity) {
        var parent = (identity.scope() == MetadataScope.APP
                ? repository.findAppShared(identity.appId(), resourceId(identity))
                : repository.findForManagement(identity.appId(), identity.tenantId(), resourceId(identity)))
                .orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!resourceId(identity).equals(parent.dataSourceId()) || !Objects.equals(identity.tenantId(), parent.tenantId())
                || parent.scope() != (identity.scope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT)) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, ExchangeDataSource parent, ExchangeDataSourceVersion version) {
        if (!parent.dataSourceId().equals(version.dataSourceId()) || version.status() == ExchangeVersionStatus.SEALED) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("source", version.source());
        fields.put("databaseType", version.databaseType());
        fields.put("credentialMode", version.credentialMode());
        fields.put("configRef", version.configRef());
        fields.put("connectionConfigJson", codec.jsonValue(version.connectionConfigJson()));
        fields.put("resourcePolicyJson", codec.jsonValue(version.resourcePolicyJson()));
        fields.put("tenantIsolationMode", version.tenantIsolationMode());
        // Native drafts have no last-edit timestamp; registered CODE exposes its actual immutable action facts.
        var codeAudit = version.audit().codeAudit();
        if (codeAudit != null) fields.put("codeAudit", codeAudit);
        var action = codeAudit == null ? null : codeAudit.latestAction();
        return support.revision(identity, version.versionId(), version.versionNo(),
                action == null ? version.audit().lastEditedBy() : action.execution().actorId(),
                action == null ? null : action.occurredAt(),
                version.status().name(), parent.enabled() && version.versionId().equals(parent.currentPublishedVersionId())
                        && version.status() == ExchangeVersionStatus.PUBLISHED,
                version.versionId() + ":" + version.contentDigest() + (codeAudit == null ? "" : ":" + ExchangeContentDigest.sha256(
                        codeAudit.registration(), codeAudit.publication(), codeAudit.retirement())), 1, fields);
    }
}
