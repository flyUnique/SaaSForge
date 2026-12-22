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
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.template.ExchangeTemplateAccessService;
import io.saasforge.dataexchange.application.template.ExchangeTemplateApplicationService;
import io.saasforge.dataexchange.application.template.ExchangeTemplatePage;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.dataexchange.domain.template.ExchangeDirection;
import io.saasforge.dataexchange.domain.template.ExchangeProcessingMode;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ImportCommitMode;
import io.saasforge.dataexchange.domain.template.ImportExecutionMode;
import io.saasforge.file.application.CreateFileAccessUrlCommand;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileAccessUrlResult;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/data-exchange")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ExchangeTemplateController {

    private static final String RESOURCE_CODE = "data-exchange:template";
    private static final String TEMPLATE_VERSION_BIZ_TYPE = "exchange_template_version";

    private final ObjectProvider<ExchangeTemplateApplicationService> templateApplicationService;
    private final ObjectProvider<ExchangeTemplateAccessService> templateAccessService;
    private final ObjectProvider<ExchangeApprovalService> approvalService;
    private final FileApplicationService fileApplicationService;
    private final ObjectMapper objectMapper;
    private final ObjectProvider<ImportHandlerRegistry> importHandlers;

    public ExchangeTemplateController(
            ObjectProvider<ExchangeTemplateApplicationService> templateApplicationService,
            ObjectProvider<ExchangeTemplateAccessService> templateAccessService,
            ObjectProvider<ExchangeApprovalService> approvalService,
            FileApplicationService fileApplicationService,
            ObjectMapper objectMapper,
            ObjectProvider<ImportHandlerRegistry> importHandlers
    ) {
        this.templateApplicationService = templateApplicationService;
        this.templateAccessService = templateAccessService;
        this.approvalService = approvalService;
        this.fileApplicationService = fileApplicationService;
        this.objectMapper = objectMapper;
        this.importHandlers = importHandlers;
    }

    @GetMapping("/import-handlers")
    @RequirePermission(permissionCode = ExchangePermissionCodes.TEMPLATE_READ, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<java.util.List<ImportHandlerRegistry.Descriptor>> importHandlers() {
        SecurityContext context = SecurityContextHolder.requireContext();
        java.util.Objects.requireNonNull(context.appId(), "appId");
        ImportHandlerRegistry registry = importHandlers.getIfAvailable();
        return WebResponse.success(registry == null ? java.util.List.of() : registry.descriptors());
    }

    @GetMapping("/templates/{templateId}/versions")
    @RequirePermission(permissionCode = ExchangePermissionCodes.TEMPLATE_READ, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<DataExchangeWebMapper.TemplateVersionDetailView>> versions(
            @PathVariable Long templateId, @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize) {
        PageRequest request = PageRequest.of(pageNo, pageSize);
        var page = templateApplicationService.getObject().versions(SecurityContextHolder.requireContext(), templateId,
                request.pageNo(), request.pageSize());
        return WebResponse.success(PageResult.of(page.items().stream()
                .map(version -> DataExchangeWebMapper.templateVersionDetail(objectMapper, version)).toList(), page.total(), request));
    }

    @GetMapping("/template-versions/{versionId}")
    @RequirePermission(permissionCode = ExchangePermissionCodes.TEMPLATE_READ, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DataExchangeWebMapper.TemplateVersionDetailView> getVersion(@PathVariable Long versionId) {
        return WebResponse.success(DataExchangeWebMapper.templateVersionDetail(objectMapper,
                templateApplicationService.getObject().getVersion(SecurityContextHolder.requireContext(), versionId)));
    }

    @PutMapping("/template-versions/{versionId}")
    @RequirePermission(permissionCode = ExchangePermissionCodes.TEMPLATE_UPDATE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DataExchangeWebMapper.ExchangeTemplateVersionView> updateDraft(@PathVariable Long versionId,
            @RequestBody UpdateTemplateDraftRequest request) {
        return WebResponse.success(DataExchangeWebMapper.templateVersion(templateApplicationService.getObject().updateDraft(
                SecurityContextHolder.requireContext(), versionId, request.expectedContentDigest(),
                DataExchangeWebMapper.json(objectMapper, request.definition(), DataExchangeWebMapper.EMPTY_JSON_OBJECT))));
    }

    @PutMapping("/template-versions/{versionId}/workbook")
    @RequirePermission(permissionCode = ExchangePermissionCodes.TEMPLATE_UPDATE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DataExchangeWebMapper.TemplateValidationView> uploadWorkbook(@PathVariable Long versionId,
            @RequestBody UploadWorkbookRequest request) {
        var result = templateApplicationService.getObject().uploadWorkbookAndSeal(SecurityContextHolder.requireContext(),
                versionId, request.expectedContentDigest(), request.fileCode());
        return WebResponse.success(new DataExchangeWebMapper.TemplateValidationView(DataExchangeWebMapper.id(result.versionId()),
                "VALID".equals(result.validationStatus()), result.validationStatus(), result.templateFileCode(), result.contentDigest()));
    }

    @PostMapping("/templates/{templateId}/enable")
    @RequirePermission(permissionCode = ExchangePermissionCodes.TEMPLATE_DISABLE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<Void> enable(@PathVariable Long templateId) {
        templateApplicationService.getObject().setEnabled(SecurityContextHolder.requireContext(), templateId, true);
        return WebResponse.success(null);
    }

    @PostMapping("/templates/{templateId}/disable")
    @RequirePermission(permissionCode = ExchangePermissionCodes.TEMPLATE_DISABLE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<Void> disable(@PathVariable Long templateId) {
        templateApplicationService.getObject().setEnabled(SecurityContextHolder.requireContext(), templateId, false);
        return WebResponse.success(null);
    }

    @PostMapping("/template-versions/{versionId}/archive")
    @RequirePermission(permissionCode = ExchangePermissionCodes.TEMPLATE_ARCHIVE, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DataExchangeWebMapper.ExchangeTemplateVersionView> archive(@PathVariable Long versionId) {
        return WebResponse.success(DataExchangeWebMapper.templateVersion(approvalService.getObject().archive(
                SecurityContextHolder.requireContext(), ExchangeResourceType.TEMPLATE, versionId)));
    }

    @GetMapping("/templates")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.TEMPLATE_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<PageResult<DataExchangeWebMapper.ExchangeTemplateView>> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        PageRequest pageRequest = PageRequest.of(pageNo, pageSize);
        ExchangeTemplatePage page = templateApplicationService.getObject().page(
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

    @PostMapping("/templates")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.TEMPLATE_CREATE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeTemplateView> create(
            @RequestBody CreateTemplateRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        ExchangeTemplate template = templateApplicationService.getObject().create(
                context,
                new ExchangeTemplateApplicationService.CreateTemplateCommand(
                        request.templateCode(),
                        request.direction(),
                        scopeOrTenant(request.scope())
                )
        );
        return WebResponse.success(DataExchangeWebMapper.from(template));
    }

    @GetMapping("/templates/{templateId}")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.TEMPLATE_READ,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeTemplateView> get(@PathVariable Long templateId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(DataExchangeWebMapper.from(
                templateApplicationService.getObject().get(context, templateId)
        ));
    }

    @PostMapping("/templates/{templateId}/versions")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.TEMPLATE_CREATE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeTemplateVersionView> createVersion(
            @PathVariable Long templateId,
            @RequestBody CreateTemplateVersionRequest request
    ) {
        SecurityContext context = SecurityContextHolder.requireContext();
        VersionView version = templateApplicationService.getObject().createDraft(
                context,
                templateId,
                new ExchangeTemplateApplicationService.CreateTemplateDraft(
                        request.processingMode(),
                        request.templateFileCode(),
                        request.queryVersionId(),
                        request.importHandlerCode(),
                        request.importCommitMode(),
                        request.importExecutionMode(),
                        DataExchangeWebMapper.json(
                                objectMapper,
                                request.definition(),
                                DataExchangeWebMapper.EMPTY_JSON_OBJECT
                        ),
                        request.maxRows(),
                        request.timeoutSeconds()
                )
        );
        return WebResponse.success(DataExchangeWebMapper.templateVersion(version));
    }

    @PostMapping("/template-versions/{versionId}/validate")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.TEMPLATE_UPDATE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.TemplateValidationView> validate(@PathVariable Long versionId) {
        ExchangeTemplateApplicationService.TemplateWorkbookValidationView result =
                templateApplicationService.getObject().validateWorkbookAndSeal(
                        SecurityContextHolder.requireContext(),
                        versionId
                );
        return WebResponse.success(new DataExchangeWebMapper.TemplateValidationView(
                DataExchangeWebMapper.id(result.versionId()),
                "VALID".equals(result.validationStatus()),
                result.validationStatus(),
                result.templateFileCode(),
                result.contentDigest()
        ));
    }

    @PostMapping("/template-versions/{versionId}/submit")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.TEMPLATE_SUBMIT,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeTemplateVersionView> submit(@PathVariable Long versionId) {
        VersionView version = approvalService.getObject().submit(
                SecurityContextHolder.requireContext(),
                ExchangeResourceType.TEMPLATE,
                versionId
        );
        return WebResponse.success(DataExchangeWebMapper.templateVersion(version));
    }

    @PostMapping("/template-versions/{versionId}/approve")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.TEMPLATE_APPROVE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeTemplateVersionView> approve(@PathVariable Long versionId) {
        VersionView version = approvalService.getObject().approve(
                SecurityContextHolder.requireContext(),
                ExchangeResourceType.TEMPLATE,
                versionId
        );
        return WebResponse.success(DataExchangeWebMapper.templateVersion(version));
    }

    @PostMapping("/template-versions/{versionId}/reject")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.TEMPLATE_APPROVE,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.ExchangeTemplateVersionView> reject(
            @PathVariable Long versionId,
            @RequestBody RejectVersionRequest request
    ) {
        VersionView version = approvalService.getObject().reject(
                SecurityContextHolder.requireContext(),
                ExchangeResourceType.TEMPLATE,
                versionId,
                request.reason()
        );
        return WebResponse.success(DataExchangeWebMapper.templateVersion(version));
    }

    @GetMapping("/template-versions/{versionId}/download")
    @RequirePermission(
            permissionCode = ExchangePermissionCodes.TEMPLATE_DOWNLOAD,
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<DataExchangeWebMapper.TemplateDownloadView> download(@PathVariable Long versionId) {
        SecurityContext context = SecurityContextHolder.requireContext();
        ExchangeTemplateAccessService.TemplateFileReference reference =
                templateAccessService.getObject().download(context, versionId);
        FileAccessUrlResult file = fileApplicationService.createAccessUrl(new CreateFileAccessUrlCommand(
                context,
                reference.fileCode(),
                FileAccessAction.DOWNLOAD,
                TEMPLATE_VERSION_BIZ_TYPE,
                reference.versionId().toString()
        ));
        return WebResponse.success(DataExchangeWebMapper.templateDownload(reference.versionId(), file));
    }

    private static MetadataScope scopeOrTenant(MetadataScope scope) {
        return scope == null ? MetadataScope.TENANT : scope;
    }

    @io.swagger.v3.oas.annotations.media.Schema(name = "ExchangeCreateTemplateRequest")
    public record CreateTemplateRequest(
            String templateCode,
            ExchangeDirection direction,
            @com.fasterxml.jackson.annotation.JsonProperty("metadataScope") @io.swagger.v3.oas.annotations.media.Schema(implementation = String.class, allowableValues = {"APP", "TENANT"}) MetadataScope scope
    ) implements io.saasforge.app.web.support.MetadataScopeBodyContract {
    }

    public record CreateTemplateVersionRequest(
            ExchangeProcessingMode processingMode,
            String templateFileCode,
            Long queryVersionId,
            String importHandlerCode,
            ImportCommitMode importCommitMode,
            ImportExecutionMode importExecutionMode,
            JsonNode definition,
            int maxRows,
            int timeoutSeconds
    ) {
    }

    public record RejectVersionRequest(String reason) {
    }

    public record UpdateTemplateDraftRequest(String expectedContentDigest, JsonNode definition) { }

    public record UploadWorkbookRequest(String expectedContentDigest, String fileCode) { }
}
