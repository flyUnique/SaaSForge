package io.saasforge.app.contract.web;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.contract.application.ContractDocumentOptionCatalog;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.contract.application.ContractTemplatePage;
import io.saasforge.contract.application.ContractTemplatePreviewApplicationService;
import io.saasforge.contract.application.ContractTemplateValidationResult;
import io.saasforge.contract.application.ContractTemplateVersionPage;
import io.saasforge.contract.application.command.ContractTemplateVersionActionCommand;
import io.saasforge.contract.application.command.CreateContractTemplateCommand;
import io.saasforge.contract.application.command.CreateContractTemplatePreviewJobCommand;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand.EntityOptionInput;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand.SealOptionInput;
import io.saasforge.contract.application.command.SaveContractTemplateVersionCommand.SignerOptionInput;
import io.saasforge.contract.application.command.UpdateContractTemplateCommand;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import io.swagger.v3.oas.annotations.Operation;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/contracts/templates")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class ContractTemplateController {

    private static final String RESOURCE_CODE = "contract:template";
    private static final String READ_PERMISSION = "contract:template:read";
    private static final String MANAGE_PERMISSION = "contract:template:manage";

    private final ObjectProvider<ContractTemplateApplicationService> templateServiceProvider;
    private final ObjectProvider<ContractTemplatePreviewApplicationService> previewServiceProvider;
    private final ContractWebMapper mapper;

    public ContractTemplateController(
            ObjectProvider<ContractTemplateApplicationService> templateServiceProvider,
            ObjectProvider<ContractTemplatePreviewApplicationService> previewServiceProvider,
            ObjectMapper objectMapper
    ) {
        this.templateServiceProvider = templateServiceProvider;
        this.previewServiceProvider = previewServiceProvider;
        mapper = new ContractWebMapper(objectMapper);
    }

    @GetMapping
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<ContractTemplateResponse.Template>> list(
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest request = PageRequest.of(pageNo, pageSize);
        ContractTemplatePage page = templateService().listTemplates(context(), request.pageNo(), request.pageSize());
        return WebResponse.success(PageResult.of(
                page.items().stream().map(ContractTemplateResponse.Template::from).toList(),
                page.total(),
                request
        ));
    }

    @PostMapping
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplateResponse.Template> create(@RequestBody JsonNode requestNode) {
        CreateContractTemplateRequest request = mapper.read(requestNode, CreateContractTemplateRequest.class);
        return WebResponse.success(ContractTemplateResponse.Template.from(templateService().createTemplate(
                context(),
                new CreateContractTemplateCommand(
                        request.templateCode(), request.templateName(), request.bizScene(), request.description()
                )
        )));
    }

    @PutMapping("/{templateId}")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplateResponse.Template> update(
            @PathVariable Long templateId,
            @RequestBody JsonNode requestNode
    ) {
        UpdateContractTemplateRequest request = mapper.read(requestNode, UpdateContractTemplateRequest.class);
        return WebResponse.success(ContractTemplateResponse.Template.from(templateService().updateTemplate(
                context(),
                new UpdateContractTemplateCommand(
                        templateId,
                        ContractWebMapper.requiredVersion(request.versionNo()),
                        request.templateName(),
                        request.bizScene(),
                        request.description()
                )
        )));
    }

    @PostMapping("/{templateId}/disable")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplateResponse.Template> disable(
            @PathVariable Long templateId,
            @RequestBody JsonNode requestNode
    ) {
        ContractTemplateVersionActionRequest request = mapper.read(
                requestNode,
                ContractTemplateVersionActionRequest.class
        );
        return WebResponse.success(ContractTemplateResponse.Template.from(templateService().disableTemplate(
                context(), templateId, ContractWebMapper.requiredVersion(request.versionNo()), request.reason()
        )));
    }

    @PostMapping("/{templateId}/enable")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplateResponse.Template> enable(
            @PathVariable Long templateId,
            @RequestBody JsonNode requestNode
    ) {
        ContractTemplateVersionActionRequest request = mapper.read(
                requestNode,
                ContractTemplateVersionActionRequest.class
        );
        return WebResponse.success(ContractTemplateResponse.Template.from(templateService().enableTemplate(
                context(), templateId, ContractWebMapper.requiredVersion(request.versionNo()), request.reason()
        )));
    }

    @GetMapping("/{templateId}/versions")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<PageResult<ContractTemplateResponse.Version>> listVersions(
            @PathVariable Long templateId,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        PageRequest request = PageRequest.of(pageNo, pageSize);
        ContractTemplateVersionPage page = templateService().listVersions(
                context(), templateId, request.pageNo(), request.pageSize()
        );
        return WebResponse.success(PageResult.of(
                page.items().stream().map(ContractTemplateResponse.Version::from).toList(),
                page.total(),
                request
        ));
    }

    @PostMapping("/{templateId}/versions")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplateResponse.Version> createVersion(
            @PathVariable Long templateId,
            @RequestBody JsonNode requestNode
    ) {
        SaveContractTemplateVersionRequest request = mapper.read(
                requestNode,
                SaveContractTemplateVersionRequest.class
        );
        if (request.versionNo() != null) {
            throw new IllegalArgumentException("versionNo is not allowed when creating a template version");
        }
        Long documentTemplateId = ContractWebMapper.optionalId(request.documentTemplateId(), "documentTemplateId");
        Long documentRevisionId = ContractWebMapper.optionalId(request.documentRevisionId(), "documentRevisionId");
        Long documentMappingId = ContractWebMapper.optionalId(request.documentMappingId(), "documentMappingId");
        if ((documentTemplateId == null) != (documentMappingId == null) || (documentTemplateId == null) != (documentRevisionId == null)) {
            throw new IllegalArgumentException("documentTemplateId, documentRevisionId and documentMappingId must be provided together");
        }
        io.saasforge.contract.domain.ContractTemplateVersion version = documentTemplateId == null
                ? templateService().createDraft(context(), templateId, request.versionName(), request.changeSummary())
                : templateService().createDraft(
                        context(), templateId, request.versionName(), request.changeSummary(),
                        documentTemplateId, documentRevisionId, documentMappingId
                );
        return WebResponse.success(ContractTemplateResponse.Version.from(version));
    }

    @PutMapping("/{templateId}/versions/{versionId}")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplateResponse.Version> saveVersion(
            @PathVariable Long templateId,
            @PathVariable Long versionId,
            @RequestBody JsonNode requestNode
    ) {
        SaveContractTemplateVersionRequest request = mapper.read(
                requestNode,
                SaveContractTemplateVersionRequest.class
        );
        requireConfiguration(request);
        return WebResponse.success(ContractTemplateResponse.Version.from(templateService().saveDraft(
                context(), templateId,
                new SaveContractTemplateVersionCommand(
                        versionId,
                        ContractWebMapper.requiredVersion(request.versionNo()),
                        request.versionName(),
                        ContractWebMapper.requiredId(request.documentTemplateId(), "documentTemplateId"),
                        ContractWebMapper.requiredId(request.documentRevisionId(), "documentRevisionId"),
                        ContractWebMapper.requiredId(request.documentMappingId(), "documentMappingId"),
                        mapper.write(request.variableSchema()),
                        mapper.write(request.signerSchema()),
                        mapper.write(request.signFieldSchema()),
                        mapper.write(request.sampleData()),
                        request.signMode(),
                        request.signDeadlineDays(),
                        request.allowRuntimeSelection(),
                        entityOptions(request.entityOptions()),
                        signerOptions(request.signerOptions()),
                        sealOptions(request.sealOptions()),
                        request.changeSummary(),
                        request.previewId(),
                        request.previewPdfChecksum()
                )
        )));
    }

    @DeleteMapping("/{templateId}/versions/{versionId}")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<Void> deleteDraftVersion(
            @PathVariable Long templateId,
            @PathVariable Long versionId,
            @RequestBody JsonNode requestNode
    ) {
        ContractTemplateVersionActionRequest request = mapper.read(
                requestNode,
                ContractTemplateVersionActionRequest.class
        );
        templateService().deleteDraftVersion(
                context(), templateId, versionId,
                ContractWebMapper.requiredVersion(request.versionNo()),
                request.reason()
        );
        return WebResponse.success(null);
    }

    @DeleteMapping("/{templateId}")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<Void> deleteTemplate(
            @PathVariable Long templateId,
            @RequestBody JsonNode requestNode
    ) {
        ContractTemplateVersionActionRequest request = mapper.read(
                requestNode,
                ContractTemplateVersionActionRequest.class
        );
        templateService().deleteTemplate(
                context(),
                templateId,
                ContractWebMapper.requiredVersion(request.versionNo()),
                request.reason()
        );
        return WebResponse.success(null);
    }

    @PostMapping("/{templateId}/versions/{versionId}/validate")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplateValidationResult> validate(
            @PathVariable Long templateId,
            @PathVariable Long versionId,
            @RequestBody JsonNode requestNode
    ) {
        ContractTemplateVersionActionRequest request = mapper.read(
                requestNode,
                ContractTemplateVersionActionRequest.class
        );
        return WebResponse.success(templateService().validate(context(), templateId, action(versionId, request)));
    }

    @PostMapping("/{templateId}/versions/{versionId}/publish")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplateResponse.Version> publish(
            @PathVariable Long templateId,
            @PathVariable Long versionId,
            @RequestBody JsonNode requestNode
    ) {
        ContractTemplateVersionActionRequest request = mapper.read(
                requestNode,
                ContractTemplateVersionActionRequest.class
        );
        return WebResponse.success(ContractTemplateResponse.Version.from(templateService().publish(
                context(), templateId, action(versionId, request)
        )));
    }

    @PostMapping("/{templateId}/versions/{versionId}/restore")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplateResponse.Version> restoreHistoricalVersion(
            @PathVariable Long templateId,
            @PathVariable Long versionId,
            @RequestBody JsonNode requestNode
    ) {
        ContractTemplateVersionActionRequest request = mapper.read(
                requestNode,
                ContractTemplateVersionActionRequest.class
        );
        return WebResponse.success(ContractTemplateResponse.Version.from(templateService().restoreHistoricalVersion(
                context(), templateId, action(versionId, request)
        )));
    }

    @PostMapping("/{templateId}/versions/{versionId}/preview-jobs")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplatePreviewJobResponse.Reference> submitPreviewJob(
            @PathVariable Long templateId,
            @PathVariable Long versionId,
            @RequestBody JsonNode requestNode
    ) {
        ContractTemplatePreviewJobRequest request = mapper.read(
                requestNode,
                ContractTemplatePreviewJobRequest.class
        );
        var reference = previewService().submit(context(), templateId, versionId, new CreateContractTemplatePreviewJobCommand(
                ContractWebMapper.requiredVersion(request.versionNo()),
                ContractWebMapper.requiredId(request.documentTemplateId(), "documentTemplateId"),
                        ContractWebMapper.requiredId(request.documentRevisionId(), "documentRevisionId"),
                ContractWebMapper.requiredId(request.documentMappingId(), "documentMappingId"),
                request.sampleData(),
                request.signFields()
        ));
        return WebResponse.success(new ContractTemplatePreviewJobResponse.Reference(reference.jobId()));
    }

    @GetMapping("/{templateId}/versions/{versionId}/preview-jobs/{jobId}")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractTemplatePreviewJobResponse> getPreviewJob(
            @PathVariable Long templateId,
            @PathVariable Long versionId,
            @PathVariable Long jobId
    ) {
        return WebResponse.success(ContractTemplatePreviewJobResponse.from(
                previewService().get(context(), templateId, versionId, jobId)
        ));
    }

    @GetMapping("/document-options")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<ContractDocumentOptionCatalog> documentOptions() {
        return WebResponse.success(templateService().documentOptions(context()));
    }

    private static ContractTemplateVersionActionCommand action(
            Long versionId,
            ContractTemplateVersionActionRequest request
    ) {
        return new ContractTemplateVersionActionCommand(
                versionId,
                ContractWebMapper.requiredVersion(request.versionNo()),
                request.reason()
        );
    }

    private ContractTemplateApplicationService templateService() {
        return FeatureAvailability.require(
                templateServiceProvider,
                "CONTRACT_TEMPLATE_FEATURE_UNAVAILABLE",
                "contract template feature is not configured"
        );
    }

    private ContractTemplatePreviewApplicationService previewService() {
        return FeatureAvailability.require(
                previewServiceProvider,
                "CONTRACT_TEMPLATE_PREVIEW_FEATURE_UNAVAILABLE",
                "contract template preview feature is not configured"
        );
    }

    private static List<EntityOptionInput> entityOptions(
            List<SaveContractTemplateVersionRequest.EntityOptionRequest> values
    ) {
        return safe(values).stream().map(value -> new EntityOptionInput(
                ContractWebMapper.requiredId(value.signingEntityId(), "signingEntityId"), value.defaultOption()
        )).toList();
    }

    private static List<SignerOptionInput> signerOptions(
            List<SaveContractTemplateVersionRequest.SignerOptionRequest> values
    ) {
        return safe(values).stream().map(value -> new SignerOptionInput(
                ContractWebMapper.requiredId(value.signingAuthorizationId(), "signingAuthorizationId"),
                value.defaultOption()
        )).toList();
    }

    private static List<SealOptionInput> sealOptions(
            List<SaveContractTemplateVersionRequest.SealOptionRequest> values
    ) {
        return safe(values).stream().map(value -> new SealOptionInput(
                ContractWebMapper.requiredId(value.sealProfileId(), "sealProfileId"), value.defaultOption()
        )).toList();
    }

    private static <T> List<T> safe(List<T> values) {
        return values == null ? List.of() : List.copyOf(values);
    }

    private static void requireConfiguration(SaveContractTemplateVersionRequest request) {
        if (request.variableSchema() == null || request.signerSchema() == null
                || request.signFieldSchema() == null || request.sampleData() == null
                || request.signMode() == null || request.signDeadlineDays() == null
                || request.allowRuntimeSelection() == null) {
            throw new IllegalArgumentException("complete contract template version configuration is required");
        }
    }

    private static SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }
}
