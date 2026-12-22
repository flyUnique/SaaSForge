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
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.common.VersionView;
import io.saasforge.dataexchange.application.port.SqlValidationResult;
import io.saasforge.dataexchange.application.query.ExchangeQueryApplicationService;
import io.saasforge.dataexchange.application.query.ExchangeQueryPage;
import io.saasforge.dataexchange.application.query.ExchangeQueryPreviewService;
import io.saasforge.dataexchange.application.query.ExchangeQuerySchemaInferenceService;
import io.saasforge.dataexchange.application.query.InferredQueryOutputColumn;
import io.saasforge.dataexchange.application.query.QueryPreviewResult;
import io.saasforge.dataexchange.application.query.PublishedExchangeQueryReadService;
import io.saasforge.dataexchange.application.query.PublishedQuerySelection;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.QueryDataScope;
import io.saasforge.dataexchange.domain.query.QueryScopeEnforcementMode;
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

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/data-exchange")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ExchangeQueryController {

    private static final String RESOURCE_CODE = "data-exchange:query";
    private static final Set<String> TRUSTED_ONLY_PARAMETERS = Set.of(
            "tenantId",
            "userId",
            "requestedBy",
            "requestedById",
            "principalId"
    );

    private final ObjectProvider<ExchangeQueryApplicationService> queryApplicationService;
    private final ObjectProvider<PublishedExchangeQueryReadService> publishedQueryReadService;
    private final ObjectProvider<ExchangeQueryPreviewService> queryPreviewService;
    private final ObjectProvider<ExchangeQuerySchemaInferenceService> querySchemaInferenceService;
    private final ObjectProvider<ExchangeApprovalService> approvalService;
    private final ObjectMapper objectMapper;

    public ExchangeQueryController(
            ObjectProvider<ExchangeQueryApplicationService> queryApplicationService,
            ObjectProvider<PublishedExchangeQueryReadService> publishedQueryReadService,
            ObjectProvider<ExchangeQueryPreviewService> queryPreviewService,
            ObjectProvider<ExchangeQuerySchemaInferenceService> querySchemaInferenceService,
            ObjectProvider<ExchangeApprovalService> approvalService,
            ObjectMapper objectMapper
    ) {
        this.queryApplicationService = queryApplicationService;
        this.publishedQueryReadService = publishedQueryReadService;
        this.queryPreviewService = queryPreviewService;
        this.querySchemaInferenceService = querySchemaInferenceService;
        this.approvalService = approvalService;
        this.objectMapper = objectMapper;
    }

    @GetMapping("/queries")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<DataExchangeWebMapper.ExchangeQueryView>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        ExchangeQueryPage page = queryApplicationService.getObject().page(
                context,
                keyword,
                enabled,
                pageRequest.pageNo(),
                pageRequest.pageSize()
        );
        return WebResponse.success(PageResult.of(
                page.items().stream().map(DataExchangeWebMapper::from).toList(),
                page.total(),
                pageRequest
        ));
    }

    @GetMapping("/queries/management")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_APPROVE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<DataExchangeWebMapper.ExchangeQueryView>> listForManagement(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        ExchangeQueryPage page = queryApplicationService.getObject().pageForManagement(
                context, keyword, enabled, pageRequest.pageNo(), pageRequest.pageSize()
        );
        return WebResponse.success(PageResult.of(
                page.items().stream().map(DataExchangeWebMapper::from).toList(),
                page.total(),
                pageRequest
        ));
    }

    @GetMapping("/queries/{queryId}/open-version")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_APPROVE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<OpenQueryVersionView> latestOpenVersion(@PathVariable Long queryId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        String versionId = queryApplicationService.getObject()
                .latestOpenVersionIdForManagement(context, queryId)
                .map(String::valueOf)
                .orElse(null);
        return WebResponse.success(new OpenQueryVersionView(versionId));
    }

    @PostMapping("/queries")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_CREATE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeQueryView> create(
            @RequestBody CreateQueryRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        ExchangeQuery query = queryApplicationService.getObject().create(
                context,
                new ExchangeQueryApplicationService.CreateQueryCommand(
                        request.queryCode(),
                        scopeOrTenant(request.scope())
                )
        );
        return WebResponse.success(DataExchangeWebMapper.from(query));
    }

    @GetMapping("/queries/{queryId}")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeQueryView> get(@PathVariable Long queryId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(DataExchangeWebMapper.from(
                queryApplicationService.getObject().get(context, queryId)
        ));
    }

    @GetMapping("/query-versions/{versionId}")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeQueryVersionDetailView> getVersion(
            @PathVariable Long versionId
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(DataExchangeWebMapper.queryVersionDetail(
                objectMapper,
                queryApplicationService.getObject().getVersion(context, versionId)
        ));
    }

    @GetMapping("/query-versions/{versionId}/selection")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PublishedQuerySelection> publishedSelection(@PathVariable Long versionId) {
        return WebResponse.success(publishedQueryReadService.getObject().getPublishedSelection(
                SecurityContextHolder.requireContext(), versionId));
    }

    @PostMapping("/queries/{queryId}/versions")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_CREATE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeQueryVersionView> createVersion(
            @PathVariable Long queryId,
            @RequestBody CreateQueryVersionRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        VersionView version = queryApplicationService.getObject().createDraft(
                context,
                queryId,
                new ExchangeQueryApplicationService.CreateQueryDraft(
                        request.sql(),
                        request.dataScope(),
                        request.dataSourceVersionId(),
                        DataExchangeWebMapper.json(
                                objectMapper,
                                request.parameterSchema(),
                                DataExchangeWebMapper.EMPTY_JSON_OBJECT
                        ),
                        DataExchangeWebMapper.json(
                                objectMapper,
                                request.outputSchema(),
                                DataExchangeWebMapper.EMPTY_JSON_ARRAY
                        ),
                        request.maxRows(),
                        request.queryTimeoutSeconds(),
                        request.securityScopeContract() == null ? null
                                : new ExchangeQueryApplicationService.SecurityScopeContractDefinition(
                                request.securityScopeContract().resourceCode(),
                                request.securityScopeContract().contractVersion(),
                                request.securityScopeContract().enforcementMode(),
                                request.securityScopeContract().supportedDataScopeTypes(),
                                request.securityScopeContract().protectedRelationsOrViews(),
                                request.securityScopeContract().requiredSessionKeys(),
                                request.securityScopeContract().guardProfileCode(), request.securityScopeContract().requiredPermissionCode()
                        ), request.configRevisionId()
                )
        );
        return WebResponse.success(DataExchangeWebMapper.queryVersion(version));
    }

    @PostMapping("/query-versions/{versionId}/validate")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_PREVIEW,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<SqlValidationResult> validate(@PathVariable Long versionId) {
        return WebResponse.success(queryPreviewService.getObject().validate(
                SecurityContextHolder.requireContext(),
                versionId
        ));
    }

    @PostMapping("/query-versions/{versionId}/preview")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_PREVIEW,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<QueryPreviewResult> preview(
            @PathVariable Long versionId,
            @RequestBody(required = false) PreviewQueryRequest request
    ) {
        Map<String, Object> parameters = request == null ? Map.of() : sanitizedParameters(request.parameters());
        return WebResponse.success(DataExchangeWebMapper.preview(queryPreviewService.getObject().preview(
                SecurityContextHolder.requireContext(),
                versionId,
                parameters
        )));
    }

    @PostMapping("/query-output-schema/infer")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_PREVIEW,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<java.util.List<InferredQueryOutputColumn>> inferOutputSchema(
            @RequestBody InferQueryOutputSchemaRequest request
    ) {
        return WebResponse.success(querySchemaInferenceService.getObject().infer(
                SecurityContextHolder.requireContext(),
                request.dataSourceVersionId(),
                request.dataScope() == null ? QueryDataScope.TENANT : request.dataScope(),
                request.sql()
        ));
    }

    @PostMapping("/query-versions/{versionId}/submit")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_SUBMIT,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeQueryVersionView> submit(@PathVariable Long versionId) {
        VersionView version = approvalService.getObject().submit(
                SecurityContextHolder.requireContext(),
                ExchangeResourceType.QUERY,
                versionId
        );
        return WebResponse.success(DataExchangeWebMapper.queryVersion(version));
    }

    @PostMapping("/query-versions/{versionId}/approve")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_APPROVE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeQueryVersionView> approve(@PathVariable Long versionId) {
        VersionView version = approvalService.getObject().approve(
                SecurityContextHolder.requireContext(),
                ExchangeResourceType.QUERY,
                versionId
        );
        return WebResponse.success(DataExchangeWebMapper.queryVersion(version));
    }

    @PostMapping("/query-versions/{versionId}/reject")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.QUERY_APPROVE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeQueryVersionView> reject(
            @PathVariable Long versionId,
            @RequestBody RejectVersionRequest request
    ) {
        VersionView version = approvalService.getObject().reject(
                SecurityContextHolder.requireContext(),
                ExchangeResourceType.QUERY,
                versionId,
                request.reason()
        );
        return WebResponse.success(DataExchangeWebMapper.queryVersion(version));
    }

    @PostMapping("/query-versions/{versionId}/retire")
    @RequirePermission(permissionCode = ExchangePermissionCodes.QUERY_APPROVE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DataExchangeWebMapper.ExchangeQueryVersionView> retire(
            @PathVariable Long versionId,
            @RequestBody RejectVersionRequest request
    ) {
        VersionView version = approvalService.getObject().retire(
                SecurityContextHolder.requireContext(), ExchangeResourceType.QUERY, versionId, request.reason()
        );
        return WebResponse.success(DataExchangeWebMapper.queryVersion(version));
    }

    @PostMapping("/query-versions/{versionId}/security-revoke")
    @RequirePermission(permissionCode = ExchangePermissionCodes.QUERY_APPROVE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DataExchangeWebMapper.ExchangeQueryVersionView> securityRevoke(@PathVariable Long versionId) {
        VersionView version = approvalService.getObject().securityRevoke(
                SecurityContextHolder.requireContext(), ExchangeResourceType.QUERY, versionId
        );
        return WebResponse.success(DataExchangeWebMapper.queryVersion(version));
    }

    private static MetadataScope scopeOrTenant(MetadataScope scope) {
        return scope == null ? MetadataScope.TENANT : scope;
    }

    private static Map<String, Object> sanitizedParameters(Map<String, Object> parameters) {
        if (parameters == null || parameters.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> sanitized = new LinkedHashMap<>();
        parameters.forEach((key, value) -> {
            if (key != null && !key.startsWith("__") && !TRUSTED_ONLY_PARAMETERS.contains(key)) {
                sanitized.put(key, value);
            }
        });
        return sanitized;
    }

    public record CreateQueryRequest(
            String queryCode,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    public record OpenQueryVersionView(String versionId) {
    }

    public record CreateQueryVersionRequest(
            String sql,
            QueryDataScope dataScope,
            Long dataSourceVersionId,
            JsonNode parameterSchema,
            JsonNode outputSchema,
            int maxRows,
            int queryTimeoutSeconds,
            SecurityScopeContractRequest securityScopeContract,
            Long configRevisionId
    ) {
    }

    public record SecurityScopeContractRequest(
            String resourceCode,
            int contractVersion,
            QueryScopeEnforcementMode enforcementMode,
            Set<DataScopeType> supportedDataScopeTypes,
            java.util.List<String> protectedRelationsOrViews,
            Set<String> requiredSessionKeys,
            String guardProfileCode,
            String requiredPermissionCode
    ) {
    }

    public record PreviewQueryRequest(Map<String, Object> parameters) {
    }

    public record InferQueryOutputSchemaRequest(
            Long dataSourceVersionId,
            QueryDataScope dataScope,
            String sql
    ) {
    }

    public record RejectVersionRequest(String reason) {
    }
}
