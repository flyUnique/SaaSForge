package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportSecurityDigests;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.port.ReportExecutionRepository;
import io.saasforge.reporting.application.port.ReportResultSnapshotRepository;
import io.saasforge.reporting.domain.execution.ReportExecution;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class ReportSnapshotAccessAuthorizer {

    private final ReportAccessPolicy accessPolicy;
    private final ReportExecutionRepository executions;
    private final ReportResultSnapshotRepository snapshots;
    private final ReportSecurityDigests digests;

    public ReportSnapshotAccessAuthorizer(
            ReportAccessPolicy accessPolicy,
            ReportExecutionRepository executions,
            ReportResultSnapshotRepository snapshots,
            ReportSecurityDigests digests
    ) {
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.executions = Objects.requireNonNull(executions, "executions");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.digests = Objects.requireNonNull(digests, "digests");
    }

    public AuthorizedSnapshot authorizeView(SecurityContext context, Long snapshotId) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.SNAPSHOT_VIEW);
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.DEFINITION_READ);
        return authorizeCurrentContext(context, requiredId(snapshotId));
    }

    public AuthorizedSnapshot authorizeExecutionResult(SecurityContext context, Long snapshotId) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.EXECUTION_RUN);
        return authorizeCurrentContext(context, requiredId(snapshotId));
    }

    public AuthorizedSnapshot authorizeExport(SecurityContext context, Long snapshotId) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.SNAPSHOT_EXPORT);
        return authorizeView(context, snapshotId);
    }

    public AuthorizedSnapshot authorizeBackgroundExport(SecurityContext context, Long snapshotId) {
        requireTrustedRuntime(context, ReportingPermissionCodes.SNAPSHOT_EXPORT);
        requireTrustedRuntime(context, ReportingPermissionCodes.SNAPSHOT_VIEW);
        requireTrustedRuntime(context, ReportingPermissionCodes.DEFINITION_READ);
        return authorizeCurrentContext(context, requiredId(snapshotId));
    }

    private AuthorizedSnapshot authorizeCurrentContext(SecurityContext context, Long snapshotId) {
        ReportResultSnapshot snapshot = snapshots.findById(context.appId(), context.tenantId(), snapshotId)
                .orElseThrow(ReportSnapshotAccessAuthorizer::notFound);
        ReportExecution execution = executions.findById(
                        context.appId(), context.tenantId(), snapshot.executionId())
                .orElseThrow(ReportSnapshotAccessAuthorizer::notFound);
        if (!Objects.equals(execution.snapshotId(), snapshot.id())
                || !Objects.equals(execution.executionPrincipalId(), context.actor().actorId())) {
            throw new ReportingRuntimeException(ReportingErrorCode.FORBIDDEN, "REPORT_FORBIDDEN");
        }
        if (!Objects.equals(execution.dataScopeDigest(), digests.dataScope(context))
                || !Objects.equals(execution.securityDigest(), digests.securityContext(context))) {
            throw new ReportingRuntimeException(ReportingErrorCode.SECURITY_CONTEXT_CHANGE,
                    "REPORT_SECURITY_CONTEXT_CHANGED");
        }
        return new AuthorizedSnapshot(snapshot, execution);
    }

    private static Long requiredId(Long value) {
        if (value == null || value <= 0) {
            throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST,
                    "REPORT_INVALID_REQUEST");
        }
        return value;
    }

    private static ReportingRuntimeException notFound() {
        return new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
    }

    private static void requireTrustedRuntime(SecurityContext context, String permissionCode) {
        if (!ReportingPermissionCodes.all().contains(permissionCode)
                || context == null
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0
                || context.appId() == null
                || context.appId() <= 0
                || context.tenantId() == null
                || context.tenantId() <= 0
                || !context.hasPermission(permissionCode)) {
            throw forbidden();
        }
    }

    private static ReportingRuntimeException forbidden() {
        return new ReportingRuntimeException(ReportingErrorCode.FORBIDDEN, "REPORT_FORBIDDEN");
    }

    public record AuthorizedSnapshot(ReportResultSnapshot snapshot, ReportExecution execution) {
        public AuthorizedSnapshot {
            Objects.requireNonNull(snapshot, "snapshot");
            Objects.requireNonNull(execution, "execution");
        }
    }
}
