package io.saasforge.dataexchange.application.template;

import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

public class ExchangeTemplateAccessService {

    private static final Logger log = LoggerFactory.getLogger(ExchangeTemplateAccessService.class);

    private final ExchangeTemplateRepository templates;
    private final ExchangeTemplateDefinitionValidator validator;

    public ExchangeTemplateAccessService(
            ExchangeTemplateRepository templates,
            ExchangeTemplateDefinitionValidator validator
    ) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.validator = Objects.requireNonNull(validator, "validator");
    }

    @Transactional(readOnly = true)
    public TemplateValidationResult validate(SecurityContext context, Long versionId) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_UPDATE);
        ExchangeTemplateVersion version = requireVersion(context, versionId);
        ExchangeTemplate template = requireTemplate(context, version.templateId());
        validator.validate(template, version);
        log.info("exchangeTemplateValidated tenantId={} templateId={} versionId={} scope={}",
                context.tenantId(), template.templateId(), version.versionId(), template.scope());
        return new TemplateValidationResult(version.versionId(), true);
    }

    @Transactional(readOnly = true)
    public TemplateFileReference download(SecurityContext context, Long versionId) {
        requirePermission(context, ExchangePermissionCodes.TEMPLATE_DOWNLOAD);
        ExchangeTemplateVersion version = requireVersion(context, versionId);
        ExchangeTemplate template = requireTemplate(context, version.templateId());
        if (version.templateFileCode() == null || version.templateFileCode().isBlank()) {
            throw ExchangeConfigurationException.invalidDefinition("template version does not have a file");
        }
        log.info("exchangeTemplateDownloadPrepared tenantId={} templateId={} versionId={} scope={} filePresent=true",
                context.tenantId(), template.templateId(), version.versionId(), template.scope());
        return new TemplateFileReference(version.versionId(), version.templateFileCode());
    }

    private ExchangeTemplateVersion requireVersion(SecurityContext context, Long versionId) {
        return (context.isSuperAdmin()
                ? templates.findAppSharedVersion(context.appId(), versionId).or(() ->
                        templates.findVersionForManagement(context.appId(), context.tenantId(), versionId))
                : templates.findVersionForManagement(context.appId(), context.tenantId(), versionId))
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
        if (template.scope() == MetadataScope.APP && !context.isSuperAdmin()) {
            throw ExchangeConfigurationException.forbidden("SUPER_ADMIN");
        }
        return template;
    }

    private static void requirePermission(SecurityContext context, String permissionCode) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER
                || !context.hasPermission(permissionCode)) {
            throw ExchangeConfigurationException.forbidden(permissionCode);
        }
    }

    public record TemplateValidationResult(
            Long versionId,
            boolean valid
    ) {
    }

    public record TemplateFileReference(
            Long versionId,
            String fileCode
    ) {
    }
}
