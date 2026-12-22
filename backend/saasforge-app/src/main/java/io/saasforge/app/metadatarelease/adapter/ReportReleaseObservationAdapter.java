package io.saasforge.app.metadatarelease.adapter;


import io.saasforge.metadatarelease.core.ReleaseReferenceGuard;
import io.saasforge.metadatarelease.core.routing.RouteObservationService;
import io.saasforge.metadatachange.core.MetadataIdentity;

import io.saasforge.reporting.application.operations.ReportOperationsQueryService;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.Objects;

public final class ReportReleaseObservationAdapter
        implements RouteObservationService.ObservationPort, ReleaseReferenceGuard.ReleaseReferencePort {

    private final JdbcTemplate jdbc;
    private final ReportOperationsQueryService operations;

    public ReportReleaseObservationAdapter(
            DataSource dataSource,
            ReportOperationsQueryService operations
    ) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(dataSource, "dataSource"));
        this.operations = Objects.requireNonNull(operations, "operations");
    }

    @Override
    public String resourceType() { return "REPORT_VERSION"; }
    @Override
    public RouteObservationService.Summary summarize(MetadataIdentity identity,long revision,java.util.List<String> candidateVersions,Instant from,Instant to) {
        if(identity.scope()!=io.saasforge.metadata.MetadataScope.APP) throw new IllegalArgumentException("REPORT_ROUTE_SCOPE_UNSUPPORTED");
        var result=operations.releaseObservation(identity.appId(),identity.resourceKey(),candidateVersions,revision,from,to);
        return new RouteObservationService.Summary(result.sampleCount(),result.failureCount());
    }

    @Override
    public ReleaseReferenceGuard.Reference findReference(
            Long appId,
            String resourceType,
            Long versionId
    ) {
        if (!"REPORT_VERSION".equals(resourceType)) {
            return null;
        }
        Long setReferences = jdbc.queryForObject("""
                select count(*) from metadata_release_set_member
                where app_id = ? and resource_type = 'REPORT_VERSION' and local_version_id = ?
                """, Long.class, appId, versionId);
        if (setReferences != null && setReferences > 0) {
            return new ReleaseReferenceGuard.Reference("RELEASE_SET_MEMBER", setReferences);
        }
        var reference = operations.versionReference(appId, versionId);
        return reference == null ? null : new ReleaseReferenceGuard.Reference(
                reference.referenceType(), reference.referenceCount());
    }

}
