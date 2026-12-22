package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.file.ArchivedExchangeFile;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

import static io.saasforge.dataexchange.application.common.ExchangePermissionCodes.DATA_SOURCE_READ;
import static io.saasforge.dataexchange.application.common.ExchangePermissionCodes.QUERY_READ;
import static io.saasforge.dataexchange.application.common.ExchangePermissionCodes.TEMPLATE_READ;

/** The three owned source projections share exact identity and permission rules. */
public class ExchangeInstallationService {
    private final ExchangeDataSourceRepository sources;
    private final ExchangeQueryRepository queries;
    private final ExchangeTemplateRepository templates;
    private final MetadataOwnerAuthorizationPort access;
    private final ExchangeFilePort files;
    private final ImportHandlerRegistry handlers;

    public ExchangeInstallationService(ExchangeDataSourceRepository sources, ExchangeQueryRepository queries,
                                       ExchangeTemplateRepository templates, MetadataOwnerAuthorizationPort access, ExchangeFilePort files, ImportHandlerRegistry handlers) {
        this.sources = Objects.requireNonNull(sources);
        this.queries = Objects.requireNonNull(queries);
        this.templates = Objects.requireNonNull(templates);
        this.access = Objects.requireNonNull(access);
        this.files = Objects.requireNonNull(files);
        this.handlers = Objects.requireNonNull(handlers);
    }

    @Transactional(readOnly = true)
    public ExchangePortableContent.DataSource exportDataSourceExact(SecurityContext context, NativeMetadataSelection selected) {
        authorize(context, selected.owner(), DATA_SOURCE_READ);
        var parent = sources.findOwnedByCode(selected.owner(), selected.resourceCode()).orElseThrow(ExchangeInstallationService::unavailable);
        var version = sources.findExactVersion(selected.owner().appId(), selected.owner().tenantId(), parent.dataSourceId(), selected.versionId())
                .filter(value -> value.isExecutableWhenPinned()).orElseThrow(ExchangeInstallationService::unavailable);
        return ExchangePortableContent.dataSource(parent, version);
    }

    @Transactional(readOnly = true)
    public ExchangePortableContent.Query exportQueryExact(SecurityContext context, NativeMetadataSelection selected) {
        authorize(context, selected.owner(), QUERY_READ);
        var parent = queries.findOwnedByCode(selected.owner(), selected.resourceCode()).orElseThrow(ExchangeInstallationService::unavailable);
        var version = queries.findExactVersion(selected.owner().appId(), selected.owner().tenantId(), parent.queryId(), selected.versionId())
                .filter(value -> value.isExecutableWhenPinned()).orElseThrow(ExchangeInstallationService::unavailable);
        var source = sources.findForAcquisition(context.appId(), version.dataSourceId()).orElseThrow(ExchangeInstallationService::dependencyUnavailable);
        var owner = owner(context.appId(), source.scope(), source.tenantId());
        requireDependencyOwner(selected.owner(), owner);
        var allowed = authorize(context, owner, DATA_SOURCE_READ);
        var sourceVersion = sources.findExactVersion(owner.appId(), owner.tenantId(), source.dataSourceId(), version.dataSourceVersionId())
                .filter(value -> value.isExecutableWhenPinned() && value.contentDigest().equals(version.dataSourceVersionDigest()))
                .orElseThrow(ExchangeInstallationService::dependencyUnavailable);
        return ExchangePortableContent.query(parent, version, new ExchangePortableContent.Reference("EXCHANGE_DATA_SOURCE",
                owner.scope().name(), allowed.tenantCode(), source.dataSourceCode(), sourceVersion.versionNo()));
    }

