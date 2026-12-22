package io.saasforge.app.ai.web;

import io.saasforge.ai.application.AiUseCaseManagementApplicationService;
import io.saasforge.ai.application.AiUseCaseManagementViews;
import io.saasforge.ai.core.AiExecutionMode;
import io.saasforge.ai.core.AiPromptTemplate;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/ai/use-cases")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class AiUseCaseController {

    private static final String RESOURCE_CODE = "ai:use-case";

    private final ObjectProvider<AiUseCaseManagementApplicationService> serviceProvider;

    public AiUseCaseController(ObjectProvider<AiUseCaseManagementApplicationService> serviceProvider) {
        this.serviceProvider = Objects.requireNonNull(serviceProvider, "serviceProvider must not be null");
    }

    @GetMapping
    @RequirePermission(permissionCode = "ai:use-case:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<UseCaseSummaryResponse>> list() {
        return WebResponse.success(service().list(SecurityContextHolder.requireContext()).stream()
                .map(UseCaseSummaryResponse::from)
                .toList());
    }

    @PostMapping
    @RequirePermission(permissionCode = "ai:use-case:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> create(@RequestBody CreateUseCaseRequest request) {
        return WebResponse.success(UseCaseDetailResponse.from(
                service().create(SecurityContextHolder.requireContext(), request.toCommand())));
    }

    private record CreateUseCaseRequest(
            io.saasforge.metadata.MetadataScope ownerScope,
            String useCaseCode,
            AiExecutionMode executionMode,
            boolean allowRawInput,
            String requiredSensitivePermission,
            String modelProfileCode,
            String systemPromptTemplate,
            String userPromptTemplate,
            String variableSchemaJson,
            String outputJsonSchema,
            BigDecimal temperature,
            Integer maxOutputTokens
    ) {
        private AiUseCaseManagementApplicationService.CreateUseCaseCommand toCommand() {
            if (maxOutputTokens == null) throw new IllegalArgumentException("maxOutputTokens is required");
            return new AiUseCaseManagementApplicationService.CreateUseCaseCommand(ownerScope, useCaseCode, executionMode,
                    allowRawInput, requiredSensitivePermission, modelProfileCode, systemPromptTemplate, userPromptTemplate,
                    variableSchemaJson, outputJsonSchema, temperature, maxOutputTokens);
        }
    }

    @GetMapping("/{useCaseCode}")
    @RequirePermission(permissionCode = "ai:use-case:read", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> get(@PathVariable String useCaseCode) {
        return WebResponse.success(UseCaseDetailResponse.from(
                service().get(SecurityContextHolder.requireContext(), useCaseCode)
        ));
    }

    @PostMapping("/{useCaseCode}/tenant-override")
    @RequirePermission(permissionCode = "ai:use-case:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> createTenantOverride(@PathVariable String useCaseCode) {
        return WebResponse.success(UseCaseDetailResponse.from(
                service().createTenantOverride(SecurityContextHolder.requireContext(), useCaseCode)
        ));
    }

    @PutMapping("/{useCaseCode}/model-profile")
    @RequirePermission(permissionCode = "ai:use-case:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> updateModelProfile(
            @PathVariable String useCaseCode, @RequestBody ModelProfileRequest request
    ) {
        return WebResponse.success(UseCaseDetailResponse.from(service().updateModelProfile(
                SecurityContextHolder.requireContext(), useCaseCode,
                request.modelProfileCode(), request.expectedUseCaseVersionNo())));
    }

    private record ModelProfileRequest(String modelProfileCode, Long expectedUseCaseVersionNo) {
        private ModelProfileRequest {
            if (modelProfileCode == null || modelProfileCode.isBlank()) {
                throw new IllegalArgumentException("modelProfileCode must not be blank");
            }
            modelProfileCode = modelProfileCode.trim();
            if (expectedUseCaseVersionNo == null || expectedUseCaseVersionNo < 0) {
                throw new IllegalArgumentException("expectedUseCaseVersionNo is required and must not be negative");
            }
        }
    }

    @PostMapping("/{useCaseCode}/draft")
    @RequirePermission(permissionCode = "ai:use-case:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> createDraft(@PathVariable String useCaseCode) {
        return WebResponse.success(UseCaseDetailResponse.from(
                service().createDraft(SecurityContextHolder.requireContext(), useCaseCode)
        ));
    }

    @PutMapping("/{useCaseCode}/draft")
    @RequirePermission(permissionCode = "ai:use-case:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> saveDraft(
            @PathVariable String useCaseCode,
            @RequestBody SaveDraftRequest request
    ) {
        return WebResponse.success(UseCaseDetailResponse.from(
                service().saveDraft(SecurityContextHolder.requireContext(), request.toCommand(useCaseCode))
        ));
    }

    @PostMapping("/{useCaseCode}/templates/{templateVersion}/activate")
    @RequirePermission(permissionCode = "ai:use-case:publish", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> activate(
            @PathVariable String useCaseCode,
            @PathVariable int templateVersion,
            @RequestBody ActivateRequest request
    ) {
        return WebResponse.success(UseCaseDetailResponse.from(
                service().activate(
                        SecurityContextHolder.requireContext(),
                        useCaseCode,
                        templateVersion,
                        request.expectedUseCaseVersionNo(),
                        request.expectedTemplateVersionNo()
                )
        ));
    }

    @PostMapping("/{useCaseCode}/shared-draft")
    @RequirePermission(permissionCode = "ai:use-case:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> createSharedDraft(@PathVariable String useCaseCode) {
        return WebResponse.success(UseCaseDetailResponse.from(service().createDraft(
                SecurityContextHolder.requireContext(), io.saasforge.metadata.MetadataScope.APP, useCaseCode)));
    }

    @PutMapping("/{useCaseCode}/shared-draft")
    @RequirePermission(permissionCode = "ai:use-case:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> saveSharedDraft(@PathVariable String useCaseCode,
            @RequestBody SaveDraftRequest request) {
        return WebResponse.success(UseCaseDetailResponse.from(service().saveDraft(
                SecurityContextHolder.requireContext(), io.saasforge.metadata.MetadataScope.APP,
                request.toCommand(useCaseCode))));
    }

    @PostMapping("/{useCaseCode}/shared-templates/{templateVersion}/activate")
    @RequirePermission(permissionCode = "ai:use-case:publish", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> activateShared(@PathVariable String useCaseCode,
            @PathVariable int templateVersion, @RequestBody ActivateRequest request) {
        return WebResponse.success(UseCaseDetailResponse.from(service().activate(
                SecurityContextHolder.requireContext(), io.saasforge.metadata.MetadataScope.APP,
                useCaseCode, templateVersion, request.expectedUseCaseVersionNo(), request.expectedTemplateVersionNo())));
    }

    @PostMapping("/{useCaseCode}/enable")
    @RequirePermission(permissionCode = "ai:use-case:disable", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> enable(
            @PathVariable String useCaseCode,
            @RequestBody VersionActionRequest request
    ) {
        return WebResponse.success(UseCaseDetailResponse.from(
                service().setEnabled(
                        SecurityContextHolder.requireContext(),
                        useCaseCode,
                        true,
                        request.expectedUseCaseVersionNo()
                )
        ));
    }

    @PostMapping("/{useCaseCode}/disable")
    @RequirePermission(permissionCode = "ai:use-case:disable", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<UseCaseDetailResponse> disable(
            @PathVariable String useCaseCode,
            @RequestBody VersionActionRequest request
    ) {
        return WebResponse.success(UseCaseDetailResponse.from(
                service().setEnabled(
                        SecurityContextHolder.requireContext(),
                        useCaseCode,
                        false,
                        request.expectedUseCaseVersionNo()
                )
        ));
    }

    @DeleteMapping("/{useCaseCode}/tenant-override")
    @RequirePermission(permissionCode = "ai:use-case:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<Void> deleteTenantOverride(
            @PathVariable String useCaseCode,
            @RequestBody VersionActionRequest request
    ) {
        service().deleteTenantOverride(
                SecurityContextHolder.requireContext(),
                useCaseCode,
                request.expectedUseCaseVersionNo()
        );
        return WebResponse.success(null);
    }

    private AiUseCaseManagementApplicationService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "AI_FEATURE_UNAVAILABLE",
                "AI feature is not configured"
        );
    }

    private record VersionActionRequest(Long expectedUseCaseVersionNo) {

        private VersionActionRequest {
            expectedUseCaseVersionNo = requireNonNegative(expectedUseCaseVersionNo, "expectedUseCaseVersionNo");
        }
    }

    private record ActivateRequest(Long expectedUseCaseVersionNo, Long expectedTemplateVersionNo) {

        private ActivateRequest {
            expectedUseCaseVersionNo = requireNonNegative(expectedUseCaseVersionNo, "expectedUseCaseVersionNo");
            expectedTemplateVersionNo = requireNonNegative(expectedTemplateVersionNo, "expectedTemplateVersionNo");
        }
    }

    private record SaveDraftRequest(
            AiExecutionMode executionMode,
            boolean allowRawInput,
            String requiredSensitivePermission,
            String modelProfileCode,
            String systemPromptTemplate,
            String userPromptTemplate,
            String variableSchemaJson,
            String outputJsonSchema,
            BigDecimal temperature,
            Integer maxOutputTokens,
            Long expectedUseCaseVersionNo,
            Long expectedTemplateVersionNo
    ) {

        private AiUseCaseManagementApplicationService.SaveDraftCommand toCommand(String useCaseCode) {
            if (maxOutputTokens == null || maxOutputTokens < 1) {
                throw new IllegalArgumentException("maxOutputTokens must be at least 1");
            }
            return new AiUseCaseManagementApplicationService.SaveDraftCommand(useCaseCode,
                executionMode,
                allowRawInput,
                requiredSensitivePermission,
                modelProfileCode,
                systemPromptTemplate,
                userPromptTemplate,
                variableSchemaJson,
                outputJsonSchema,
                temperature,
                maxOutputTokens,
                requireNonNegative(expectedUseCaseVersionNo, "expectedUseCaseVersionNo"),
                requireNonNegative(expectedTemplateVersionNo, "expectedTemplateVersionNo"));
        }
    }

    private record UseCaseSummaryResponse(
            String useCaseCode,
            AiExecutionMode executionMode,
            String modelProfileCode,
            int activeTemplateVersion,
            boolean enabled,
            AiUseCaseManagementViews.Scope scope,
            boolean hasTenantOverride
    ) {

        private static UseCaseSummaryResponse from(AiUseCaseManagementViews.UseCaseSummary view) {
            return new UseCaseSummaryResponse(
                    view.useCaseCode(),
                    view.executionMode(),
                    view.modelProfileCode(),
                    view.activeTemplateVersion(),
                    view.enabled(),
                    view.scope(),
                    view.hasTenantOverride()
            );
        }
    }

    private record UseCaseDetailResponse(
            String useCaseCode,
            UseCaseSnapshotResponse sharedUseCase,
            UseCaseSnapshotResponse tenantUseCase,
            List<TemplateSnapshotResponse> sharedTemplates,
            List<TemplateSnapshotResponse> tenantTemplates
    ) {

        private static UseCaseDetailResponse from(AiUseCaseManagementViews.UseCaseDetail view) {
            return new UseCaseDetailResponse(
                    view.useCaseCode(),
                    view.sharedUseCase() == null ? null : UseCaseSnapshotResponse.from(view.sharedUseCase()),
                    view.tenantUseCase() == null ? null : UseCaseSnapshotResponse.from(view.tenantUseCase()),
                    view.sharedTemplates().stream().map(TemplateSnapshotResponse::from).toList(),
                    view.tenantTemplates().stream().map(TemplateSnapshotResponse::from).toList()
            );
        }
    }

    private record UseCaseSnapshotResponse(
            String useCaseCode,
            AiExecutionMode executionMode,
            boolean allowRawInput,
            String requiredSensitivePermission,
            String modelProfileCode,
            int activeTemplateVersion,
            boolean enabled,
            Long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {

        private static UseCaseSnapshotResponse from(AiUseCaseManagementViews.UseCaseSnapshot view) {
            return new UseCaseSnapshotResponse(view.useCaseCode(),
                view.executionMode(),
                view.allowRawInput(),
                view.requiredSensitivePermission(),
                view.modelProfileCode(),
                view.activeTemplateVersion(),
                view.enabled(),
                view.versionNo(),
                view.createdAt(),
                view.updatedAt());
        }
    }

    private record TemplateSnapshotResponse(
            int templateVersion,
            String systemPromptTemplate,
            String userPromptTemplate,
            String variableSchemaJson,
            String outputJsonSchema,
            BigDecimal temperature,
            int maxOutputTokens,
            AiPromptTemplate.Status status,
            Long versionNo,
            Instant createdAt,
            Instant updatedAt
    ) {

        private static TemplateSnapshotResponse from(AiUseCaseManagementViews.TemplateSnapshot view) {
            return new TemplateSnapshotResponse(
                    view.templateVersion(),
                    view.systemPromptTemplate(),
                    view.userPromptTemplate(),
                    view.variableSchemaJson(),
                    view.outputJsonSchema(),
                    view.temperature(),
                    view.maxOutputTokens(),
                    view.status(),
                    view.versionNo(),
                    view.createdAt(),
                    view.updatedAt()
            );
        }
    }

    private static long requireNonNegative(Long value, String fieldName) {
        if (value == null || value < 0) {
            throw new IllegalArgumentException(fieldName + " must be a non-negative integer");
        }
        return value;
    }
}
