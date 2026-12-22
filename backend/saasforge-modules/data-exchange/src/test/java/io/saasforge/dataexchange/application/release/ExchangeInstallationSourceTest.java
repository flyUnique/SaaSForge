package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadata.installation.NativeMetadataSelection;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static io.saasforge.dataexchange.application.common.ExchangePermissionCodes.DATA_SOURCE_READ;
import static io.saasforge.dataexchange.application.common.ExchangePermissionCodes.QUERY_READ;
import static io.saasforge.dataexchange.application.common.ExchangePermissionCodes.TEMPLATE_READ;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ExchangeInstallationSourceTest {
    private final ExchangeDataSourceRepository sources = mock(ExchangeDataSourceRepository.class);
    private final ExchangeQueryRepository queries = mock(ExchangeQueryRepository.class);
    private final ExchangeTemplateRepository templates = mock(ExchangeTemplateRepository.class);
    private final MetadataOwnerAuthorizationPort access = mock(MetadataOwnerAuthorizationPort.class);
    private final Instant now = Instant.parse("2026-10-04T04:00:00Z");

    @ParameterizedTest
    @CsvSource({"11,7,APP", "11,7,TENANT", "21,17,APP", "21,17,TENANT"})
    void exportsFullScopedSourceWithoutChangingTheOriginalSecurityContext(long appId, long tenantId, String scope) {
        var owner = new NativeMetadataOwner(MetadataScope.valueOf(scope), appId, scope.equals("TENANT") ? tenantId : null);
        var context = context(appId, tenantId);
        var resourceScope = scope.equals("TENANT") ? MetadataScope.TENANT : MetadataScope.APP;
        var source = ExchangeDataSource.create(101L, appId, "SOURCE", resourceScope, owner.tenantId(), now).disable(now);
        var sourceVersion = ExchangeDataSourceVersion.draft(111L, 101L, 3, ExchangeConfigSource.ONLINE, "POSTGRESQL",
                CredentialMode.CONFIG_REF, "saasforge.data-exchange.sources.target", "{}", "{\"maxPoolSize\":17}",
                TenantIsolationMode.TENANT_DEDICATED, 701L, now).submit(702L, now).approve(703L, now);
        var query = ExchangeQuery.create(201L, appId, "QUERY", resourceScope, owner.tenantId(), now).disable(now);
        var queryVersion = ExchangeQueryVersion.draft(211L, 201L, 5, ExchangeConfigSource.ONLINE,
                "select amount from public.entries", QueryDataScope.PLATFORM, source.dataSourceId(), sourceVersion.versionId(),
                sourceVersion.contentDigest(), null, "{}", "[]", 13579, 83, 701L, now).submit(702L, now).approve(703L, now);
        var template = ExchangeTemplate.create(301L, appId, "TEMPLATE", ExchangeDirection.IMPORT, resourceScope, owner.tenantId(), now).disable(now);
        var templateVersion = ExchangeTemplateVersion.draft(311L, 301L, 7, ExchangeConfigSource.ONLINE,
                ExchangeProcessingMode.STRICT_TEMPLATE, "source-file-code", null, "REGISTERED_HANDLER", ImportCommitMode.PARTIAL,
                ImportExecutionMode.REQUIRE_CONFIRMATION, "{\"sheetName\":\"Rows\",\"headers\":[\"amount\"]}",
                34567, 93, 701L, now).submit(702L, now).approve(703L, now);
        for (var permission : List.of(DATA_SOURCE_READ, QUERY_READ, TEMPLATE_READ)) {
            when(access.requireAllowed(context, owner, permission)).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(
                    owner, scope.equals("TENANT") ? "tenant-" + tenantId : null, true));
        }
        when(sources.findOwnedByCode(owner, "SOURCE")).thenReturn(Optional.of(source));
        when(sources.findExactVersion(appId, owner.tenantId(), 101L, 111L)).thenReturn(Optional.of(sourceVersion));
        when(sources.findForAcquisition(appId, 101L)).thenReturn(Optional.of(source));
        when(queries.findOwnedByCode(owner, "QUERY")).thenReturn(Optional.of(query));
        when(queries.findExactVersion(appId, owner.tenantId(), 201L, 211L)).thenReturn(Optional.of(queryVersion));
        when(templates.findOwnedByCode(owner, "TEMPLATE")).thenReturn(Optional.of(template));
        when(templates.findExactVersion(appId, owner.tenantId(), 301L, 311L)).thenReturn(Optional.of(templateVersion));
        var service = new ExchangeInstallationService(sources, queries, templates, access, mock(io.saasforge.dataexchange.application.port.ExchangeFilePort.class),
                new io.saasforge.dataexchange.application.importing.ImportHandlerRegistry(List.of()));
        var exportedSource = service.exportDataSourceExact(context, new NativeMetadataSelection(owner, "SOURCE", 111L));
        var exportedQuery = service.exportQueryExact(context, new NativeMetadataSelection(owner, "QUERY", 211L));
        var exportedTemplate = service.exportTemplateExact(context, new NativeMetadataSelection(owner, "TEMPLATE", 311L));
        assertThat(exportedSource.parent().enabled()).isFalse();
        assertThat(exportedQuery.parent().enabled()).isFalse();
        assertThat(exportedQuery.dataSource()).isEqualTo(new ExchangePortableContent.Reference("EXCHANGE_DATA_SOURCE", scope,
                scope.equals("TENANT") ? "tenant-" + tenantId : null, "SOURCE", 3));
        assertThat(exportedQuery.maxRows()).isEqualTo(13579);
        assertThat(exportedTemplate.attachmentLogicalKey()).isEqualTo("workbook");
        assertThat(exportedTemplate.importCommitMode()).isEqualTo(ImportCommitMode.PARTIAL);
        assertThat(exportedTemplate.maxRows()).isEqualTo(34567);
        assertThat(context.tenantId()).isEqualTo(tenantId);
        verify(access).requireAllowed(context, owner, TEMPLATE_READ);
        verify(queries, never()).findAppSharedByCode(appId, "QUERY");
        when(sources.findExactVersion(appId, owner.tenantId(), 101L, 111L))
                .thenReturn(Optional.of(sourceVersion.securityRevoke(703L, now)));
        assertThatThrownBy(() -> service.exportDataSourceExact(context, new NativeMetadataSelection(owner, "SOURCE", 111L)))
                .hasMessage("EXCHANGE_INSTALLATION_SOURCE_VERSION_UNAVAILABLE");
        assertThatThrownBy(() -> service.exportQueryExact(context, new NativeMetadataSelection(owner, "QUERY", 211L)))
                .hasMessage("EXCHANGE_INSTALLATION_DEPENDENCY_UNAVAILABLE");
        var otherApp = new NativeMetadataOwner(MetadataScope.valueOf(scope), appId + 1, owner.tenantId());
        assertThatThrownBy(() -> service.exportDataSourceExact(context, new NativeMetadataSelection(otherApp, "SOURCE", 111L)))
                .hasMessage("EXCHANGE_INSTALLATION_OWNER_DENIED");
    }

    @ParameterizedTest
    @CsvSource({"11,7,APP", "11,7,TENANT", "21,17,APP", "21,17,TENANT"})
    void workbookSourceUsesTheExactNativeOwnerVersionRoleAndFrozenDescriptor(long appId, long tenantId, String scope) {
        var owner = new NativeMetadataOwner(MetadataScope.valueOf(scope), appId, scope.equals("TENANT") ? tenantId : null);
        var context = context(appId, tenantId);
        var template = ExchangeTemplate.create(301L, appId, "WORKBOOK", ExchangeDirection.IMPORT,
                scope.equals("APP") ? MetadataScope.APP : MetadataScope.TENANT, owner.tenantId(), now);
        var version = ExchangeTemplateVersion.draft(311L, 301L, 3, ExchangeConfigSource.ONLINE, ExchangeProcessingMode.STRICT_TEMPLATE,
                "workbook-code", null, "REGISTERED_HANDLER", ImportCommitMode.ATOMIC, ImportExecutionMode.REQUIRE_CONFIRMATION,
                "{\"sheetName\":\"Rows\",\"headers\":[\"amount\"]}", 13579, 83, 701L, now).submit(702L, now).approve(703L, now);
        when(access.requireAllowed(context, owner, TEMPLATE_READ)).thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner,
                owner.tenantId() == null ? null : "tenant-" + tenantId, false));
        when(templates.findOwnedByCode(owner, "WORKBOOK")).thenReturn(Optional.of(template));
        when(templates.findExactVersion(appId, owner.tenantId(), 301L, 311L)).thenReturn(Optional.of(version));
        var files = mock(io.saasforge.dataexchange.application.port.ExchangeFilePort.class);
        var workbook = new io.saasforge.dataexchange.application.file.ArchivedExchangeFile("workbook-code", "records.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", 3137, "a".repeat(64),
                io.saasforge.dataexchange.application.file.ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE);
        when(files.findOwnedTemplateSource(context, version.versionId(), version.templateFileCode(), workbook.role()))
                .thenReturn(new io.saasforge.dataexchange.application.file.OwnedExchangeFile(tenantId + 1000, workbook));
        var service = new ExchangeInstallationService(sources, queries, templates, access, files,
                new io.saasforge.dataexchange.application.importing.ImportHandlerRegistry(List.of()));
        var selected = new NativeMetadataSelection(owner, "WORKBOOK", version.versionId());
        var result = service.exportWorkbookExact(context, selected);
        assertThat(result.versionId()).isEqualTo(version.versionId());
        assertThat(result.fileTenantId()).isEqualTo(tenantId + 1000);
        assertThat(result.file()).isEqualTo(workbook);
        when(files.findOwnedTemplateSource(context, version.versionId(), version.templateFileCode(), workbook.role()))
                .thenReturn(new io.saasforge.dataexchange.application.file.OwnedExchangeFile(tenantId + 1000,
                new io.saasforge.dataexchange.application.file.ArchivedExchangeFile("changed-file", workbook.filename(), workbook.contentType(),
                    workbook.sizeBytes(), workbook.checksumSha256(), workbook.role())));
        assertThatThrownBy(() -> service.exportWorkbookExact(context, selected)).hasMessage("EXCHANGE_INSTALLATION_SOURCE_FILE_CHANGED");
    }

    private SecurityContext context(long appId, long tenantId) {
        return new SecurityContext(new TenantContext(tenantId, "tenant-" + tenantId, "INTERNAL", "Tenant", 1),
                new AppContext(appId, "app-" + appId, "App", 1), new SecurityActor(PrincipalType.SYS_USER, 701L, "Operator", "INTERNAL"),
                Set.of(), Set.of(DATA_SOURCE_READ, QUERY_READ, TEMPLATE_READ), List.of(), "trace-export");
    }
}
