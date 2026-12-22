package io.saasforge.app.metadatachange.adapter.exchange;

import io.saasforge.app.metadatachange.adapter.NativeMetadataProviderSupport;

import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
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

public final class ExchangeQueryMetadataVersionProvider implements MetadataVersionProvider {
    private final ExchangeQueryRepository repository;
    private final NativeMetadataVersionSupport support;
    private final MetadataSnapshotCodec codec;

    public ExchangeQueryMetadataVersionProvider(ExchangeQueryRepository repository, MetadataSnapshotCodec codec) {
        this.repository = repository;
        this.codec = codec.withMaximumBytes(maximumSnapshotBytes());
        this.support = new NativeMetadataVersionSupport(resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT), this.codec);
    }

    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.NATIVE_ALIAS, java.util.Set.of(MetadataScope.APP, MetadataScope.TENANT), "QUERY_PUBLISHED_VERSION_AND_CONFIG", false, false, "QUERY_PUBLICATION_AND_CONFIG_IS_NATIVE_AUTHORITY", null);
    }
    @Override public String resourceType() { return "EXCHANGE_QUERY"; }
    @Override public int maximumSnapshotBytes() { return MetadataSnapshotCodec.MAXIMUM_PROJECTION_BYTES; }
    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        support.requireReadContext(context, identity);
        NativeMetadataProviderSupport.requirePermission(context, ExchangePermissionCodes.QUERY_READ);
        // Native management reserves PLATFORM drafts and history to the current App's super administrator.
        if (identity.scope() == MetadataScope.APP && !context.isSuperAdmin()) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_ACCESS_DENIED", "Platform metadata management requires SUPER_ADMIN");
        }
    }
    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        NativeMetadataVersionSupport.requireRevisionId(revisionId);
        var parent = parent(identity);
        var version = repository.findExactVersion(identity.appId(), identity.tenantId(), parent.queryId(), revisionId)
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
        var rows = repository.pageExactVersions(identity.appId(), identity.tenantId(), parent.queryId(), offset, pageSize);
        return new MetadataRevisionPage(rows.stream().map(row -> revision(identity, parent, row)).toList(),
                repository.countExactVersions(identity.appId(), identity.tenantId(), parent.queryId()));
    }
    private ExchangeQuery parent(MetadataIdentity identity) {
        var parent = (identity.scope() == MetadataScope.APP
                ? repository.findAppShared(identity.appId(), resourceId(identity))
                : repository.findForManagement(identity.appId(), identity.tenantId(), resourceId(identity)))
                .orElseThrow(NativeMetadataProviderSupport::notFound);
        if (!resourceId(identity).equals(parent.queryId()) || !Objects.equals(identity.tenantId(), parent.tenantId())
                || parent.scope() != (identity.scope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT)) throw notFound();
        return parent;
    }
    private MetadataRevision revision(MetadataIdentity identity, ExchangeQuery parent, ExchangeQueryVersion version) {
        if (!parent.queryId().equals(version.queryId()) || version.status() == ExchangeVersionStatus.SEALED) throw notFound();
        var fields = new LinkedHashMap<String, Object>();
        fields.put("source", version.source());
        fields.put("sql", version.sql());
        fields.put("dataScope", version.dataScope());
        fields.put("dataSourceId", version.dataSourceId());
        fields.put("dataSourceVersionId", version.dataSourceVersionId());
        fields.put("dataSourceVersionDigest", version.dataSourceVersionDigest());
        fields.put("parameterSchemaJson", codec.jsonValue(version.parameterSchemaJson()));
        fields.put("outputSchemaJson", codec.jsonValue(version.outputSchemaJson()));
        fields.put("maxRows", version.maxRows());
        fields.put("queryTimeoutSeconds", version.queryTimeoutSeconds());
        fields.put("securityScopeContract", version.securityScopeContract());
        fields.put("securityScopeContractDigest", version.securityScopeContractDigest());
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
