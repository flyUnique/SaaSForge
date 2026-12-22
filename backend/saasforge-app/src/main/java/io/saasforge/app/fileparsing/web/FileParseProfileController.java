package io.saasforge.app.fileparsing.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.fileparsing.application.profile.FileParseProfileDetailView;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileSummaryView;
import io.saasforge.fileparsing.application.profile.FileParseProfileValidationResult;
import io.saasforge.fileparsing.application.profile.FileParseProfileVersionView;
import io.saasforge.fileparsing.core.profile.FileParseProfile;
import io.saasforge.fileparsing.core.business.FileParseSummaryColumn;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/file-parsing/profiles")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class FileParseProfileController {

    private static final String RESOURCE_CODE = "file-parsing:profile";

    private final ObjectProvider<FileParseProfileManagementApplicationService> serviceProvider;
    private final ObjectProvider<io.saasforge.fileparsing.application.toolflow.query.FileParseFlowAuthoringService> authoring;

    public FileParseProfileController(
            ObjectProvider<FileParseProfileManagementApplicationService> serviceProvider,
            ObjectProvider<io.saasforge.fileparsing.application.toolflow.query.FileParseFlowAuthoringService> authoring
    ) {
        this.serviceProvider = Objects.requireNonNull(serviceProvider, "serviceProvider must not be null");
        this.authoring = Objects.requireNonNull(authoring);
    }

    public record ToolFlowPreviewRequest(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition flow) {
        public ToolFlowPreviewRequest { Objects.requireNonNull(flow); }
        @com.fasterxml.jackson.annotation.JsonCreator(mode = com.fasterxml.jackson.annotation.JsonCreator.Mode.DELEGATING)
        public static ToolFlowPreviewRequest parse(JsonNode value) {
            if (value == null || !value.isObject() || value.size() != 1 || !value.has("flow"))
                throw new IllegalArgumentException("Flow preview accepts only its logical flow");
            return new ToolFlowPreviewRequest(io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition.parse(value.path("flow")));
        }
    }

    @PostMapping("/{profileCode}/draft/tool-flows/{stageCode}/preview")
    @RequirePermission(permissionCode = "file-parsing:profile:write", resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<io.saasforge.fileparsing.application.toolflow.query.FileParseFlowAuthoringService.AuthoringPreview> previewFlow(
            @PathVariable String profileCode, @PathVariable io.saasforge.fileparsing.core.stage.FileParseStageCode stageCode,
            @RequestBody ToolFlowPreviewRequest request) {
        var service = authoring.getIfAvailable();
        if (service == null) throw new io.saasforge.error.ApplicationException(io.saasforge.error.ErrorType.CONFLICT,
                "FILE_PARSE_FLOW_PREVIEW_UNAVAILABLE", "FILE_PARSE_FLOW_PREVIEW_UNAVAILABLE");
        return WebResponse.success(service.preview(SecurityContextHolder.requireContext(), profileCode, stageCode, request.flow()));
    }

    @GetMapping
    @RequirePermission(
            permissionCode = "file-parsing:profile:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<List<FileParseProfileSummaryResponse>> list() {
        SecurityContext context = SecurityContextHolder.requireContext();
        return WebResponse.success(service().list(context).stream()
                .map(FileParseProfileSummaryResponse::from)
                .toList());
    }

    @GetMapping("/{profileCode}")
    @RequirePermission(
            permissionCode = "file-parsing:profile:read",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseProfileDetailResponse> get(@PathVariable String profileCode) {
        return WebResponse.success(FileParseProfileDetailResponse.from(
                service().get(SecurityContextHolder.requireContext(), profileCode)
        ));
    }

    @PostMapping
    @RequirePermission(
            permissionCode = "file-parsing:profile:write",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseProfileDetailResponse> create(@RequestBody CreateProfileRequest request) {
        return WebResponse.success(FileParseProfileDetailResponse.from(
                service().create(SecurityContextHolder.requireContext(), request.toCommand())
        ));
    }

    @PostMapping("/{profileCode}/draft")
    @RequirePermission(
            permissionCode = "file-parsing:profile:write",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseProfileDetailResponse> createDraft(@PathVariable String profileCode) {
        return WebResponse.success(FileParseProfileDetailResponse.from(
                service().createDraft(SecurityContextHolder.requireContext(), profileCode)
        ));
    }

    @PutMapping("/{profileCode}/draft")
    @RequirePermission(
            permissionCode = "file-parsing:profile:write",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseProfileVersionResponse> saveDraft(
            @PathVariable String profileCode,
            @RequestBody SaveDraftRequest request
    ) {
        return WebResponse.success(FileParseProfileVersionResponse.from(
                service().saveDraft(SecurityContextHolder.requireContext(), request.toCommand(profileCode))
        ));
    }

    @PostMapping("/{profileCode}/draft/validate")
    @RequirePermission(
            permissionCode = "file-parsing:profile:write",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseProfileValidationResult> validateDraft(@PathVariable String profileCode) {
        return WebResponse.success(service().validateDraft(SecurityContextHolder.requireContext(), profileCode));
    }

    @PostMapping("/{profileCode}/draft/publish")
    @RequirePermission(
            permissionCode = "file-parsing:profile:publish",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseProfileDetailResponse> publishDraft(
            @PathVariable String profileCode,
            @RequestBody VersionActionRequest request
    ) {
        return WebResponse.success(FileParseProfileDetailResponse.from(
                service().publishDraft(
                        SecurityContextHolder.requireContext(),
                        new FileParseProfileManagementApplicationService.PublishDraftCommand(
                                profileCode,
                                request.expectedVersionNo()
                        )
                )
        ));
    }

    @PostMapping("/{profileCode}/enable")
    @RequirePermission(
            permissionCode = "file-parsing:profile:disable",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseProfileDetailResponse> enable(
            @PathVariable String profileCode,
            @RequestBody VersionActionRequest request
    ) {
        return WebResponse.success(FileParseProfileDetailResponse.from(
                service().enable(SecurityContextHolder.requireContext(), profileCode, request.expectedVersionNo())
        ));
    }

    @PostMapping("/{profileCode}/disable")
    @RequirePermission(
            permissionCode = "file-parsing:profile:disable",
            resourceCode = RESOURCE_CODE,
            scope = DataScopeType.ALL
    )
    public WebResponse<FileParseProfileDetailResponse> disable(
            @PathVariable String profileCode,
            @RequestBody VersionActionRequest request
    ) {
        return WebResponse.success(FileParseProfileDetailResponse.from(
                service().disable(SecurityContextHolder.requireContext(), profileCode, request.expectedVersionNo())
        ));
    }

    private FileParseProfileManagementApplicationService service() {
        return serviceProvider.getObject();
    }

    private record CreateProfileRequest(
            String profileCode,
            String displayName,
            String businessHandlerCode,
            FileParseProfileDefinition.InputPolicy inputPolicy,
            List<FileParseProfileDefinition.StageDefinition> stageConfig,
            JsonNode outputSchema,
            FileParseProfileDefinition.QualityPolicy qualityPolicy,
            FileParseProfileDefinition.ReviewPolicy reviewPolicy,
            FileParseProfileDefinition.RetentionPolicy retentionPolicy
    ) {

        private FileParseProfileManagementApplicationService.CreateProfileCommand toCommand() {
            return new FileParseProfileManagementApplicationService.CreateProfileCommand(
                    requireText(profileCode, "profileCode"),
                    requireText(displayName, "displayName"),
                    requireText(businessHandlerCode, "businessHandlerCode"),
                    inputPolicy,
                    stageConfig,
                    outputSchema,
                    qualityPolicy,
                    reviewPolicy,
                    retentionPolicy
            );
        }
    }

    private record SaveDraftRequest(
            String businessHandlerCode,
            FileParseProfileDefinition.InputPolicy inputPolicy,
            List<FileParseProfileDefinition.StageDefinition> stageConfig,
            JsonNode outputSchema,
            FileParseProfileDefinition.QualityPolicy qualityPolicy,
            FileParseProfileDefinition.ReviewPolicy reviewPolicy,
            FileParseProfileDefinition.RetentionPolicy retentionPolicy,
            Long expectedVersionNo
    ) {

        private FileParseProfileManagementApplicationService.SaveDraftCommand toCommand(String profileCode) {
            return new FileParseProfileManagementApplicationService.SaveDraftCommand(
                    requireText(profileCode, "profileCode"),
                    requireText(businessHandlerCode, "businessHandlerCode"),
                    inputPolicy,
                    stageConfig,
                    outputSchema,
                    qualityPolicy,
                    reviewPolicy,
                    retentionPolicy,
                    requireNonNegative(expectedVersionNo, "expectedVersionNo")
            );
        }
    }

    private record VersionActionRequest(Long expectedVersionNo) {

        private VersionActionRequest {
            expectedVersionNo = requireNonNegative(expectedVersionNo, "expectedVersionNo");
        }
    }

    private record FileParseProfileSummaryResponse(
            Long profileId,
            String profileCode,
            String displayName,
            String businessHandlerCode,
            Long currentVersionId,
            FileParseProfile.Status status,
            long rowVersionNo,
            List<FileParseSummaryColumn> summaryColumns
    ) {

        private static FileParseProfileSummaryResponse from(FileParseProfileSummaryView view) {
            return new FileParseProfileSummaryResponse(
                    view.profileId(),
                    view.profileCode(),
                    view.displayName(),
                    view.businessHandlerCode(),
                    view.currentVersionId(),
                    view.status(),
                    view.rowVersionNo(),
                    view.summaryColumns()
            );
        }
    }

    private record FileParseProfileDetailResponse(
            Long profileId,
            String profileCode,
            String displayName,
            String businessHandlerCode,
            Long currentVersionId,
            FileParseProfile.Status status,
            long rowVersionNo,
            FileParseProfileVersionResponse currentVersion,
            FileParseProfileVersionResponse draftVersion,
            List<FileParseProfileVersionResponse> versions
    ) {

        private static FileParseProfileDetailResponse from(FileParseProfileDetailView view) {
            return new FileParseProfileDetailResponse(
                    view.profileId(),
                    view.profileCode(),
                    view.displayName(),
                    view.businessHandlerCode(),
                    view.currentVersionId(),
                    view.status(),
                    view.rowVersionNo(),
                    view.currentVersion().map(FileParseProfileVersionResponse::from).orElse(null),
                    view.draftVersion().map(FileParseProfileVersionResponse::from).orElse(null),
                    view.versions().stream().map(FileParseProfileVersionResponse::from).toList()
            );
        }
    }

    private record FileParseProfileVersionResponse(
            Long profileVersionId,
            Long profileId,
            String profileCode,
            int versionNo,
            String businessHandlerCode,
            FileParseProfileVersion.Status status,
            FileParseProfileDefinition.InputPolicy inputPolicy,
            List<FileParseProfileDefinition.StageDefinition> stageConfig,
            JsonNode outputSchema,
            FileParseProfileDefinition.QualityPolicy qualityPolicy,
            FileParseProfileDefinition.ReviewPolicy reviewPolicy,
            FileParseProfileDefinition.RetentionPolicy retentionPolicy,
            String contentHash,
            long rowVersionNo
    ) {

        private static FileParseProfileVersionResponse from(FileParseProfileVersionView view) {
            return new FileParseProfileVersionResponse(
                    view.profileVersionId(),
                    view.profileId(),
                    view.profileCode(),
                    view.versionNo(),
                    view.businessHandlerCode(),
                    view.status(),
                    view.inputPolicy(),
                    view.stageConfig(),
                    view.outputSchema(),
                    view.qualityPolicy(),
                    view.reviewPolicy(),
                    view.retentionPolicy(),
                    view.contentHash(),
                    view.rowVersionNo()
            );
        }
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(fieldName + " must not be blank or untrimmed");
        }
        return value;
    }

    private static long requireNonNegative(Long value, String fieldName) {
        if (value == null || value < 0) {
            throw new IllegalArgumentException(fieldName + " must be a non-negative integer");
        }
        return value;
    }
}
