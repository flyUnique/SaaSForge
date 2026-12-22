package io.saasforge.app.credential.jdbc;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.core.AsyncJobStatus;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.bi.application.dashboard.BiDashboardShareAuthorityService;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourceAccessDeniedException;
import io.saasforge.dataexchange.application.export.DataExchangeExportApplicationService;
import io.saasforge.dataexchange.application.export.ExportJobPayload;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeReleaseAccessPort;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.application.port.ExportExecutionContextResolver;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.reporting.application.port.ReportDatasetExecutionReference;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.ExecutionScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.sharelink.application.ResourceShareLinkRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

final class JdbcExecutionAuthority {
    private final CurrentCredentialUser users;
    private final ExchangeQueryRepository queries;
    private final ExchangeTemplateRepository templates;
    private final QueryVersionBindingRepository bindings;
    private final AsyncJobRepository jobs;
    private final ExportExecutionContextResolver exports;
    private final MetadataOwnerAuthorizationPort owners;
    private final ObjectProvider<ExchangeReleaseAccessPort> release;
    private final ObjectProvider<ResourceShareLinkRepository> shares;
    private final ObjectProvider<BiDashboardShareAuthorityService> shareAuthority;
    private final IamTenantService tenants;
    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ObjectProvider<JdbcReportExecutionAuthority> reportAuthority;
    private final ObjectProvider<PublishedExchangeQueryReadService> publishedQueries;

    JdbcExecutionAuthority(CurrentCredentialUser users, ExchangeQueryRepository queries, ExchangeTemplateRepository templates,
            QueryVersionBindingRepository bindings, AsyncJobRepository jobs, ExportExecutionContextResolver exports,
            MetadataOwnerAuthorizationPort owners, ObjectProvider<ExchangeReleaseAccessPort> release,
            ObjectProvider<ResourceShareLinkRepository> shares, ObjectProvider<BiDashboardShareAuthorityService> shareAuthority,
            IamTenantService tenants, JdbcTemplate jdbc, Clock clock, ObjectProvider<JdbcReportExecutionAuthority> reportAuthority,
            ObjectProvider<PublishedExchangeQueryReadService> publishedQueries) {
        this.users = users;
        this.queries = queries;
        this.templates = templates;
        this.bindings = bindings;
        this.jobs = jobs;
        this.exports = exports;
        this.owners = owners;
        this.release = release;
        this.shares = shares;
        this.shareAuthority = shareAuthority;
        this.tenants = tenants;
        this.jdbc = jdbc;
        this.clock = clock;
        this.reportAuthority = reportAuthority;
        this.publishedQueries = publishedQueries;
    }

    record Admission(SecurityContext auditContext, String reference, Instant deadline, ExportStamp exportStamp) {
        Admission(SecurityContext auditContext, String reference, Instant deadline) {
            this(auditContext, reference, deadline, null);
        }
    }

    record ExportStamp(SecurityContext requester, Long queryVersionId, String acceptedDigest) { }

    Admission verify(JdbcCredentialExecution execution, DataSourceConfigurationRevision revision, boolean lock) {
        SecurityContext original = execution.context();
        if (!revision.appId().equals(original.appId())) throw denied();
        Instant deadline = clock.instant().plusSeconds(60);
        String reference = "exchange-jdbc:" + execution.operation().name().toLowerCase(java.util.Locale.ROOT) + ":" + revision.id();
        return switch (execution.operation()) {
            case PROBE -> {
                var current = users.require(original, ExchangePermissionCodes.DATA_SOURCE_TEST);
                if (revision.metadataScope() == MetadataScope.APP && !current.isSuperAdmin()
                        || revision.metadataScope() == MetadataScope.TENANT && !revision.tenantId().equals(current.tenantId())) {
                    throw denied();
                }
                yield new Admission(current, reference, deadline);
            }
            case INFER -> new Admission(users.require(original, ExchangePermissionCodes.QUERY_PREVIEW), reference, deadline);
            case PREVIEW -> {
                var current = users.require(original, ExchangePermissionCodes.QUERY_PREVIEW);
                requireQuery(execution, revision, current, true);
                yield new Admission(current, reference + ":query:" + execution.queryVersionId(), deadline);
            }
            case QUERY -> {
                if (original.authMethod() == AuthenticationMethod.SHARE_LINK) {
                    Instant shareDeadline = requireShare(execution, revision, lock);
                    yield system(execution, "bi-share:" + original.actor().actorId() + ":query:" + execution.queryVersionId(),
                            earlier(deadline, shareDeadline));
                }
                var report = ReportDatasetExecutionReference.selected(original);
                if (report.isPresent()) {
                    var live = reportAuthority.getObject().require(original, report.orElseThrow(),
                            execution.queryVersionId(), execution.releaseBindingId(), lock);
                    requireQuery(execution, revision, live.requester(), false);
                    yield system(execution, live.reference(), earlier(deadline, live.deadline()));
                }
                var current = users.requireSession(original);
                requireSameAuthority(original, current);
                requireQuery(execution, revision, current, false);
                yield new Admission(current, reference + ":query:" + execution.queryVersionId(), deadline);
            }
            case EXPORT -> requireExport(execution, revision, lock, deadline);
            case PREPARATION -> {
                if (execution.preparationFence() == null) throw denied();
                execution.preparationFence().requireCurrent(lock);
                var current = users.requireSession(original);
                owners.requireAllowed(current, nativeOwner(revision), ExchangePermissionCodes.DATA_SOURCE_UPDATE);
                String nativeReference = execution.preparationFence().executionReference();
                if (nativeReference != null) yield system(execution, nativeReference + ":jdbc:" + revision.id(), deadline);
                yield execution.consumingTenantId().equals(current.tenantId())
                        ? new Admission(current, reference, deadline) : system(execution, reference, deadline);
            }
        };
    }

