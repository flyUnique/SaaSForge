package io.saasforge.dataexchange.application.common;

import io.saasforge.dataexchange.domain.common.CodeVersionExecution;
import io.saasforge.dataexchange.application.query.QueryVersionBindingService;
import java.util.function.Supplier;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeArchiveReason;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;

public class ExchangeApprovalService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeApprovalService.class);

    private final ExchangeDataSourceRepository dataSources;
    private final ExchangeQueryRepository queries;
    private final ExchangeTemplateRepository templates;
    private final ExchangeTemplateDefinitionValidator templateValidator;
    private final Clock clock;
    private final Supplier<QueryVersionBindingService> versionBindings;
    private final Supplier<DataSourceConfigurationRevisionService> dataSourceConfigurations;

    public ExchangeApprovalService(
            ExchangeDataSourceRepository dataSources,
            ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates,
            ExchangeTemplateDefinitionValidator templateValidator,
            Clock clock
    ) {
        this(dataSources, queries, templates, templateValidator, clock, () -> null);
    }

    public ExchangeApprovalService(ExchangeDataSourceRepository dataSources, ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates, ExchangeTemplateDefinitionValidator templateValidator, Clock clock, Supplier<QueryVersionBindingService> versionBindings) {
        this(dataSources, queries, templates, templateValidator, clock, versionBindings, () -> null);
    }

    public ExchangeApprovalService(ExchangeDataSourceRepository dataSources, ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates, ExchangeTemplateDefinitionValidator templateValidator, Clock clock,
            Supplier<QueryVersionBindingService> versionBindings,
            Supplier<DataSourceConfigurationRevisionService> dataSourceConfigurations) {
        this.versionBindings = Objects.requireNonNull(versionBindings);
        this.dataSourceConfigurations = Objects.requireNonNull(dataSourceConfigurations);
        this.dataSources = Objects.requireNonNull(dataSources, "dataSources");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.templates = Objects.requireNonNull(templates, "templates");
        this.templateValidator = Objects.requireNonNull(templateValidator, "templateValidator");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public VersionView submit(SecurityContext context, ExchangeResourceType type, Long versionId) {
        return submit(context, type, versionId, null);
    }

    /** Submits only the exact content selected by an authorized metadata management caller. */
    @Transactional
    public VersionView submitExact(SecurityContext context, ExchangeResourceType type, Long versionId,
                                   String expectedContentDigest) {
        requireExpectedDigest(expectedContentDigest);
        return submit(context, type, versionId, expectedContentDigest);
    }

    private VersionView submit(SecurityContext context, ExchangeResourceType type, Long versionId,
                               String expectedContentDigest) {
        requireContext(context);
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(versionId, "versionId");
        if (type == ExchangeResourceType.DATA_SOURCE) {
            requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_SUBMIT);
            return submitDataSource(context, versionId, expectedContentDigest);
        }
        if (type == ExchangeResourceType.TEMPLATE) {
            requirePermission(context, ExchangePermissionCodes.TEMPLATE_SUBMIT);
            return submitTemplate(context, versionId, expectedContentDigest);
        }
        requirePermission(context, ExchangePermissionCodes.QUERY_SUBMIT);
        ExchangeQueryVersion current = requireQueryVersion(context, versionId);
        requireSelectedDigest(expectedContentDigest, current.contentDigest());
        ExchangeQuery query = requireQuery(context, current.queryId());
        Instant now = clock.instant();
        ExchangeQueryVersion submitted;
        try {
            submitted = current.submit(context.actor().actorId(), now);
        } catch (IllegalStateException exception) {
            recordDecision(context, query, current, "SUBMIT", "FAILURE", now);
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        if (!queries.transitionVersion(
                context.appId(),
                submitted,
                ExchangeVersionStatus.DRAFT,
                current.contentDigest()
        )) {
            recordDecision(context, query, current, "SUBMIT", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        recordDecision(context, query, submitted, "SUBMIT", "SUCCESS", now);
        return view(submitted);
    }

    private VersionView submitDataSource(SecurityContext context, Long versionId, String expectedContentDigest) {
        ExchangeDataSourceVersion current = requireDataSourceVersion(context, versionId);
        requireSelectedDigest(expectedContentDigest, current.contentDigest());
        ExchangeDataSource dataSource = requireDataSource(context, current.dataSourceId());
        Instant now = clock.instant();
        ExchangeDataSourceVersion submitted;
        try {
            submitted = current.submit(context.actor().actorId(), now);
        } catch (IllegalStateException exception) {
            recordDecision(context, dataSource, current, "SUBMIT", "FAILURE", now);
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        if (!dataSources.transitionVersion(
                context.appId(),
                submitted,
                ExchangeVersionStatus.DRAFT,
                current.contentDigest()
        )) {
            recordDecision(context, dataSource, current, "SUBMIT", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        recordDecision(context, dataSource, submitted, "SUBMIT", "SUCCESS", now);
        return view(dataSource, submitted);
    }

    private VersionView submitTemplate(SecurityContext context, Long versionId, String expectedContentDigest) {
        ExchangeTemplateVersion current = requireTemplateVersion(context, versionId);
        requireSelectedDigest(expectedContentDigest, current.contentDigest());
        ExchangeTemplate template = requireTemplate(context, current.templateId());
        Instant now = clock.instant();
        try {
            templateValidator.validate(template, current);
        } catch (ExchangeConfigurationException exception) {
            recordDecision(context, template, current, "SUBMIT", "FAILURE", now);
            throw exception;
        }
        ExchangeTemplateVersion submitted;
        try {
            submitted = current.submit(context.actor().actorId(), now);
        } catch (IllegalStateException exception) {
            recordDecision(context, template, current, "SUBMIT", "FAILURE", now);
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        if (!templates.transitionVersion(
                context.appId(),
                submitted,
                ExchangeVersionStatus.DRAFT,
                current.contentDigest()
        )) {
            recordDecision(context, template, current, "SUBMIT", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        recordDecision(context, template, submitted, "SUBMIT", "SUCCESS", now);
        return view(submitted);
    }

    @Transactional
    public VersionView approve(SecurityContext context, ExchangeResourceType type, Long versionId) {
        return approve(context, type, versionId, null);
    }

    /** Rechecks selected content before any previous publication is archived. */
    @Transactional
    public VersionView approveExact(SecurityContext context, ExchangeResourceType type, Long versionId,
                                    String expectedContentDigest) {
        requireExpectedDigest(expectedContentDigest);
        return approve(context, type, versionId, expectedContentDigest);
    }

    private VersionView approve(SecurityContext context, ExchangeResourceType type, Long versionId,
                                String expectedContentDigest) {
        requireContext(context);
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(versionId, "versionId");
        if (type == ExchangeResourceType.DATA_SOURCE) {
            requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_APPROVE);
            return approveDataSource(context, versionId, expectedContentDigest);
        }
        if (type == ExchangeResourceType.TEMPLATE) {
            requirePermission(context, ExchangePermissionCodes.TEMPLATE_APPROVE);
            return approveTemplate(context, versionId, expectedContentDigest);
        }
        requirePermission(context, ExchangePermissionCodes.QUERY_APPROVE);
        return approveQuery(context, versionId, expectedContentDigest);
    }

    @Transactional
    public VersionView reject(
            SecurityContext context,
            ExchangeResourceType type,
            Long versionId,
            String reason
    ) {
        requireContext(context);
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(versionId, "versionId");
        if (reason == null || reason.isBlank()) {
            throw ExchangeConfigurationException.stateConflict("rejection reason is required");
        }
        if (type == ExchangeResourceType.DATA_SOURCE) {
            requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_APPROVE);
            return rejectDataSource(context, versionId);
        }
        if (type == ExchangeResourceType.TEMPLATE) {
            requirePermission(context, ExchangePermissionCodes.TEMPLATE_APPROVE);
            return rejectTemplate(context, versionId);
        }
        requirePermission(context, ExchangePermissionCodes.QUERY_APPROVE);
        ExchangeQueryVersion current = requireQueryVersion(context, versionId);
        ExchangeQuery query = requireQuery(context, current.queryId());
        Instant now = clock.instant();
        ExchangeQueryVersion rejected;
        try {
            current.requireDifferentApprover(context.actor().actorId());
            rejected = current.reject(context.actor().actorId(), now);
        } catch (IllegalStateException exception) {
            recordDecision(context, query, current, "REJECT", "FAILURE", now);
            if (current.status() == ExchangeVersionStatus.PENDING_REVIEW) {
                throw ExchangeConfigurationException.selfApprovalForbidden();
            }
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        if (!queries.transitionVersion(
                context.appId(),
                rejected,
                ExchangeVersionStatus.PENDING_REVIEW,
                current.contentDigest()
        )) {
            recordDecision(context, query, current, "REJECT", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        recordDecision(context, query, rejected, "REJECT", "SUCCESS", now);
        return view(rejected);
    }

    @Transactional
    public VersionView archive(SecurityContext context, ExchangeResourceType type, Long versionId) {
        requireContext(context);
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(versionId, "versionId");
        if (type == ExchangeResourceType.DATA_SOURCE) {
            requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_ARCHIVE);
            return archiveDataSource(context, versionId);
        }
        if (type == ExchangeResourceType.TEMPLATE) {
            requirePermission(context, ExchangePermissionCodes.TEMPLATE_ARCHIVE);
            return archiveTemplate(context, versionId);
        }
        requirePermission(context, ExchangePermissionCodes.QUERY_ARCHIVE);
        ExchangeQueryVersion current = requireQueryVersion(context, versionId);
        ExchangeQuery query = requireQuery(context, current.queryId());
        Instant now = clock.instant();
        ExchangeQueryVersion archived;
        try {
            archived = current.archive(codeExecution(context), now);
        } catch (IllegalStateException exception) {
            recordDecision(context, query, current, "ARCHIVE", "FAILURE", now);
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        if (!queries.transitionVersion(context.appId(), archived, current.status(), current.contentDigest())) {
            recordDecision(context, query, current, "ARCHIVE", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        if (current.versionId().equals(query.currentPublishedVersionId())
                && !compareAndSetCurrentVersion(
                        context, query, current.versionId(), null, now
                )) {
            recordDecision(context, query, current, "ARCHIVE", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        recordDecision(context, query, archived, "ARCHIVE", "SUCCESS", now);
        return view(archived);
    }

    @Transactional
    public VersionView retire(
            SecurityContext context,
            ExchangeResourceType type,
            Long versionId,
            String reason
    ) {
        requireContext(context);
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(versionId, "versionId");
        if (reason == null || reason.isBlank()) {
            throw ExchangeConfigurationException.stateConflict("retirement reason is required");
        }
        if (type == ExchangeResourceType.DATA_SOURCE) {
            requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_APPROVE);
            return retireDataSource(context, versionId, ExchangeArchiveReason.RETIRED, "RETIRE", reason);
        }
        if (type != ExchangeResourceType.QUERY) {
            throw ExchangeConfigurationException.stateConflict("only query and data source versions can retire");
        }
        requirePermission(context, ExchangePermissionCodes.QUERY_APPROVE);
        return retireQuery(context, versionId, ExchangeArchiveReason.RETIRED, "RETIRE", reason);
    }

    @Transactional
    public VersionView securityRevoke(SecurityContext context, ExchangeResourceType type, Long versionId) {
        requireContext(context);
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(versionId, "versionId");
        if (type == ExchangeResourceType.DATA_SOURCE) {
            requirePermission(context, ExchangePermissionCodes.DATA_SOURCE_APPROVE);
            return retireDataSource(
                    context, versionId, ExchangeArchiveReason.SECURITY_REVOKED,
                    "SECURITY_REVOKE", ExchangeArchiveReason.SECURITY_REVOKED.name()
            );
        }
        if (type != ExchangeResourceType.QUERY) {
            throw ExchangeConfigurationException.stateConflict("only query and data source versions can security revoke");
        }
        requirePermission(context, ExchangePermissionCodes.QUERY_APPROVE);
        return retireQuery(
                context, versionId, ExchangeArchiveReason.SECURITY_REVOKED,
                "SECURITY_REVOKE", ExchangeArchiveReason.SECURITY_REVOKED.name()
        );
    }

    private VersionView retireQuery(
            SecurityContext context,
            Long versionId,
            ExchangeArchiveReason reason,
            String action,
            String decisionReason
    ) {
        ExchangeQueryVersion current = requireQueryVersion(context, versionId);
        ExchangeQuery query = requireQuery(context, current.queryId());
        Instant now = clock.instant();
        try {
            ExchangeQueryVersion archived = reason == ExchangeArchiveReason.SECURITY_REVOKED
                    ? current.securityRevoke(codeExecution(context), now)
                    : current.archive(reason, codeExecution(context), now);
            boolean persisted = reason == ExchangeArchiveReason.SECURITY_REVOKED
                    && current.status() == ExchangeVersionStatus.ARCHIVED
                    ? queries.tightenExecutionPolicy(context.appId(), archived, current.archiveReason().name())
                    : queries.transitionVersion(context.appId(), archived, current.status(), current.contentDigest());
            if (!persisted) {
                throw ExchangeConfigurationException.concurrentModification();
            }
            if (current.versionId().equals(query.currentPublishedVersionId())
                    && !compareAndSetCurrentVersion(context, query, current.versionId(), null, now)) {
                throw ExchangeConfigurationException.concurrentModification();
            }
            recordDecision(context, query, archived, action, "SUCCESS", now, decisionReason);
            return view(archived);
        } catch (IllegalStateException exception) {
            recordDecision(context, query, current, action, "FAILURE", now, decisionReason);
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
    }

    private VersionView retireDataSource(
            SecurityContext context,
            Long versionId,
            ExchangeArchiveReason reason,
            String action,
            String decisionReason
    ) {
        ExchangeDataSourceVersion current = requireDataSourceVersion(context, versionId);
        ExchangeDataSource source = requireDataSource(context, current.dataSourceId());
        Instant now = clock.instant();
        try {
            ExchangeDataSourceVersion archived = reason == ExchangeArchiveReason.SECURITY_REVOKED
                    ? current.securityRevoke(codeExecution(context), now)
                    : current.archive(reason, codeExecution(context), now);
            boolean persisted = reason == ExchangeArchiveReason.SECURITY_REVOKED
                    && current.status() == ExchangeVersionStatus.ARCHIVED
                    ? dataSources.tightenExecutionPolicy(context.appId(), archived, current.archiveReason().name())
                    : dataSources.transitionVersion(context.appId(), archived, current.status(), current.contentDigest());
            if (!persisted) {
                throw ExchangeConfigurationException.concurrentModification();
            }
            if (current.versionId().equals(source.currentPublishedVersionId())
                    && !compareAndSetCurrentVersion(context, source, current.versionId(), null, now)) {
                throw ExchangeConfigurationException.concurrentModification();
            }
            recordDecision(context, source, archived, action, "SUCCESS", now, decisionReason);
            return view(source, archived);
        } catch (IllegalStateException exception) {
            recordDecision(context, source, current, action, "FAILURE", now, decisionReason);
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
    }

    private VersionView rejectDataSource(SecurityContext context, Long versionId) {
        ExchangeDataSourceVersion current = requireDataSourceVersion(context, versionId);
        ExchangeDataSource dataSource = requireDataSource(context, current.dataSourceId());
        Instant now = clock.instant();
        try {
            current.requireDifferentApprover(context.actor().actorId());
            ExchangeDataSourceVersion rejected = current.reject(
                    context.actor().actorId(), now
            );
            if (!dataSources.transitionVersion(
                    context.appId(),
                    rejected, ExchangeVersionStatus.PENDING_REVIEW, current.contentDigest()
            )) {
                recordDecision(context, dataSource, current, "REJECT", "FAILURE", now);
                throw ExchangeConfigurationException.concurrentModification();
            }
            recordDecision(context, dataSource, rejected, "REJECT", "SUCCESS", now);
            return view(dataSource, rejected);
        } catch (IllegalStateException exception) {
            recordDecision(context, dataSource, current, "REJECT", "FAILURE", now);
            throw decisionException(current.status(), exception);
        }
    }

    private VersionView rejectTemplate(SecurityContext context, Long versionId) {
        ExchangeTemplateVersion current = requireTemplateVersion(context, versionId);
        ExchangeTemplate template = requireTemplate(context, current.templateId());
        Instant now = clock.instant();
        try {
            current.requireDifferentApprover(context.actor().actorId());
            ExchangeTemplateVersion rejected = current.reject(
                    context.actor().actorId(), now
            );
            if (!templates.transitionVersion(
                    context.appId(),
                    rejected, ExchangeVersionStatus.PENDING_REVIEW, current.contentDigest()
            )) {
                recordDecision(context, template, current, "REJECT", "FAILURE", now);
                throw ExchangeConfigurationException.concurrentModification();
            }
            recordDecision(context, template, rejected, "REJECT", "SUCCESS", now);
            return view(rejected);
        } catch (IllegalStateException exception) {
            recordDecision(context, template, current, "REJECT", "FAILURE", now);
            throw decisionException(current.status(), exception);
        }
    }

    private VersionView archiveDataSource(SecurityContext context, Long versionId) {
        ExchangeDataSourceVersion current = requireDataSourceVersion(context, versionId);
        ExchangeDataSource dataSource = requireDataSource(context, current.dataSourceId());
        Instant now = clock.instant();
        try {
            ExchangeDataSourceVersion archived = current.archive(
                    codeExecution(context), now
            );
            if (!dataSources.transitionVersion(
                    context.appId(),
                    archived, current.status(), current.contentDigest()
            )) {
                recordDecision(context, dataSource, current, "ARCHIVE", "FAILURE", now);
                throw ExchangeConfigurationException.concurrentModification();
            }
            if (current.versionId().equals(dataSource.currentPublishedVersionId())
                    && !compareAndSetCurrentVersion(
                            context, dataSource, current.versionId(), null, now
                    )) {
                recordDecision(context, dataSource, current, "ARCHIVE", "FAILURE", now);
                throw ExchangeConfigurationException.concurrentModification();
            }
            recordDecision(context, dataSource, archived, "ARCHIVE", "SUCCESS", now);
            return view(dataSource, archived);
        } catch (IllegalStateException exception) {
            recordDecision(context, dataSource, current, "ARCHIVE", "FAILURE", now);
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
    }

    private VersionView archiveTemplate(SecurityContext context, Long versionId) {
        ExchangeTemplateVersion current = requireTemplateVersion(context, versionId);
        ExchangeTemplate template = requireTemplate(context, current.templateId());
        Instant now = clock.instant();
        try {
            ExchangeTemplateVersion archived = current.archive(
                    codeExecution(context), now
            );
            if (!templates.transitionVersion(
                    context.appId(),
                    archived, current.status(), current.contentDigest()
            )) {
                recordDecision(context, template, current, "ARCHIVE", "FAILURE", now);
                throw ExchangeConfigurationException.concurrentModification();
            }
            if (current.versionId().equals(template.currentPublishedVersionId())
                    && !compareAndSetCurrentVersion(
                            context, template, current.versionId(), null, now
                    )) {
                recordDecision(context, template, current, "ARCHIVE", "FAILURE", now);
                throw ExchangeConfigurationException.concurrentModification();
            }
            recordDecision(context, template, archived, "ARCHIVE", "SUCCESS", now);
            return view(archived);
        } catch (IllegalStateException exception) {
            recordDecision(context, template, current, "ARCHIVE", "FAILURE", now);
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
    }

    private VersionView approveQuery(SecurityContext context, Long versionId, String expectedContentDigest) {
        ExchangeQueryVersion candidate = requireQueryVersion(context, versionId);
        requireSelectedDigest(expectedContentDigest, candidate.contentDigest());
        ExchangeQuery query = requireQuery(context, candidate.queryId());
        Long actorId = context.actor().actorId();
        Instant now = clock.instant();
        try {
            requireIndependentApproverUnlessSuperAdmin(context, candidate, actorId);
        } catch (IllegalStateException exception) {
            recordDecision(context, query, candidate, "APPROVE", "FAILURE", now);
            if (candidate.status() == ExchangeVersionStatus.PENDING_REVIEW) {
                throw ExchangeConfigurationException.selfApprovalForbidden();
            }
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        try {
            verifySecurityScopeContract(context, query, candidate);
            var bindingService = versionBindings.get();
            if (bindingService != null) bindingService.resolve(context, candidate.versionId());
        } catch (IllegalStateException exception) {
            recordDecision(context, query, candidate, "APPROVE", "FAILURE", now);
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        Long previousVersionId = query.currentPublishedVersionId();
        if (previousVersionId != null) {
            ExchangeQueryVersion current = findQueryVersionForManagement(context, previousVersionId)
                    .orElseThrow(() -> {
                recordDecision(context, query, candidate, "APPROVE", "FAILURE", now);
                return ExchangeConfigurationException.concurrentModification();
            });
            ExchangeQueryVersion archived;
            try {
                archived = current.archive(codeExecution(context), now);
            } catch (IllegalStateException exception) {
                recordDecision(context, query, candidate, "APPROVE", "FAILURE", now);
                throw ExchangeConfigurationException.stateConflict(exception.getMessage());
            }
            if (!queries.transitionVersion(
                    context.appId(),
                    archived,
                    ExchangeVersionStatus.PUBLISHED,
                    current.contentDigest()
            )) {
                recordDecision(context, query, candidate, "APPROVE", "FAILURE", now);
                throw ExchangeConfigurationException.concurrentModification();
            }
        }
        ExchangeQueryVersion approved = approve(candidate, context, actorId, now);
        if (!queries.transitionVersion(
                context.appId(),
                approved,
                ExchangeVersionStatus.PENDING_REVIEW,
                candidate.contentDigest()
        )) {
            recordDecision(context, query, candidate, "APPROVE", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        if (!compareAndSetCurrentVersion(
                context, query, previousVersionId, approved.versionId(), now
        )) {
            recordDecision(context, query, candidate, "APPROVE", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        recordDecision(context, query, approved, "APPROVE", "SUCCESS", now);
        return view(approved);
    }

    private void verifySecurityScopeContract(
            SecurityContext context,
            ExchangeQuery query,
            ExchangeQueryVersion candidate
    ) {
        if (candidate.securityScopeContract() == null) {
            return;
        }
        ExchangeDataSourceVersion dataSourceVersion = (query.scope() == MetadataScope.APP
                ? dataSources.findAppSharedVersion(context.appId(), candidate.dataSourceVersionId())
                : dataSources.findVersionForManagement(
                        context.appId(), context.tenantId(), candidate.dataSourceVersionId()))
                .filter(version -> version.dataSourceId().equals(candidate.dataSourceId()))
                .filter(version -> version.contentDigest().equals(candidate.dataSourceVersionDigest()))
                .orElseThrow(() -> new IllegalStateException("security scope contract data source is unavailable"));
        String currentPolicyDigest = ExchangeDataSourceSecurityPolicyDigest.calculate(dataSourceVersion);
        if (!candidate.securityScopeContract().dataSourceSecurityPolicyDigest().equals(currentPolicyDigest)) {
            throw new IllegalStateException("security scope contract data source policy has changed");
        }
        TenantIsolationMode isolationMode = dataSourceVersion.tenantIsolationMode();
        if (!candidate.securityScopeContract().enforcementMode().name().equals(isolationMode.name())) {
            throw new IllegalStateException("security scope contract enforcement mode does not match data source policy");
        }
    }

    private VersionView approveDataSource(SecurityContext context, Long versionId, String expectedContentDigest) {
        ExchangeDataSourceVersion candidate = requireDataSourceVersion(context, versionId);
        requireSelectedDigest(expectedContentDigest, candidate.contentDigest());
        ExchangeDataSource dataSource = requireDataSource(context, candidate.dataSourceId());
        Long actorId = context.actor().actorId();
        Instant now = clock.instant();
        try {
            requireIndependentApproverUnlessSuperAdmin(context, candidate, actorId);
        } catch (IllegalStateException exception) {
            recordDecision(context, dataSource, candidate, "APPROVE", "FAILURE", now);
            throw decisionException(candidate.status(), exception);
        }
        Long previousVersionId = dataSource.currentPublishedVersionId();
        if (previousVersionId != null) {
            ExchangeDataSourceVersion current = findDataSourceVersionForManagement(
                    context, previousVersionId
            ).orElseThrow(() -> {
                recordDecision(context, dataSource, candidate, "APPROVE", "FAILURE", now);
                return ExchangeConfigurationException.concurrentModification();
            });
            ExchangeDataSourceVersion archived;
            try {
                archived = archive(current, context, now);
            } catch (ExchangeConfigurationException exception) {
                recordDecision(context, dataSource, candidate, "APPROVE", "FAILURE", now);
                throw exception;
            }
            if (!dataSources.transitionVersion(
                    context.appId(),
                    archived,
                    ExchangeVersionStatus.PUBLISHED,
                    current.contentDigest()
            )) {
                recordDecision(context, dataSource, candidate, "APPROVE", "FAILURE", now);
                throw ExchangeConfigurationException.concurrentModification();
            }
        }
        ExchangeDataSourceVersion approved = approve(candidate, context, actorId, now);
        if (!dataSources.transitionVersion(
                context.appId(),
                approved,
                ExchangeVersionStatus.PENDING_REVIEW,
                candidate.contentDigest()
        )) {
            recordDecision(context, dataSource, candidate, "APPROVE", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        if (!compareAndSetCurrentVersion(
                context, dataSource, previousVersionId, approved.versionId(), now
        )) {
            recordDecision(context, dataSource, candidate, "APPROVE", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        recordDecision(context, dataSource, approved, "APPROVE", "SUCCESS", now);
        return view(dataSource, approved);
    }

    private VersionView approveTemplate(SecurityContext context, Long versionId, String expectedContentDigest) {
        ExchangeTemplateVersion candidate = requireTemplateVersion(context, versionId);
        requireSelectedDigest(expectedContentDigest, candidate.contentDigest());
        ExchangeTemplate template = requireTemplate(context, candidate.templateId());
        Long actorId = context.actor().actorId();
        Instant now = clock.instant();
        try {
            requireIndependentApproverUnlessSuperAdmin(context, candidate, actorId);
        } catch (IllegalStateException exception) {
            recordDecision(context, template, candidate, "APPROVE", "FAILURE", now);
            throw decisionException(candidate.status(), exception);
        }
        Long previousVersionId = template.currentPublishedVersionId();
        if (previousVersionId != null) {
            ExchangeTemplateVersion current = findTemplateVersionForManagement(
                    context, previousVersionId
            ).orElseThrow(() -> {
                recordDecision(context, template, candidate, "APPROVE", "FAILURE", now);
                return ExchangeConfigurationException.concurrentModification();
            });
            ExchangeTemplateVersion archived;
            try {
                archived = archive(current, context, now);
            } catch (ExchangeConfigurationException exception) {
                recordDecision(context, template, candidate, "APPROVE", "FAILURE", now);
                throw exception;
            }
            if (!templates.transitionVersion(
                    context.appId(),
                    archived,
                    ExchangeVersionStatus.PUBLISHED,
                    current.contentDigest()
            )) {
                recordDecision(context, template, candidate, "APPROVE", "FAILURE", now);
                throw ExchangeConfigurationException.concurrentModification();
            }
        }
        ExchangeTemplateVersion approved = approve(candidate, context, actorId, now);
        if (!templates.transitionVersion(
                context.appId(),
                approved,
                ExchangeVersionStatus.PENDING_REVIEW,
                candidate.contentDigest()
        )) {
            recordDecision(context, template, candidate, "APPROVE", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        if (!compareAndSetCurrentVersion(
                context, template, previousVersionId, approved.versionId(), now
        )) {
            recordDecision(context, template, candidate, "APPROVE", "FAILURE", now);
            throw ExchangeConfigurationException.concurrentModification();
        }
        recordDecision(context, template, approved, "APPROVE", "SUCCESS", now);
        return view(approved);
    }

    private static ExchangeDataSourceVersion archive(
            ExchangeDataSourceVersion current,
            SecurityContext context,
            Instant now
    ) {
        try {
            return current.archive(codeExecution(context), now);
        } catch (IllegalStateException exception) {
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
    }

    private static ExchangeTemplateVersion archive(
            ExchangeTemplateVersion current,
            SecurityContext context,
            Instant now
    ) {
        try {
            return current.archive(codeExecution(context), now);
        } catch (IllegalStateException exception) {
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
    }

    private static void requireIndependentApproverUnlessSuperAdmin(
            SecurityContext context,
            ExchangeQueryVersion candidate,
            Long actorId
    ) {
        if (!context.isSuperAdmin()) {
            candidate.requireDifferentApprover(actorId);
        } else {
            candidate.requirePendingReview();
        }
    }

    private static void requireIndependentApproverUnlessSuperAdmin(
            SecurityContext context,
            ExchangeDataSourceVersion candidate,
            Long actorId
    ) {
        if (!context.isSuperAdmin()) {
            candidate.requireDifferentApprover(actorId);
        } else {
            candidate.requirePendingReview();
        }
    }

    private static void requireIndependentApproverUnlessSuperAdmin(
            SecurityContext context,
            ExchangeTemplateVersion candidate,
            Long actorId
    ) {
        if (!context.isSuperAdmin()) {
            candidate.requireDifferentApprover(actorId);
        } else {
            candidate.requirePendingReview();
        }
    }

    private static ExchangeQueryVersion approve(
            ExchangeQueryVersion candidate,
            SecurityContext context,
            Long actorId,
            Instant now
    ) {
        return context.isSuperAdmin()
                ? candidate.approveByPrivilegedReviewer(actorId, now)
                : candidate.approve(actorId, now);
    }

    private static ExchangeDataSourceVersion approve(
            ExchangeDataSourceVersion candidate,
            SecurityContext context,
            Long actorId,
            Instant now
    ) {
        return context.isSuperAdmin()
                ? candidate.approveByPrivilegedReviewer(actorId, now)
                : candidate.approve(actorId, now);
    }

    private static ExchangeTemplateVersion approve(
            ExchangeTemplateVersion candidate,
            SecurityContext context,
            Long actorId,
            Instant now
    ) {
        return context.isSuperAdmin()
                ? candidate.approveByPrivilegedReviewer(actorId, now)
                : candidate.approve(actorId, now);
    }

    private static ExchangeConfigurationException decisionException(
            ExchangeVersionStatus status,
            IllegalStateException exception
    ) {
        return status == ExchangeVersionStatus.PENDING_REVIEW
                ? ExchangeConfigurationException.selfApprovalForbidden()
                : ExchangeConfigurationException.stateConflict(exception.getMessage());
    }

    private static void requireTransition(boolean succeeded) {
        if (!succeeded) {
            throw ExchangeConfigurationException.concurrentModification();
        }
    }

    private ExchangeQueryVersion requireQueryVersion(SecurityContext context, Long versionId) {
        return findQueryVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.QUERY,
                        versionId
                ));
    }

    private ExchangeDataSourceVersion requireDataSourceVersion(
            SecurityContext context,
            Long versionId
    ) {
        return findDataSourceVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.DATA_SOURCE,
                        versionId
                ));
    }

    private ExchangeDataSource requireDataSource(SecurityContext context, Long dataSourceId) {
        ExchangeDataSource dataSource = (context.isSuperAdmin()
                ? dataSources.findAppShared(context.appId(), dataSourceId).or(() ->
                        dataSources.findForManagement(context.appId(), context.tenantId(), dataSourceId))
                : dataSources.findForManagement(context.appId(), context.tenantId(), dataSourceId))
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.DATA_SOURCE,
                        dataSourceId
                ));
        requirePlatformPrivilege(context, dataSource.scope());
        return dataSource;
    }

    private ExchangeTemplateVersion requireTemplateVersion(
            SecurityContext context,
            Long versionId
    ) {
        return findTemplateVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.TEMPLATE,
                        versionId
                ));
    }

    private ExchangeTemplate requireTemplate(SecurityContext context, Long templateId) {
        ExchangeTemplate template = (context.isSuperAdmin()
                ? templates.findAppShared(context.appId(), templateId).or(() ->
                        templates.findForManagement(context.appId(), context.tenantId(), templateId))
                : templates.findForManagement(context.appId(), context.tenantId(), templateId))
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.TEMPLATE,
                        templateId
                ));
        requirePlatformPrivilege(context, template.scope());
        return template;
    }

    private ExchangeQuery requireQuery(SecurityContext context, Long queryId) {
        ExchangeQuery query = (context.isSuperAdmin()
                ? queries.findAppShared(context.appId(), queryId).or(() ->
                        queries.findForManagement(context.appId(), context.tenantId(), queryId))
                : queries.findForManagement(context.appId(), context.tenantId(), queryId))
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.QUERY,
                        queryId
                ));
        requirePlatformPrivilege(context, query.scope());
        return query;
    }

    private java.util.Optional<ExchangeQueryVersion> findQueryVersionForManagement(
            SecurityContext context,
            Long versionId
    ) {
        return context.isSuperAdmin()
                ? queries.findAppSharedVersion(context.appId(), versionId).or(() ->
                        queries.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                : queries.findVersionForManagement(context.appId(), context.tenantId(), versionId);
    }

    private java.util.Optional<ExchangeDataSourceVersion> findDataSourceVersionForManagement(
            SecurityContext context,
            Long versionId
    ) {
        return context.isSuperAdmin()
                ? dataSources.findAppSharedVersion(context.appId(), versionId).or(() ->
                        dataSources.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                : dataSources.findVersionForManagement(context.appId(), context.tenantId(), versionId);
    }

    private java.util.Optional<ExchangeTemplateVersion> findTemplateVersionForManagement(
            SecurityContext context,
            Long versionId
    ) {
        return context.isSuperAdmin()
                ? templates.findAppSharedVersion(context.appId(), versionId).or(() ->
                        templates.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                : templates.findVersionForManagement(context.appId(), context.tenantId(), versionId);
    }

    private boolean compareAndSetCurrentVersion(
            SecurityContext context,
            ExchangeQuery query,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    ) {
        return query.scope() == MetadataScope.APP
                ? queries.compareAndSetAppSharedCurrentPublishedVersion(
                        context.appId(), query.queryId(), expectedVersionId, newVersionId, updatedAt
                )
                : queries.compareAndSetCurrentPublishedVersion(
                        context.appId(), context.tenantId(), query.queryId(),
                        expectedVersionId, newVersionId, updatedAt
                );
    }

    private boolean compareAndSetCurrentVersion(
            SecurityContext context,
            ExchangeDataSource dataSource,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    ) {
        return dataSource.scope() == MetadataScope.APP
                ? dataSources.compareAndSetAppSharedCurrentPublishedVersion(
                        context.appId(), dataSource.dataSourceId(), expectedVersionId, newVersionId, updatedAt
                )
                : dataSources.compareAndSetCurrentPublishedVersion(
                        context.appId(), context.tenantId(), dataSource.dataSourceId(),
                        expectedVersionId, newVersionId, updatedAt
                );
    }

    private boolean compareAndSetCurrentVersion(
            SecurityContext context,
            ExchangeTemplate template,
            Long expectedVersionId,
            Long newVersionId,
            Instant updatedAt
    ) {
        return template.scope() == MetadataScope.APP
                ? templates.compareAndSetAppSharedCurrentPublishedVersion(
                        context.appId(), template.templateId(), expectedVersionId, newVersionId, updatedAt
                )
                : templates.compareAndSetCurrentPublishedVersion(
                        context.appId(), context.tenantId(), template.templateId(),
                        expectedVersionId, newVersionId, updatedAt
                );
    }

    private static void requirePlatformPrivilege(
            SecurityContext context,
            MetadataScope scope
    ) {
        if (scope == MetadataScope.APP && !context.isSuperAdmin()) {
            throw ExchangeConfigurationException.forbidden("SUPER_ADMIN");
        }
    }

    private static VersionView view(ExchangeQueryVersion version) {
        return new VersionView(
                ExchangeResourceType.QUERY,
                version.queryId(),
                version.versionId(),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest()
        );
    }

    private VersionView view(ExchangeDataSource source, ExchangeDataSourceVersion version) {
        var configurations = dataSourceConfigurations.get();
        return new VersionView(
                ExchangeResourceType.DATA_SOURCE,
                version.dataSourceId(),
                version.versionId(),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest(),
                configurations != null && configurations.credentialsConfigured(source, version)
        );
    }

    private static VersionView view(ExchangeTemplateVersion version) {
        return new VersionView(
                ExchangeResourceType.TEMPLATE,
                version.templateId(),
                version.versionId(),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest()
        );
    }

    private void recordDecision(
            SecurityContext context,
            ExchangeQuery query,
            ExchangeQueryVersion version,
            String action,
            String outcome,
            Instant occurredAt
    ) {
        recordDecision(context, query, version, action, outcome, occurredAt, null);
    }

    private void recordDecision(
            SecurityContext context,
            ExchangeQuery query,
            ExchangeQueryVersion version,
            String action,
            String outcome,
            Instant occurredAt,
            String reason
    ) {
        logExchangeDecision(context, ExchangeResourceType.QUERY, query.queryId(), version.versionId(),
                version.versionNo(), version.status(), action, outcome);
    }

    private void recordDecision(
            SecurityContext context,
            ExchangeDataSource dataSource,
            ExchangeDataSourceVersion version,
            String action,
            String outcome,
            Instant occurredAt
    ) {
        recordDecision(context, dataSource, version, action, outcome, occurredAt, null);
    }

    private void recordDecision(
            SecurityContext context,
            ExchangeDataSource dataSource,
            ExchangeDataSourceVersion version,
            String action,
            String outcome,
            Instant occurredAt,
            String reason
    ) {
        logExchangeDecision(context, ExchangeResourceType.DATA_SOURCE, dataSource.dataSourceId(), version.versionId(),
                version.versionNo(), version.status(), action, outcome);
    }

    private void recordDecision(
            SecurityContext context,
            ExchangeTemplate template,
            ExchangeTemplateVersion version,
            String action,
            String outcome,
            Instant occurredAt
    ) {
        logExchangeDecision(context, ExchangeResourceType.TEMPLATE, template.templateId(), version.versionId(),
                version.versionNo(), version.status(), action, outcome);
    }

    private static void logExchangeDecision(
            SecurityContext context,
            ExchangeResourceType resourceType,
            Long resourceId,
            Long versionId,
            int versionNo,
            ExchangeVersionStatus status,
            String action,
            String outcome
    ) {
        if ("SUCCESS".equals(outcome)) {
            log.info(
                    "dataExchangeVersionDecision tenantId={} resourceType={} resourceId={} versionId={} versionNo={} action={} outcome={} status={} actorId={} traceId={}",
                    context.tenantId(),
                    resourceType,
                    resourceId,
                    versionId,
                    versionNo,
                    action,
                    outcome,
                    status,
                    context.actor().actorId(),
                    context.traceId()
            );
            return;
        }
        log.warn(
                "dataExchangeVersionDecision tenantId={} resourceType={} resourceId={} versionId={} versionNo={} action={} outcome={} status={} actorId={} traceId={}",
                context.tenantId(),
                resourceType,
                resourceId,
                versionId,
                versionNo,
                action,
                outcome,
                status,
                context.actor().actorId(),
                context.traceId()
        );
    }

    private static void requireExpectedDigest(String digest) {
        if (digest == null || digest.isBlank()) {
            throw ExchangeConfigurationException.stateConflict("Exact content digest is required");
        }
    }

    private static void requireSelectedDigest(String expected, String actual) {
        if (expected != null && !expected.equals(actual)) {
            throw ExchangeConfigurationException.concurrentModification();
        }
    }

    private static void requireContext(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER) {
            throw ExchangeConfigurationException.forbidden("SYS_USER");
        }
    }

    private static void requirePermission(SecurityContext context, String permissionCode) {
        if (!context.hasPermission(permissionCode)) {
            throw ExchangeConfigurationException.forbidden(permissionCode);
        }
    }
    private static CodeVersionExecution codeExecution(SecurityContext context) {
        return CodeVersionExecution.administrative(context.actor().actorId(), context.traceId());
    }

}
