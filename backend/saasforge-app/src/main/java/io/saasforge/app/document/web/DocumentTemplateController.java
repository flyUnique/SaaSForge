package io.saasforge.app.document.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.web.feature.FeatureAvailability;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePermission;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.app.web.support.SensitiveReferenceFields;
import io.saasforge.document.application.DocumentTemplateManagementApplicationService;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateMapping;
import io.saasforge.document.domain.DocumentTemplateMappingDefinition;
import io.saasforge.document.domain.DocumentTemplateMappingStatus;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityContextHolder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/document/templates")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class DocumentTemplateController {

    private static final String RESOURCE_CODE = "document:template";
    private static final String READ_PERMISSION = "document:template:read";
    private static final String MANAGE_PERMISSION = "document:template:manage";
    private static final String DELETE_PERMISSION = "document:template:delete";

    private final ObjectProvider<DocumentTemplateManagementApplicationService> serviceProvider;
    private final ObjectMapper objectMapper;

    public DocumentTemplateController(
            ObjectProvider<DocumentTemplateManagementApplicationService> serviceProvider,
            ObjectMapper objectMapper
    ) {
        this.serviceProvider = Objects.requireNonNull(serviceProvider, "serviceProvider must not be null");
        this.objectMapper = objectMapper.rebuild().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    }

    @GetMapping
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<List<DocumentTemplateResponse>> list() {
        return WebResponse.success(service().list(context()).stream()
                .map(DocumentTemplateResponse::from)
                .toList());
    }

    @GetMapping("/{templateId}")
    @RequirePermission(permissionCode = READ_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DocumentTemplateResponse> get(@PathVariable Long templateId) {
        return WebResponse.success(DocumentTemplateResponse.from(service().get(context(), templateId)));
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DocumentTemplateResponse> create(
            @RequestPart("metadata") JsonNode requestNode,
            @RequestPart("file") MultipartFile file
    ) {
        SaveDocumentTemplateRequest request = read(requestNode, SaveDocumentTemplateRequest.class);
        return WebResponse.success(DocumentTemplateResponse.from(service().create(
                context(),
                request.toCommand(false),
                upload(file)
        )));
    }

    @PutMapping("/{templateId}")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DocumentTemplateResponse> update(
            @PathVariable Long templateId,
            @RequestBody JsonNode requestNode
    ) {
        SaveDocumentTemplateRequest request = read(requestNode, SaveDocumentTemplateRequest.class);
        return WebResponse.success(DocumentTemplateResponse.from(service().update(
                context(),
                templateId,
                request.toCommand(true)
        )));
    }

    @PostMapping(value = "/{templateId}/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DocumentTemplateResponse> replaceFile(
            @PathVariable Long templateId,
            @RequestParam String versionNo,
            @RequestPart("file") MultipartFile file
    ) {
        return WebResponse.success(DocumentTemplateResponse.from(service().replaceFile(
                context(),
                templateId,
                requiredVersion(versionNo),
                upload(file)
        )));
    }

    @PostMapping("/{templateId}/retire")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DocumentTemplateResponse> retire(
            @PathVariable Long templateId,
            @RequestBody JsonNode requestNode
    ) {
        VersionActionRequest request = read(requestNode, VersionActionRequest.class);
        return WebResponse.success(DocumentTemplateResponse.from(service().retire(
                context(),
                templateId,
                requiredVersion(request.versionNo())
        )));
    }

    @DeleteMapping("/{templateId}")
    @RequirePermission(permissionCode = DELETE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<Void> delete(
            @PathVariable Long templateId,
            @RequestBody JsonNode requestNode
    ) {
        VersionActionRequest request = read(requestNode, VersionActionRequest.class);
        service().delete(context(), templateId, requiredVersion(request.versionNo()), request.reason());
        return WebResponse.success(null);
    }

    @PostMapping("/{templateId}/mappings")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DocumentTemplateResponse> createMapping(
            @PathVariable Long templateId,
            @RequestBody JsonNode requestNode
    ) {
        SaveDocumentTemplateMappingRequest request = read(requestNode, SaveDocumentTemplateMappingRequest.class);
        return WebResponse.success(DocumentTemplateResponse.from(service().createMapping(
                context(),
                templateId,
                request.toCommand(false)
        )));
    }

    @PutMapping("/{templateId}/mappings/{mappingId}")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<DocumentTemplateResponse> updateMapping(
            @PathVariable Long templateId,
            @PathVariable Long mappingId,
            @RequestBody JsonNode requestNode
    ) {
        SaveDocumentTemplateMappingRequest request = read(requestNode, SaveDocumentTemplateMappingRequest.class);
        return WebResponse.success(DocumentTemplateResponse.from(service().updateMapping(
                context(),
                templateId,
                mappingId,
                request.toCommand(true)
        )));
    }

    @DeleteMapping("/{templateId}/mappings/{mappingId}")
    @RequirePermission(permissionCode = MANAGE_PERMISSION, resourceCode = RESOURCE_CODE, scope = DataScopeType.ALL)
    public WebResponse<Void> deleteMapping(
            @PathVariable Long templateId,
            @PathVariable Long mappingId,
            @RequestBody JsonNode requestNode
    ) {
        VersionActionRequest request = read(requestNode, VersionActionRequest.class);
        service().deleteMapping(context(), templateId, mappingId, requiredVersion(request.versionNo()));
        return WebResponse.success(null);
    }

    private DocumentTemplateManagementApplicationService service() {
        return FeatureAvailability.require(
                serviceProvider,
                "DOCUMENT_TEMPLATE_MANAGEMENT_UNAVAILABLE",
                "document template management is not configured"
        );
    }

    private SecurityContext context() {
        return SecurityContextHolder.requireContext();
    }

    private <T> T read(JsonNode node, Class<T> type) {
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("document template request must be a JSON object");
        }
        rejectForbiddenFields(node);
        try {
            return objectMapper.treeToValue(node, type);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("invalid document template request", ex);
        }
    }

    private DocumentTemplateManagementApplicationService.TemplateFileUpload upload(MultipartFile file) {
        try {
            return new DocumentTemplateManagementApplicationService.TemplateFileUpload(
                    filename(file),
                    file.getContentType(),
                    file.getSize(),
                    file.getInputStream()
            );
        } catch (IOException exception) {
            throw new FileStorageException("failed to read document template file stream", exception);
        }
    }

    private static String filename(MultipartFile file) {
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            return file.getName();
        }
        return filename;
    }

    private static long requiredVersion(String value) {
        if (value == null || value.isBlank() || !value.matches("\\d+")) {
            throw new IllegalArgumentException("versionNo must be a non-negative string");
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("versionNo must be a non-negative string", exception);
        }
    }

    private static void rejectForbiddenFields(JsonNode node) {
        if (node.isObject()) {
            node.properties().iterator().forEachRemaining(entry -> {
                if (SensitiveReferenceFields.isProtectedRequestField(entry.getKey())) {
                    throw new IllegalArgumentException("field " + entry.getKey() + " is not allowed");
                }
                rejectForbiddenFields(entry.getValue());
            });
            return;
        }
        if (node.isArray()) {
            node.iterator().forEachRemaining(DocumentTemplateController::rejectForbiddenFields);
        }
    }

    public record SaveDocumentTemplateRequest(
            String versionNo,
            String templateCode,
            String templateVersion,
            String templateName,
            DocumentTemplateType templateType,
            DocumentTemplateStatus status,
            Map<String, Object> configPayload
    ) {
        private DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand toCommand(boolean update) {
            Long parsedVersion = update ? requiredVersion(versionNo) : null;
            if (!update && versionNo != null) {
                throw new IllegalArgumentException("versionNo is not allowed when creating a document template");
            }
            return new DocumentTemplateManagementApplicationService.SaveDocumentTemplateCommand(
                    parsedVersion,
                    templateCode,
                    templateVersion,
                    templateName,
                    templateType,
                    status,
                    configPayload
            );
        }
    }

    public record SaveDocumentTemplateMappingRequest(
            String versionNo,
            String mappingCode,
            String mappingName,
            DocumentTemplateMappingStatus status,
            DocumentTemplateMappingDefinition definition
    ) {
        private DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand toCommand(
                boolean update
        ) {
            Long parsedVersion = update ? requiredVersion(versionNo) : null;
            if (!update && versionNo != null) {
                throw new IllegalArgumentException("versionNo is not allowed when creating a document template mapping");
            }
            return new DocumentTemplateManagementApplicationService.SaveDocumentTemplateMappingCommand(
                    parsedVersion,
                    mappingCode,
                    mappingName,
                    status,
                    definition
            );
        }
    }

    public record VersionActionRequest(String versionNo, String reason) {
    }

    public record DocumentTemplateResponse(
            Long id,
            Long appId,
            String templateCode,
            String templateVersion,
            String templateName,
            DocumentTemplateType templateType,
            String sourceType,
            String contentType,
            String checksumSha256,
            DocumentTemplateStatus status,
            Map<String, Object> configPayload,
            long versionNo,
            DocumentTemplateManagementApplicationService.DocumentTemplateFile currentFile,
            List<DocumentTemplateMappingSummary> mappings,
            Long draftRevisionId,
            Long publishedRevisionId
    ) {
        static DocumentTemplateResponse from(
                DocumentTemplateManagementApplicationService.DocumentTemplateDetail detail
        ) {
            DocumentTemplate template = detail.template();
            return new DocumentTemplateResponse(
                    template.id(),
                    template.appId(),
                    template.templateCode(),
                    template.templateVersion(),
                    template.templateName(),
                    template.templateType(),
                    template.source().type().name(),
                    template.contentType(),
                    template.checksumSha256(),
                    template.status(),
                    template.configPayload(),
                    template.versionNo(),
                    detail.currentFile(),
                    detail.mappings().stream().map(DocumentTemplateMappingSummary::from).toList(),
                    detail.publication() == null ? null : detail.publication().draftRevisionId(),
                    detail.publication() == null ? null : detail.publication().publishedRevisionId()
            );
        }
    }

    public record DocumentTemplateMappingSummary(
            Long id,
            Long appId,
            Long templateId,
            String mappingCode,
            String mappingName,
            DocumentTemplateMappingStatus status,
            DocumentTemplateMappingDefinition definition,
            long versionNo
    ) {
        static DocumentTemplateMappingSummary from(DocumentTemplateMapping mapping) {
            return new DocumentTemplateMappingSummary(
                    mapping.id(),
                    mapping.appId(),
                    mapping.templateId(),
                    mapping.mappingCode(),
                    mapping.mappingName(),
                    mapping.status(),
                    mapping.definition(),
                    mapping.versionNo()
            );
        }
    }
}