    private Admission system(JdbcCredentialExecution execution, String reference, Instant deadline) {
        var context = execution.context();
        var tenant = tenants.requireActiveTenantContext(execution.consumingTenantId());
        return new Admission(SecurityContext.systemExecution(tenant, context.appContext(), context.traceId(), reference),
                reference, deadline);
    }

    private Admission requireExport(JdbcCredentialExecution execution, DataSourceConfigurationRevision revision, boolean lock,
            Instant deadline) {
        var expected = execution.exportJob();
        var context = execution.context();
        if (expected == null) throw denied();
        var actual = (lock ? jobs.findByIdForUpdate(context.tenantId(), context.appId(), expected.jobId())
                : jobs.findById(context.tenantId(), context.appId(), expected.jobId())).orElseThrow(JdbcExecutionAuthority::denied);
        if (actual.status() != AsyncJobStatus.RUNNING || actual.executionScope() != ExecutionScope.APP
                || !DataExchangeExportApplicationService.JOB_TYPE.equals(actual.jobType())
                || !DataExchangeExportApplicationService.BIZ_TYPE_TEMPLATE_VERSION.equals(actual.bizType())
                || actual.attempts() != expected.attempts() || !Objects.equals(actual.startedAt(), expected.startedAt())
                || actual.cancellationRequestedAt() != null || actual.timeoutAt() == null
                || !actual.timeoutAt().isAfter(clock.instant()) || !Objects.equals(actual.requestedBy(), expected.requestedBy())
                || actual.requestedBy() == null || actual.requestedBy().actorType() != PrincipalType.SYS_USER
                || !actual.requestedBy().actorId().equals(context.actor().actorId())
                || !actual.payload().equals(expected.payload())) throw denied();
        var payload = ExportJobPayload.fromPayload(actual.payload());
        if (!payload.templateVersionId().toString().equals(actual.bizId())
                || !payload.queryVersionId().equals(execution.queryVersionId())
                || !payload.dataSourceVersionId().equals(revision.dataSourceVersionId())
                || !payload.dataSourceDigest().equals(revision.dataSourceVersionDigest())
                || !payload.executionStampDigest().equals(execution.exportStampDigest())) throw denied();
        templates.findVersion(context.appId(), context.tenantId(), payload.templateVersionId())
                .filter(template -> (template.status() == ExchangeVersionStatus.PUBLISHED
                        || template.status() == ExchangeVersionStatus.ARCHIVED)
                        && payload.templateDigest().equals(template.contentDigest())
                        && payload.queryVersionId().equals(template.queryVersionId()))
                .orElseThrow(JdbcExecutionAuthority::denied);
        var requester = exports.resolve(actual);
        if (!requester.hasPermission(ExchangePermissionCodes.JOB_EXPORT)) throw denied();
        requireSameAuthority(context, requester);
        var query = requireQuery(execution, revision, requester, false);
        if (!query.contentDigest().equals(payload.queryDigest())) throw denied();
        var audit = system(execution, "exchange-export:job:" + actual.jobId() + ":attempt:" + actual.attempts(),
                earlier(deadline, actual.timeoutAt()));
        return new Admission(audit.auditContext(), audit.reference(), audit.deadline(),
                new ExportStamp(requester, payload.queryVersionId(), payload.executionStampDigest()));
    }

    void requireLockedExportStamp(ExportStamp stamp, Long selectedRevisionId) {
        try {
            publishedQueries.getObject().requireLockedExecutionStamp(
                    stamp.requester(), stamp.queryVersionId(), selectedRevisionId, stamp.acceptedDigest());
        } catch (IllegalStateException | IllegalArgumentException invalidAuthority) {
            throw denied();
        }
    }

