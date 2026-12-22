package io.saasforge.reporting.application.management;

import io.saasforge.reporting.adapter.persistence.mybatis.ReportManagementQueryMapper;
import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public final class ReportManagementQueryService {

    private final ReportManagementQueryMapper mapper;
    private final ReportAccessPolicy accessPolicy;

    public ReportManagementQueryService(ReportManagementQueryMapper mapper) {
        this(mapper, new ReportAccessPolicy());
    }

    public ReportManagementQueryService(ReportManagementQueryMapper mapper, ReportAccessPolicy accessPolicy) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
    }

    public ReportExecutionPage pageExecutions(SecurityContext context, ReportExecutionPageQuery query) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.EXECUTION_READ);
        return pageExecutionsForTenant(context.tenantId(), query.withSourceAppId(context.appId()));
    }

    public List<ReportExecutionRequesterOption> listExecutionRequesters(SecurityContext context, String keyword) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.EXECUTION_READ);
        return mapper.listExecutionRequesters(context.tenantId(), context.appId(), normalizeKeyword(keyword), 100);
    }

    ReportExecutionPage pageExecutionsForTenant(Long tenantId, ReportExecutionPageQuery query) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(query, "query");
        return new ReportExecutionPage(mapper.pageExecutions(tenantId, query), mapper.countExecutions(tenantId, query));
    }

    public ReportSnapshotPage pageSnapshots(SecurityContext context, ReportSnapshotPageQuery query) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.SNAPSHOT_VIEW);
        return pageSnapshotsForTenant(context.tenantId(), query.withSourceAppId(context.appId()));
    }

    ReportSnapshotPage pageSnapshotsForTenant(Long tenantId, ReportSnapshotPageQuery query) {
        Objects.requireNonNull(tenantId, "tenantId");
        Objects.requireNonNull(query, "query");
        return new ReportSnapshotPage(mapper.pageSnapshots(tenantId, query), mapper.countSnapshots(tenantId, query));
    }

    public ReportExportPage pageSnapshotExports(SecurityContext context, Long snapshotId, ReportExportPageQuery query) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.SNAPSHOT_EXPORT);
        Objects.requireNonNull(snapshotId, "snapshotId");
        Objects.requireNonNull(query, "query");
        ReportExportPageQuery scopedQuery = query.withSourceAppId(context.appId());
        return new ReportExportPage(mapper.pageSnapshotExports(context.tenantId(), snapshotId, scopedQuery),
                mapper.countSnapshotExports(context.tenantId(), snapshotId, scopedQuery));
    }

    private static String normalizeKeyword(String keyword) {
        if (keyword == null || keyword.isBlank()) {
            return null;
        }
        return keyword.trim();
    }
}