    @Transactional(readOnly = true)
    public ExchangePortableContent.Template exportTemplateExact(SecurityContext context, NativeMetadataSelection selected) {
        authorize(context, selected.owner(), TEMPLATE_READ);
        var parent = templates.findOwnedByCode(selected.owner(), selected.resourceCode()).orElseThrow(ExchangeInstallationService::unavailable);
        var version = templates.findExactVersion(selected.owner().appId(), selected.owner().tenantId(), parent.templateId(), selected.versionId())
                .filter(value -> value.status() == ExchangeVersionStatus.PUBLISHED || value.status() == ExchangeVersionStatus.ARCHIVED)
                .orElseThrow(ExchangeInstallationService::unavailable);
        ExchangePortableContent.Reference query = null;
        if (version.queryVersionId() != null) {
            var dependency = queryDependency(context, selected.owner(), version.queryVersionId());
            var queryOwner = owner(context.appId(), dependency.parent().scope(), dependency.parent().tenantId());
            requireDependencyOwner(selected.owner(), queryOwner);
            var allowed = authorize(context, queryOwner, QUERY_READ);
            query = new ExchangePortableContent.Reference("EXCHANGE_QUERY_VERSION", queryOwner.scope().name(), allowed.tenantCode(),
                    dependency.parent().queryCode(), dependency.version().versionNo());
        }
        return ExchangePortableContent.template(parent, version, version.templateFileCode() == null ? null : "workbook", query);
    }

    @Transactional(readOnly = true)
    public NativeMetadataSelection resolveExactRevision(SecurityContext original, NativeMetadataOwner owner, ExchangeResourceType type,
            String resourceCode, int revisionNo) {
        if (revisionNo < 1) throw unavailable();
        authorize(original, owner, switch (type) {
            case DATA_SOURCE -> DATA_SOURCE_READ;
            case QUERY -> QUERY_READ;
            case TEMPLATE -> TEMPLATE_READ;
        });
        Long versionId = switch (type) {
            case DATA_SOURCE -> {
                var parent = sources.findOwnedByCode(owner, resourceCode).orElseThrow(ExchangeInstallationService::unavailable);
                yield sources.findExactRevision(owner.appId(), owner.tenantId(), parent.dataSourceId(), revisionNo)
                        .filter(value -> value.isExecutableWhenPinned()).orElseThrow(ExchangeInstallationService::unavailable).versionId();
            }
            case QUERY -> {
                var parent = queries.findOwnedByCode(owner, resourceCode).orElseThrow(ExchangeInstallationService::unavailable);
                yield queries.findExactRevision(owner.appId(), owner.tenantId(), parent.queryId(), revisionNo)
                        .filter(value -> value.isExecutableWhenPinned()).orElseThrow(ExchangeInstallationService::unavailable).versionId();
            }
            case TEMPLATE -> {
                var parent = templates.findOwnedByCode(owner, resourceCode).orElseThrow(ExchangeInstallationService::unavailable);
                yield templates.findExactRevision(owner.appId(), owner.tenantId(), parent.templateId(), revisionNo)
                        .filter(value -> value.status() == ExchangeVersionStatus.PUBLISHED || value.status() == ExchangeVersionStatus.ARCHIVED)
                        .orElseThrow(ExchangeInstallationService::unavailable).versionId();
            }
        };
        return new NativeMetadataSelection(owner, resourceCode, versionId);
    }

    @Transactional(readOnly = true)
    public SourceWorkbook exportWorkbookExact(SecurityContext original, NativeMetadataSelection selected) {
        var version = templateVersion(original, selected);
        if (version.templateFileCode() == null) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_SOURCE_FILE_ABSENT");
        var source = files.findOwnedTemplateSource(original, version.versionId(), version.templateFileCode(), ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE);
        if (source == null) throw new IllegalStateException("EXCHANGE_INSTALLATION_SOURCE_FILE_CHANGED");
        var fileTenantId = source.fileTenantId();
        var file = source.file();
        if (!file.fileCode().equals(version.templateFileCode()) || file.role() != ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE
                || file.sizeBytes() <= 0 || file.sizeBytes() > ExchangeInstallationWorkbookSource.MAX_BYTES)
            throw new IllegalStateException("EXCHANGE_INSTALLATION_SOURCE_FILE_CHANGED");
        return new SourceWorkbook(fileTenantId, version.versionId(), file);
    }

