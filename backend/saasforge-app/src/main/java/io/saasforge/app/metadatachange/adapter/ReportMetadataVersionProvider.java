package io.saasforge.app.metadatachange.adapter;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadatachange.core.MetadataAccess;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatachange.port.MetadataVersionProvider;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.security.SecurityContext;
import java.util.Set;

/** Read-only native projection. Report publication and restoration remain report-owned operations. */
public final class ReportMetadataVersionProvider implements MetadataVersionProvider {
    private static final int MAXIMUM_SOURCE_BYTES = 1024 * 1024;
    private static final int MAXIMUM_DISPLAY_BYTES = 2 * MAXIMUM_SOURCE_BYTES;
    private static final Set<String> CONTENT_FIELDS = Set.of("schemaVersion", "title", "parameters", "datasets",
            "workbook", "resultSlots", "presentation", "zoneId", "locale");
    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportAccessPolicy access;
    private final ReportCanonicalJson json;
    private final MetadataSnapshotCodec codec;

    public ReportMetadataVersionProvider(ReportDefinitionRepository definitions, ReportVersionRepository versions,
                                         ReportAccessPolicy access, ReportCanonicalJson json, MetadataSnapshotCodec codec) {
        this.definitions = definitions;
        this.versions = versions;
        this.access = access;
        this.json = json;
        this.codec = codec.withMaximumBytes(MAXIMUM_DISPLAY_BYTES);
    }


    @Override public io.saasforge.metadatachange.core.MetadataRuntimeSupport runtimeSupport() {
        return new io.saasforge.metadatachange.core.MetadataRuntimeSupport(
                io.saasforge.metadatachange.core.MetadataRuntimeSupport.Selector.ROUTE, java.util.Set.of(MetadataScope.APP), "REPORT_DEFINITION_CURRENT_PUBLISHED", true, true, null, "REPORT_VERSION");
    }
    @Override public String resourceType() { return "REPORT"; }
    @Override public int maximumSnapshotBytes() { return MAXIMUM_DISPLAY_BYTES; }

    @Override public void requireRead(SecurityContext context, MetadataIdentity identity) {
        MetadataAccess.requireContext(context, identity);
        if (identity.scope() != MetadataScope.APP || !resourceType().equals(identity.resourceType())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "METADATA_ACCESS_DENIED", "REPORT requires APP scope");
        }
        access.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_READ);
    }

    @Override public MetadataRevision get(SecurityContext context, MetadataIdentity identity, Long revisionId) {
        requireRead(context, identity);
        if (revisionId == null || revisionId <= 0) throw new IllegalArgumentException("Positive revisionId required");
        var definition = definition(identity);
        var version = versions.findById(identity.appId(), revisionId).orElseThrow(ReportMetadataVersionProvider::notFound);
        if (!revisionId.equals(version.id())) throw notFound();
        return revision(identity, definition, version);
    }

    @Override public MetadataRevisionPage list(SecurityContext context, MetadataIdentity identity, int pageNo, int pageSize) {
        requireRead(context, identity);
        if (pageNo < 1 || pageNo > 100000 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("Invalid metadata pagination");
        }
        var definition = definition(identity);
        var page = versions.pageByDefinition(identity.appId(), definition.id(), Math.multiplyExact(pageNo - 1, pageSize), pageSize);
        return new MetadataRevisionPage(page.items().stream().map(version -> revision(identity, definition, version)).toList(), page.total());
    }

    private ReportDefinition definition(MetadataIdentity identity) {
        var definition = definitions.findByCode(identity.appId(), identity.resourceKey()).orElseThrow(ReportMetadataVersionProvider::notFound);
        if (!identity.appId().equals(definition.appId()) || !identity.resourceKey().equals(definition.code())) throw notFound();
        return definition;
    }

    private MetadataRevision revision(MetadataIdentity identity, ReportDefinition definition, ReportVersion version) {
        if (!identity.appId().equals(version.appId()) || !definition.id().equals(version.reportDefinitionId())) throw notFound();
        // Reporting accepts at most 1 MiB of original content. Quoting IDs can expand the display projection.
        MetadataSnapshotCodec.requireSize(json.write(version.payload()), MAXIMUM_SOURCE_BYTES);
        // Display snapshot digest and authoritative native content digest deliberately have different semantics.
        String contentRevision = version.id() + ":" + version.versionNo() + ":" + version.currentDefinitionContentDigest();
        var reference = new io.saasforge.metadatachange.core.MetadataContentReference(identity, version.id(), contentRevision,
                version.payload().schemaVersion(), null, null);
        var snapshot = codec.encode(reference, () -> ReportMetadataSnapshotJson.write(json, version.payload()), CONTENT_FIELDS);
        boolean effective = definition.enabled() && version.id().equals(definition.currentPublishedVersionId())
                && version.status() == ReportVersionStatus.PUBLISHED;
        // Native rows preserve real last modifier, but do not contain entry App/tenant or a full action history.
        return new MetadataRevision(version.id(), identity, version.revisionNo(), null, null, snapshot, null,
                version.audit().updatedBy(), null, null, version.audit().updatedAt(), version.status().name(), effective,
                contentRevision, "REPORT_NATIVE_RESTORE_UNSUPPORTED");
    }

    private static ApplicationException notFound() {
        return new ApplicationException(ErrorType.NOT_FOUND, "METADATA_REVISION_NOT_FOUND", "Report metadata version not found");
    }
}