    private Instant requireShare(JdbcCredentialExecution execution, DataSourceConfigurationRevision revision, boolean lock) {
        var context = execution.context();
        if (context.actor().actorType() != PrincipalType.GRANT || execution.releaseBindingId() != null) throw denied();
        Long shareId = context.actor().actorId();
        if (lock) jdbc.query("""
                select id from resource_share_link where app_id=? and tenant_id=? and id=? for share
                """, rows -> { }, context.appId(), context.tenantId(), shareId);
        var share = shares.getObject().findById(context.appId(), context.tenantId(), shareId)
                .filter(link -> link.activeAt(clock.instant()) && "BI_DASHBOARD_VIEW".equals(link.scenario())
                        && "BI_DASHBOARD".equals(link.resourceType())).orElseThrow(JdbcExecutionAuthority::denied);
        var current = shareAuthority.getObject().authorize(new BiDashboardShareAuthorityService.ShareReference(
                share.id(), share.appId(), share.appCode(), share.tenantId(), share.createdBy(), share.resourceCode(),
                share.resourceVersionId(), share.resourceRevision(), share.expiresAt(), share.extensionPayload()));
        requireSameAuthority(context, current);
        if (!(share.extensionPayload().get("queries") instanceof java.util.List<?> facts)
                || facts.stream().noneMatch(fact -> fact instanceof Map<?, ?> entry
                    && execution.queryVersionId().toString().equals(Objects.toString(entry.get("queryVersionId"), null)))) {
            throw denied();
        }
        requireQuery(execution, revision, current, false);
        return share.expiresAt();
    }

    boolean requiresDefault(JdbcCredentialExecution execution) {
        return execution.queryVersionId() != null && execution.releaseBindingId() == null
                && bindings.find(execution.context().appId(), execution.queryVersionId()).isEmpty();
    }

    private ExchangeQueryVersion requireQuery(JdbcCredentialExecution execution,
            DataSourceConfigurationRevision revision, SecurityContext current, boolean preview) {
        Long queryId = execution.queryVersionId();
        if (queryId == null) throw denied();
        Optional<ExchangeQueryVersion> selected;
        if (preview) {
            selected = current.isSuperAdmin() ? queries.findAppSharedVersion(current.appId(), queryId) : Optional.empty();
            selected = selected.or(() -> queries.findVersionForManagement(current.appId(), current.tenantId(), queryId));
        } else {
            selected = queries.findVersion(current.appId(), current.tenantId(), queryId);
        }
        var query = selected.orElseThrow(JdbcExecutionAuthority::denied);
        if (!query.contentDigest().equals(execution.queryDigest())
                || !query.dataSourceId().equals(revision.dataSourceId())
                || !query.dataSourceVersionId().equals(revision.dataSourceVersionId())
                || !query.dataSourceVersionDigest().equals(revision.dataSourceVersionDigest())
                || !preview && !query.isExecutableWhenPinned()
                || preview && query.dataScope() == QueryDataScope.PLATFORM
                        && !current.hasExplicitPermission(ExchangePermissionCodes.QUERY_PLATFORM)) throw denied();
        if (execution.releaseBindingId() != null) {
            var nativeBinding = release.getObject().requireAllowed(current, execution.releaseBindingId(), queryId,
                    execution.validationOnly());
            if (!revision.id().equals(nativeBinding.configRevisionId())) throw denied();
        } else {
            if (!preview && queries.findAppShared(current.appId(), query.queryId())
                    .or(() -> queries.findForManagement(current.appId(), current.tenantId(), query.queryId()))
                    .filter(ExchangeQuery::enabled).isEmpty()) throw denied();
            var stored = bindings.find(current.appId(), queryId);
            if (stored.isPresent() && !revision.id().equals(stored.orElseThrow().configRevisionId())) throw denied();
        }
        return query;
    }

    private static void requireSameAuthority(SecurityContext original, SecurityContext current) {
        if (!original.roleCodes().equals(current.roleCodes()) || !original.permissionCodes().equals(current.permissionCodes())
                || !original.dataScopes().equals(current.dataScopes()) || !original.orgIds().equals(current.orgIds())
                || !original.positionIds().equals(current.positionIds())
                || !Objects.equals(original.primaryOrgId(), current.primaryOrgId())) throw denied();
    }

    static NativeMetadataOwner nativeOwner(DataSourceConfigurationRevision revision) {
        return new NativeMetadataOwner(revision.metadataScope(), revision.appId(), revision.tenantId());
    }

    private static Instant earlier(Instant left, Instant right) {
        return left.isBefore(right) ? left : right;
    }

    static ExchangeDataSourceAccessDeniedException denied() {
        return new ExchangeDataSourceAccessDeniedException();
    }
}