    @Transactional(readOnly = true)
    public HandlerCapability exportHandlerExact(SecurityContext original, NativeMetadataSelection selected) {
        var version = templateVersion(original, selected);
        if (version.importHandlerCode() == null) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_SOURCE_HANDLER_ABSENT");
        var handler = handlers.requireCompatible(version);
        return new HandlerCapability(handler.handlerCode(), handler.contractVersion(), handlers.contractDigest(handler.handlerCode()));
    }

    private ExchangeTemplateVersion templateVersion(SecurityContext original, NativeMetadataSelection selected) {
        authorize(original, selected.owner(), TEMPLATE_READ);
        var parent = templates.findOwnedByCode(selected.owner(), selected.resourceCode()).orElseThrow(ExchangeInstallationService::unavailable);
        return templates.findExactVersion(selected.owner().appId(), selected.owner().tenantId(), parent.templateId(), selected.versionId())
                .filter(value -> value.status() == ExchangeVersionStatus.PUBLISHED || value.status() == ExchangeVersionStatus.ARCHIVED)
                .orElseThrow(ExchangeInstallationService::unavailable);
    }

    public record SourceWorkbook(@JsonSerialize(using = ToStringSerializer.class) Long fileTenantId,
            @JsonSerialize(using = ToStringSerializer.class) Long versionId, ArchivedExchangeFile file) { }
    public record HandlerCapability(String code, String contractVersion, String contractDigest) { }

    private QueryDependency queryDependency(SecurityContext context, NativeMetadataOwner consumer, Long versionId) {
        var platform = queries.findAppSharedVersion(context.appId(), versionId);
        var version = platform.orElseGet(() -> consumer.tenantId() == null ? null
                : queries.findVersionForManagement(context.appId(), consumer.tenantId(), versionId).orElse(null));
        if (version == null || !version.isExecutableWhenPinned()) throw dependencyUnavailable();
        var parent = platform.isPresent() ? queries.findAppShared(context.appId(), version.queryId()).orElseThrow(ExchangeInstallationService::dependencyUnavailable)
                : queries.findForManagement(context.appId(), consumer.tenantId(), version.queryId()).orElseThrow(ExchangeInstallationService::dependencyUnavailable);
        return new QueryDependency(parent, version);
    }

    private MetadataOwnerAuthorizationPort.Authorization authorize(SecurityContext context, NativeMetadataOwner owner, String permission) {
        if (owner.scope().equals(MetadataScope.GLOBAL) || !Objects.equals(context.appId(), owner.appId())
                || context.actor().actorType() != PrincipalType.SYS_USER || context.actor().actorId() == null
                || !context.hasPermission(permission)) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_OWNER_DENIED");
        var grant = Objects.requireNonNull(access.requireAllowed(context, owner, permission), "EXCHANGE_INSTALLATION_AUTHORIZATION_REQUIRED");
        if (!owner.equals(grant.owner())) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_OWNER_DENIED");
        return grant;
    }

    private static NativeMetadataOwner owner(Long appId, MetadataScope scope, Long tenantId) {
        return new NativeMetadataOwner(scope == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT, appId, tenantId);
    }

    private static void requireDependencyOwner(NativeMetadataOwner consumer, NativeMetadataOwner dependency) {
        if (!consumer.appId().equals(dependency.appId()) || dependency.tenantId() != null && !dependency.tenantId().equals(consumer.tenantId()))
            throw dependencyUnavailable();
    }

    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("EXCHANGE_INSTALLATION_SOURCE_VERSION_UNAVAILABLE"); }
    private static IllegalArgumentException dependencyUnavailable() { return new IllegalArgumentException("EXCHANGE_INSTALLATION_DEPENDENCY_UNAVAILABLE"); }
    private record QueryDependency(ExchangeQuery parent, ExchangeQueryVersion version) { }
}
