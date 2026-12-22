package io.saasforge.dataexchange.application.template;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

public class ExchangeTemplateApplicationService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeTemplateApplicationService.class);

    private final ExchangeTemplateRepository templates;
    private final ExchangeQueryRepository queries;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final SpreadsheetTemplateDefinitionValidator workbookValidator;

    public ExchangeTemplateApplicationService(
            ExchangeTemplateRepository templates,
            ExchangeQueryRepository queries,
            Supplier<Long> idSupplier,
            Clock clock
        ) {
        this(templates, queries, idSupplier, clock, null);
    }

    public ExchangeTemplateApplicationService(
            ExchangeTemplateRepository templates,
            ExchangeQueryRepository queries,
            Supplier<Long> idSupplier,
            Clock clock,

           SpreadsheetTemplateDefinitionValidator workbookValidator
    ) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.workbookValidator = workbookValidator;
    }

    @Transactional
    public ExchangeTemplate create(SecurityContext context, CreateTemplateCommand command) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_CREATE);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        ExchangeTemplate template = ExchangeTemplate.create(
                idSupplier.get(), context.appId(),
                command.templateCode(),
                command.direction(),
                command.scope(),
                tenantIdForScope(context, command.scope()),
                now
        );
        templates.saveTemplate(context.appId(), template);
        logResourceDecision(context, template.templateId(), template.templateCode(), "CREATE", "SUCCESS", now);
        return template;
    }

    @Transactional(readOnly = true)
    public ExchangeTemplatePage page(
            SecurityContext context,
            String keyword,
            Boolean enabled,
            int pageNo,
            int pageSize
    ) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_READ);
        return templates.page(new ExchangeTemplatePageQuery(
                context.appId(),
                context.tenantId(),
                keyword,
                enabled,
                pageNo,
                pageSize
        ));
    }

    @Transactional(readOnly = true)
    public ExchangeTemplate get(SecurityContext context, Long templateId) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_READ);
        return requireTemplate(context, templateId);
    }

    @Transactional(readOnly = true)
    public ExchangeTemplateVersion getVersion(SecurityContext context, Long versionId) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_READ);
        ExchangeTemplateVersion version = findVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(ExchangeResourceType.TEMPLATE, versionId));
        requireTemplate(context, version.templateId());
        return version;
    }

    @Transactional(readOnly = true)
    public TemplateVersionPage versions(SecurityContext context, Long templateId, int pageNo, int pageSize) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_READ);
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("invalid template version page");
        }
        ExchangeTemplate template = requireTemplate(context, templateId);
        int offset = Math.multiplyExact(pageNo - 1, pageSize);
        return new TemplateVersionPage(templates.pageExactVersions(context.appId(), template.tenantId(), templateId,
                offset, pageSize), templates.countExactVersions(context.appId(), template.tenantId(), templateId));
    }

    @Transactional
    public VersionView createDraft(
            SecurityContext context,
            Long templateId,
            CreateTemplateDraft command
    ) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_CREATE);
        Objects.requireNonNull(command, "command");
        ExchangeTemplate template = requireTemplate(context, templateId);
        Long queryVersionId = null;
        if (command.queryVersionId() != null) {
            ExchangeQueryVersion queryVersion = (template.scope() == MetadataScope.APP
                    ? queries.findAppSharedVersion(context.appId(), command.queryVersionId())
                    : queries.findVersion(context.appId(), context.tenantId(), command.queryVersionId()))
                    .filter(version -> version.status() == ExchangeVersionStatus.PUBLISHED)
                    .orElseThrow(() -> ExchangeConfigurationException.notFound(
                            ExchangeResourceType.QUERY,
                            command.queryVersionId()
                    ));
            queryVersionId = queryVersion.versionId();
        }
        Instant now = clock.instant();
        ExchangeTemplateVersion version = ExchangeTemplateVersion.draft(
                idSupplier.get(),
                templateId,
                templates.nextVersionNo(context.appId(), templateId),
                ExchangeConfigSource.ONLINE,
                command.processingMode(),
                command.templateFileCode(),
                queryVersionId,
                command.importHandlerCode(),
                command.importCommitMode(),
                command.importExecutionMode(),
                command.definitionJson(),
                command.maxRows(),
                command.timeoutSeconds(),
                context.actor().actorId(),
                now
        );
        templates.createVersion(context.appId(), version);
        log.info(
                "dataExchangeTemplateVersionChanged tenantId={} templateId={} templateCode={} versionId={} versionNo={} action={} outcome={} operatorId={} traceId={}",
                context.tenantId(),
                template.templateId(),
                template.templateCode(),
                version.versionId(),
                version.versionNo(),
                "CREATE_DRAFT",
                "SUCCESS",
                context.actor().actorId(),
                context.traceId()
        );
        return new VersionView(
                ExchangeResourceType.TEMPLATE,
                templateId,
                version.versionId(),
                version.versionNo(),
                version.source(),
                version.status(),
                version.contentDigest()
        );
    }

    @Transactional
    public VersionView updateDraft(
            SecurityContext context,
            Long versionId,
            String expectedContentDigest,
            String definitionJson
    ) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_UPDATE);
        ExchangeTemplateVersion current = findVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                ExchangeResourceType.TEMPLATE,
                versionId
        ));
        ExchangeTemplateVersion updated;
        try {
            updated = current.editDefinition(
                    definitionJson,
                    context.actor().actorId(),
                    clock.instant()
            );
        } catch (IllegalStateException exception) {
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        if (!templates.updateDraft(context.appId(), updated, expectedContentDigest)) {
            throw ExchangeConfigurationException.concurrentModification();
        }
        log.info(
                "dataExchangeTemplateVersionChanged tenantId={} templateId={} versionId={} versionNo={} action={} outcome={} operatorId={} traceId={}",
                context.tenantId(),
                updated.templateId(),
                updated.versionId(),
                updated.versionNo(),
                "UPDATE_DRAFT",
                "SUCCESS",
                context.actor().actorId(),
                context.traceId()
        );
        return view(updated);
    }

    @Transactional
    public TemplateWorkbookValidationView validateWorkbookAndSeal(SecurityContext context, Long versionId) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_UPDATE);
        if (workbookValidator == null) {
            throw ExchangeConfigurationException.spreadsheetAdapterUnavailable();
        }
        ExchangeTemplateVersion current = findVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.TEMPLATE,
                        versionId
                ));
        return validateWorkbook(context, current, current);
    }

    @Transactional
    public TemplateWorkbookValidationView uploadWorkbookAndSeal(SecurityContext context, Long versionId,
                                                                 String expectedContentDigest, String fileCode) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_UPDATE);
        ExchangeTemplateVersion current = findVersionForManagement(context, versionId)
                .orElseThrow(() -> ExchangeConfigurationException.notFound(ExchangeResourceType.TEMPLATE, versionId));
        if (!current.contentDigest().equals(expectedContentDigest)) {
            throw ExchangeConfigurationException.concurrentModification();
        }
        if (current.processingMode() == ExchangeProcessingMode.DIRECT_WRITE) {
            throw ExchangeConfigurationException.invalidDefinition("DIRECT_WRITE cannot carry a workbook");
        }
        ExchangeTemplateVersion replacement;
        try {
            replacement = current.replaceTemplateFile(Objects.requireNonNull(fileCode, "fileCode"),
                    context.actor().actorId(), clock.instant());
        } catch (IllegalStateException exception) {
            throw ExchangeConfigurationException.stateConflict(exception.getMessage());
        }
        return validateWorkbook(context, current, replacement);
    }

    private TemplateWorkbookValidationView validateWorkbook(SecurityContext context, ExchangeTemplateVersion current,
                                                             ExchangeTemplateVersion replacement) {
        if (workbookValidator == null) {
            throw ExchangeConfigurationException.spreadsheetAdapterUnavailable();
        }
        ExchangeTemplate template = requireTemplate(context, current.templateId());
        SpreadsheetTemplateDefinitionValidator.TemplateWorkbookValidationArchive result =
                workbookValidator.validateWorkbookAndSeal(context.appId(), context.tenantId(), template, replacement);
        ExchangeTemplateVersion visible = replacement;
        ArchivedExchangeFile archivedFile = result.archivedFile();
        if (archivedFile != null) {
            try {
                visible = replacement.replaceTemplateFile(
                        archivedFile.fileCode(),
                        context.actor().actorId(),
                        clock.instant()
                );
            } catch (IllegalStateException exception) {
                throw ExchangeConfigurationException.stateConflict(exception.getMessage());
            }
            if (!templates.updateDraft(context.appId(), visible, current.contentDigest())) {
                throw ExchangeConfigurationException.concurrentModification();
            }
        }
        log.info(
                "dataExchangeTemplateWorkbookValidated tenantId={} templateId={} versionId={} versionNo={} validationStatus={} archivedFileCreated={} operatorId={} traceId={}",
                context.tenantId(),
                visible.templateId(),
                visible.versionId(),
                visible.versionNo(),
                result.validationStatus(),
                archivedFile != null,
                context.actor().actorId(),
                context.traceId()
        );
        return new TemplateWorkbookValidationView(
                visible.versionId(),
                visible.templateFileCode(),
                visible.contentDigest(),
                result.validationStatus()
        );
    }

    @Transactional
    public void setEnabled(SecurityContext context, Long templateId, boolean enabled) {
        Objects.requireNonNull(context, "context");
        Instant now = clock.instant();
        String action = enabled ? "ENABLE" : "DISABLE";
        ExchangeTemplate current;
        ExchangeTemplate updated;
        try {
            requirePermission(context, ExchangePermissionCodes.TEMPLATE_DISABLE);
            current = requireTemplate(context, templateId);
            updated = enabled ? current.enable(now) : current.disable(now);
            boolean changed = current.scope() == MetadataScope.APP
                    ? templates.updateAppSharedEnabled(context.appId(), templateId, enabled, now)
                    : templates.updateEnabled(context.appId(), context.tenantId(), templateId, enabled, now);
            if (!changed) {
                throw ExchangeConfigurationException.concurrentModification();
            }
        } catch (RuntimeException exception) {
            logResourceDecision(context, templateId, "UNRESOLVED", action, "FAILURE", now);
            throw exception;
        }
        logResourceDecision(
                context, updated.templateId(), updated.templateCode(), action, "SUCCESS", now
        );
    }

    private void logResourceDecision(
            SecurityContext context,
            Long templateId,
            String templateCode,
            String action,
            String outcome,
            Instant occurredAt
    ) {
        log.info(
                "dataExchangeTemplateChanged tenantId={} templateId={} templateCode={} action={} outcome={} operatorId={} traceId={}",
                context.tenantId(),
                templateId,
                templateCode,
                action,
                outcome,
                context.actor().actorId(),
                context.traceId()
        );
    }

    private ExchangeTemplate requireTemplate(SecurityContext context, Long templateId) {
        ExchangeTemplate template = (context.isSuperAdmin()
                ? templates.findAppShared(context.appId(), templateId).or(() ->
                        templates.findForManagement(context.appId(), context.tenantId(), templateId))
                : templates.findForManagement(context.appId(), context.tenantId(), templateId))
                .orElseThrow(() -> ExchangeConfigurationException.notFound(
                        ExchangeResourceType.TEMPLATE, templateId
                ));
        if (template.scope() == MetadataScope.APP && !context.isSuperAdmin()) {
            throw ExchangeConfigurationException.forbidden("SUPER_ADMIN");
        }
        return template;
    }

    private java.util.Optional<ExchangeTemplateVersion> findVersionForManagement(
            SecurityContext context,
            Long versionId
    ) {
        return context.isSuperAdmin()
                ? templates.findAppSharedVersion(context.appId(), versionId).or(() ->
                        templates.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                : templates.findVersionForManagement(context.appId(), context.tenantId(), versionId);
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

    private static void requirePermission(SecurityContext context, String permissionCode) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(permissionCode)) {
            throw ExchangeConfigurationException.forbidden(permissionCode);
        }
    }

    private static Long tenantIdForScope(SecurityContext context, MetadataScope scope) {
        Objects.requireNonNull(scope, "scope");
        if (scope == MetadataScope.APP) {
            if (!context.isSuperAdmin()) {
                throw ExchangeConfigurationException.forbidden("SUPER_ADMIN");
            }
            return null;
        }
        return context.tenantId();
    }

    public record CreateTemplateCommand(
            String templateCode,
            ExchangeDirection direction,
            MetadataScope scope
    ) {
    }

    public record CreateTemplateDraft(
            ExchangeProcessingMode processingMode,
            String templateFileCode,
            Long queryVersionId,
            String importHandlerCode,
            ImportCommitMode importCommitMode,
            ImportExecutionMode importExecutionMode,
            String definitionJson,
            int maxRows,
            int timeoutSeconds
    ) {
    }

    public record TemplateWorkbookValidationView(
            Long versionId,
            String templateFileCode,
            String contentDigest,
            String validationStatus
    ) {
    }

    public record TemplateVersionPage(java.util.List<ExchangeTemplateVersion> items, long total) {
        public TemplateVersionPage { items = java.util.List.copyOf(items); }
    }
}
