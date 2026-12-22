package io.saasforge.app.dataexchange.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.dataexchange.application.common.ExchangeApprovalService;
import io.saasforge.dataexchange.application.common.ExchangeConfigurationException;
import io.saasforge.common.json.LongValueContract;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.datasource.DataSourceApplicationService;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.datasource.ExchangeDataSourcePage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.TenantIsolationMode;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/data-exchange")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class DataSourceController {

    private static final String RESOURCE_CODE = "data-exchange:data-source";

    private final ObjectProvider<DataSourceApplicationService> dataSourceApplicationService;
    private final ObjectProvider<DataSourceConfigurationRevisionService> configurationRevisions;
    private final ObjectProvider<ExchangeApprovalService> approvalService;
    private final ObjectMapper objectMapper;

    public DataSourceController(
            ObjectProvider<DataSourceApplicationService> dataSourceApplicationService,
            ObjectProvider<DataSourceConfigurationRevisionService> configurationRevisions,
            ObjectProvider<ExchangeApprovalService> approvalService,
            ObjectMapper objectMapper
    ) {
        this.dataSourceApplicationService = dataSourceApplicationService;
        this.configurationRevisions = configurationRevisions;
        this.approvalService = approvalService;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/data-sources")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<DataExchangeWebMapper.DataSourceView>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        DataSourceApplicationService service = dataSourceApplicationService.getObject();
        ExchangeDataSourcePage page = service.page(
                context,
                keyword,
                enabled,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        );
        return WebResponse.success(PageResult.of(
                page.items().stream()
                        .map(dataSource -> sourceView(context, service, dataSource))
                        .toList(),
                page.total(),
                pageRequest
        ));
    }

    @GetMapping("/data-source-config-refs")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<DataSourceConfigRefView>> configRefs() {
        return WebResponse.success(List.of(new DataSourceConfigRefView(
                "当前系统数据库", "saasforge.data-exchange.sources.current", true, "POSTGRESQL")));
    }

    @PostMapping("/data-sources")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_CREATE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.DataSourceView> create(
            @RequestBody CreateDataSourceRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        ExchangeDataSource dataSource = dataSourceApplicationService.getObject().create(
                context,
                new DataSourceApplicationService.CreateDataSourceCommand(
                        request.dataSourceCode(),
                        scopeOrTenant(request.scope())
                )
        );
        return WebResponse.success(DataExchangeWebMapper.from(dataSource));
    }

    @GetMapping("/data-sources/{dataSourceId}")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.DataSourceView> get(@PathVariable Long dataSourceId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        DataSourceApplicationService service = dataSourceApplicationService.getObject();
        return WebResponse.success(sourceView(context, service, service.get(context, dataSourceId)));
    }

    private static DataExchangeWebMapper.DataSourceView sourceView(
            SecurityContext context,
            DataSourceApplicationService service,
            ExchangeDataSource dataSource
    ) {
        if (dataSource.scope() == MetadataScope.APP && !context.isSuperAdmin()) {
            return DataExchangeWebMapper.from(dataSource);
        }
        VersionView pending = service.latestPendingReviewVersion(context, dataSource.dataSourceId()).orElse(null);
        return DataExchangeWebMapper.from(dataSource, pending);
    }

    @PostMapping("/data-sources/{dataSourceId}/versions")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_CREATE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.DataSourceVersionView> createVersion(
            @PathVariable Long dataSourceId,
            @RequestBody CreateDataSourceVersionRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        if (request.credentialMode() == CredentialMode.ENCRYPTED_DB || request.credentialPlaintext() != null
                || request.credentialEnvelope() != null) {
            throw ExchangeConfigurationException.stateConflict("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
        }
        var command = new DataSourceApplicationService.CreateDataSourceDraft(
                request.databaseType(), request.credentialMode(), request.configRef(), null,
                DataExchangeWebMapper.json(objectMapper, request.connectionConfig(), DataExchangeWebMapper.EMPTY_JSON_OBJECT),
                DataExchangeWebMapper.json(objectMapper, request.resourcePolicy(), DataExchangeWebMapper.EMPTY_JSON_OBJECT),
                request.tenantIsolationMode());
        var service = dataSourceApplicationService.getObject();
        VersionView version;
        if (request.credentialMode() == CredentialMode.MANAGED) {
            var credential = request.credentialId();
            Long credentialId = LongValueContract.positiveString(
                    credential != null && credential.isTextual() ? credential.textValue() : null, "credentialId");
            version = service.createDraft(context, dataSourceId, command, credentialId);
        } else {
            if (request.credentialId() != null && !request.credentialId().isNull()) {
                throw ExchangeConfigurationException.stateConflict("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
            }
            version = service.createDraft(context, dataSourceId, command);
        }
        return WebResponse.success(DataExchangeWebMapper.dataSourceVersion(version));
    }

    @GetMapping("/data-source-versions/{versionId}")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.DataSourceVersionDetailView> getVersion(
            @PathVariable Long versionId
    ) {
        var detail = dataSourceApplicationService.getObject().getVersionDetail(
                SecurityContextHolder.requireContext(),
                versionId
        );
        return WebResponse.success(DataExchangeWebMapper.dataSourceVersionDetail(objectMapper, detail.version(), detail.credentialsConfigured()));
    }

    @PostMapping("/data-source-versions/{versionId}/configuration-revisions")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_UPDATE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<ConfigRevisionView> captureConfigurationRevision(@PathVariable Long versionId) {
        Long revisionId = configurationRevisions.getObject().capture(
                SecurityContextHolder.requireContext(), versionId);
        return WebResponse.success(new ConfigRevisionView(revisionId.toString()));
    }

    @PostMapping("/data-source-versions/{versionId}/test")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_TEST,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataSourceTestView> test(@PathVariable Long versionId) {
        var result = dataSourceApplicationService.getObject().testConnection(
                SecurityContextHolder.requireContext(),
                versionId
        );
        return WebResponse.success(new DataSourceTestView(
                DataExchangeWebMapper.id(result.versionId()),
                result.status(),
                result.message()
        ));
    }

    @PostMapping("/data-source-versions/{versionId}/submit")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_SUBMIT,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.DataSourceVersionView> submit(
            @PathVariable Long versionId
    ) {
        VersionView version = approvalService.getObject().submit(
                SecurityContextHolder.requireContext(),
                ExchangeResourceType.DATA_SOURCE,
                versionId
        );
        return WebResponse.success(DataExchangeWebMapper.dataSourceVersion(version));
    }

    @PostMapping("/data-source-versions/{versionId}/approve")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_APPROVE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.DataSourceVersionView> approve(
            @PathVariable Long versionId
    ) {
        VersionView version = approvalService.getObject().approve(
                SecurityContextHolder.requireContext(),
                ExchangeResourceType.DATA_SOURCE,
                versionId
        );
        return WebResponse.success(DataExchangeWebMapper.dataSourceVersion(version));
    }

    @PostMapping("/data-source-versions/{versionId}/reject")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_APPROVE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.DataSourceVersionView> reject(
            @PathVariable Long versionId,
            @RequestBody RejectVersionRequest request
    ) {
        VersionView version = approvalService.getObject().reject(
                SecurityContextHolder.requireContext(),
                ExchangeResourceType.DATA_SOURCE,
                versionId,
                request.reason()
        );
        return WebResponse.success(DataExchangeWebMapper.dataSourceVersion(version));
    }

    @PostMapping("/data-source-versions/{versionId}/retire")
    @RequirePermission(permissionCode = ExchangePermissionCodes.DATA_SOURCE_APPROVE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DataExchangeWebMapper.DataSourceVersionView> retire(
            @PathVariable Long versionId,
            @RequestBody RejectVersionRequest request
    ) {
        VersionView version = approvalService.getObject().retire(
                SecurityContextHolder.requireContext(), ExchangeResourceType.DATA_SOURCE, versionId, request.reason()
        );
        return WebResponse.success(DataExchangeWebMapper.dataSourceVersion(version));
    }

    @PostMapping("/data-source-versions/{versionId}/security-revoke")
    @RequirePermission(permissionCode = ExchangePermissionCodes.DATA_SOURCE_APPROVE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DataExchangeWebMapper.DataSourceVersionView> securityRevoke(@PathVariable Long versionId) {
        VersionView version = approvalService.getObject().securityRevoke(
                SecurityContextHolder.requireContext(), ExchangeResourceType.DATA_SOURCE, versionId
        );
        return WebResponse.success(DataExchangeWebMapper.dataSourceVersion(version));
    }

    @PostMapping("/data-sources/{dataSourceId}/grants/current-tenant")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.DATA_SOURCE_GRANT,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<Void> grantCurrentTenant(@PathVariable Long dataSourceId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        dataSourceApplicationService.getObject().grantPlatformDataSource(
                context,
                dataSourceId,
                context.tenantId()
        );
        return WebResponse.success(null);
    }

    private static MetadataScope scopeOrTenant(MetadataScope scope) {
        return scope == null ? MetadataScope.TENANT : scope;
    }

    public record CreateDataSourceRequest(
            String dataSourceCode,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    public record CreateDataSourceVersionRequest(
            String databaseType,
            CredentialMode credentialMode,
            String configRef,
            @io.swagger.v3.oas.annotations.media.Schema(hidden = true) JsonNode credentialEnvelope,
            @io.swagger.v3.oas.annotations.media.Schema(hidden = true) JsonNode credentialPlaintext,
            @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class) JsonNode credentialId,
            JsonNode connectionConfig,
            JsonNode resourcePolicy,
            TenantIsolationMode tenantIsolationMode
    ) {
    }

    public record DataSourceConfigRefView(
            String label,
            String configRef,
            boolean current,
            String databaseType
    ) {
    }

    public record ConfigRevisionView(String revisionId) {
    }

    public record RejectVersionRequest(String reason) {
    }

    public record DataSourceTestView(
            String versionId,
            String status,
            String message
    ) {
    }
}
