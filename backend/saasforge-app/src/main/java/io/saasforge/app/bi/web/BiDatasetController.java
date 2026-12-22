package io.saasforge.app.bi.web;

import tools.jackson.databind.JsonNode;
import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.bi.application.common.BiException;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.dataset.BiDatasetApplicationService;
import io.saasforge.bi.application.dataset.PublishedQueryCatalogService;
import io.saasforge.bi.application.dataset.PublishedBiReadService;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.BiScalarType;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/bi")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class BiDatasetController extends BiControllerSupport {

    private final ObjectProvider<BiDatasetApplicationService> datasetService;
    private final ObjectProvider<PublishedQueryCatalogService> queryCatalogService;
    private final ObjectProvider<PublishedBiReadService> publishedDatasetReadService;

    public BiDatasetController(
            ObjectProvider<BiDatasetApplicationService> datasetService,
            ObjectProvider<PublishedQueryCatalogService> queryCatalogService,
            ObjectProvider<PublishedBiReadService> publishedDatasetReadService
    ) {
        this.datasetService = datasetService;
        this.queryCatalogService = queryCatalogService;
        this.publishedDatasetReadService = publishedDatasetReadService;
    }

    @GetMapping("/datasets")
    public WebResponse<PageResult<BiWebMapper.DatasetView>> listDatasets(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) String versionStatus,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_READ);
        PageRequest page = page(pageNo, pageSize);
        BiDatasetApplicationService.DatasetPage result = required(datasetService).page(
                context, keyword, enabled, status(versionStatus), offset(page), page.pageSize());
        return WebResponse.success(PageResult.of(
                result.items().stream().map(BiWebMapper::dataset).toList(),
                result.total(), page));
    }

    @PostMapping("/datasets")
    public WebResponse<BiWebMapper.DatasetVersionView> createDataset(
            @RequestBody CreateDatasetRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_WRITE);
        BiDatasetApplicationService.DatasetCreation created = required(datasetService).create(
                context, request.toCommand());
        return WebResponse.success(BiWebMapper.datasetVersion(created.draft()));
    }

    @GetMapping("/datasets/{datasetId}")
    public WebResponse<BiWebMapper.DatasetView> getDataset(@PathVariable Long datasetId) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_READ);
        return WebResponse.success(BiWebMapper.dataset(required(datasetService).get(
                context, datasetId)));
    }

    @PutMapping("/datasets/{datasetId}")
    public WebResponse<Void> updateDatasetMetadata(
            @PathVariable Long datasetId,
            @RequestBody UpdateMetadataRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_WRITE);
        required(datasetService).updateMetadata(context, new BiDatasetApplicationService
                .UpdateMetadataCommand(datasetId, request.name(), request.description(),
                request.expectedVersionNo()));
        return WebResponse.success(null);
    }

    @PostMapping("/datasets/{datasetId}/enable")
    public WebResponse<Void> enableDataset(
            @PathVariable Long datasetId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_PUBLISH);
        required(datasetService).enable(context, datasetId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PostMapping("/datasets/{datasetId}/disable")
    public WebResponse<Void> disableDataset(
            @PathVariable Long datasetId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_PUBLISH);
        required(datasetService).disable(context, datasetId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PostMapping("/datasets/{datasetId}/drafts")
    public WebResponse<BiWebMapper.DatasetVersionView> createDatasetDraft(
            @PathVariable Long datasetId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_WRITE);
        return WebResponse.success(BiWebMapper.datasetVersion(
                required(datasetService).createDraft(context, datasetId)));
    }

    @GetMapping("/dataset-versions/{versionId}")
    public WebResponse<BiWebMapper.DatasetVersionView> getDatasetVersion(
            @PathVariable Long versionId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_READ);
        return WebResponse.success(BiWebMapper.datasetVersion(
                required(datasetService).getVersion(context, versionId)));
    }

    @PutMapping("/dataset-versions/{versionId}")
    public WebResponse<BiWebMapper.DatasetVersionView> updateDatasetDraft(
            @PathVariable Long versionId,
            @RequestBody UpdateDatasetDraftRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_WRITE);
        BiDatasetVersion updated = required(datasetService).updateDraft(
                context, request.toCommand(versionId));
        return WebResponse.success(BiWebMapper.datasetVersion(updated));
    }

    @PostMapping("/dataset-versions/{versionId}/validate")
    public WebResponse<BiWebMapper.ValidationView> validateDatasetDraft(
            @PathVariable Long versionId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_WRITE);
        return WebResponse.success(BiWebMapper.validation(required(datasetService).validate(
                context, versionId, request.expectedVersionNo())));
    }

    @PostMapping("/dataset-versions/{versionId}/preview")
    public WebResponse<BiDatasetQueryResult> previewDatasetDraft(
            @PathVariable Long versionId,
            @RequestBody PreviewDatasetRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_WRITE);
        return WebResponse.success(required(datasetService).preview(
                context, request.toCommand(versionId)));
    }

    @PostMapping("/published-dataset-versions/{versionId}/preview")
    public WebResponse<BiDatasetQueryResult> previewPublishedDataset(
            @PathVariable Long versionId,
            @RequestBody PreviewDatasetRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_WRITE);
        return WebResponse.success(required(publishedDatasetReadService).loadPinnedDataset(
                context, versionId, request.toCommand(versionId).viewerFilterValues(), true).result());
    }

    @PostMapping("/dataset-versions/{versionId}/publish")
    public WebResponse<BiWebMapper.DatasetVersionView> publishDatasetDraft(
            @PathVariable Long versionId,
            @RequestBody PublishDatasetRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_PUBLISH);
        return WebResponse.success(BiWebMapper.datasetVersion(required(datasetService).publish(
                context, versionId, request.expectedVersionNo(),
                request.expectedDatasetVersionNo())));
    }

    @DeleteMapping("/dataset-versions/{versionId}")
    public WebResponse<Void> discardDatasetDraft(
            @PathVariable Long versionId,
            @RequestParam long expectedVersionNo
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_WRITE);
        required(datasetService).discardDraft(context, versionId, expectedVersionNo);
        return WebResponse.success(null);
    }

    @GetMapping("/published-query-catalog")
    public WebResponse<List<BiWebMapper.PublishedQueryView>> publishedQueryCatalog() {
        SecurityContext context = requireControlPlane(BiPermissionCodes.DATASET_WRITE);
        List<BiPublishedQuery> queries = required(queryCatalogService).list(context);
        return WebResponse.success(queries.stream().map(BiWebMapper::publishedQuery).toList());
    }

    record ExpectedVersionRequest(long expectedVersionNo) implements BiStrictRequest {
    }

    record PublishDatasetRequest(
            long expectedVersionNo,
            long expectedDatasetVersionNo
    ) implements BiStrictRequest {
    }

    record CreateDatasetRequest(
            String code,
            String name,
            String description,
            Long queryVersionId,
            List<DatasetParameterBinding> bindings,
            int maxRows,
            int queryTimeoutSeconds,
            int cacheTtlSeconds
    ) implements BiStrictRequest {
        BiDatasetApplicationService.CreateDatasetCommand toCommand() {
            return new BiDatasetApplicationService.CreateDatasetCommand(
                    code, name, description, queryVersionId, bindings, maxRows,
                    queryTimeoutSeconds, cacheTtlSeconds);
        }
    }

    record UpdateMetadataRequest(
            String name,
            String description,
            long expectedVersionNo
    ) implements BiStrictRequest {
    }

    record UpdateDatasetDraftRequest(
            long expectedVersionNo,
            Long queryVersionId,
            List<DatasetParameterBinding> bindings,
            int maxRows,
            int queryTimeoutSeconds,
            int cacheTtlSeconds
    ) implements BiStrictRequest {
        BiDatasetApplicationService.UpdateDraftCommand toCommand(Long versionId) {
            return new BiDatasetApplicationService.UpdateDraftCommand(
                    versionId, expectedVersionNo, queryVersionId, bindings, maxRows,
                    queryTimeoutSeconds, cacheTtlSeconds);
        }
    }

    record PreviewDatasetRequest(
            Map<String, JsonNode> viewerFilterValues
    ) implements BiStrictRequest {
        BiDatasetApplicationService.PreviewDatasetCommand toCommand(Long versionId) {
            return new BiDatasetApplicationService.PreviewDatasetCommand(
                    versionId, parsePreviewScalars(viewerFilterValues));
        }
    }

    private static Map<String, BiScalar> parsePreviewScalars(
            Map<String, JsonNode> values
    ) {
        if (values == null || values.isEmpty()) {
            return Map.of();
        }
        LinkedHashMap<String, BiScalar> result = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : values.entrySet()) {
            String name = entry.getKey();
            if (name == null || name.isBlank()) {
                throw BiException.invalidRequest("Viewer filter name must not be blank");
            }
            BiScalar scalar = parsePreviewScalar(name, entry.getValue());
            if (scalar != null) {
                result.put(name, scalar);
            }
        }
        return result;
    }

    private static BiScalar parsePreviewScalar(String name, JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            String value = node.asText();
            return value.isBlank() ? null : new BiScalar(BiScalarType.STRING, value);
        }
        if (node.isBoolean()) {
            return new BiScalar(BiScalarType.BOOLEAN, node.booleanValue());
        }
        if (node.isIntegralNumber()) {
            return new BiScalar(BiScalarType.INTEGER, node.longValue());
        }
        if (node.isNumber()) {
            return new BiScalar(BiScalarType.DECIMAL, node.decimalValue());
        }
        if (!node.isObject()) {
            throw BiException.invalidRequest("Viewer filter " + name + " value is invalid");
        }
        JsonNode typeNode = node.get("type");
        if (typeNode == null || !typeNode.isTextual()) {
            throw BiException.invalidRequest("Viewer filter " + name + " type is required");
        }
        JsonNode valueNode = node.get("value");
        if (isBlankScalarValue(valueNode)) {
            return null;
        }
        BiScalarType type = parseScalarType(name, typeNode.asText());
        return new BiScalar(type, parseScalarValue(name, type, valueNode));
    }

    private static boolean isBlankScalarValue(JsonNode node) {
        return node == null || node.isNull() || (node.isTextual() && node.asText().isBlank());
    }

    private static BiScalarType parseScalarType(String name, String value) {
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (normalized.equals("DATETIME")) {
            return BiScalarType.INSTANT;
        }
        try {
            return BiScalarType.valueOf(normalized);
        } catch (IllegalArgumentException exception) {
            throw BiException.invalidRequest("Viewer filter " + name + " type is invalid");
        }
    }

    private static Object parseScalarValue(String name, BiScalarType type, JsonNode node) {
        try {
            return switch (type) {
                case NULL -> {
                    if (!isBlankScalarValue(node)) {
                        throw BiException.invalidRequest(
                                "Viewer filter " + name + " value must be null");
                    }
                    yield null;
                }
                case STRING -> node.asText();
                case BOOLEAN -> parseBooleanValue(name, node);
                case INTEGER -> parseIntegerValue(name, node);
                case DECIMAL -> parseDecimalValue(name, node);
                case DATE -> LocalDate.parse(node.asText().trim());
                case INSTANT -> Instant.parse(node.asText().trim());
            };
        } catch (RuntimeException exception) {
            if (exception instanceof BiException biException) {
                throw biException;
            }
            throw BiException.invalidRequest("Viewer filter " + name + " value is invalid");
        }
    }

    private static Boolean parseBooleanValue(String name, JsonNode node) {
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isTextual()) {
            String normalized = node.asText().trim().toLowerCase(Locale.ROOT);
            if (normalized.equals("true")) {
                return true;
            }
            if (normalized.equals("false")) {
                return false;
            }
        }
        throw BiException.invalidRequest("Viewer filter " + name + " value must be boolean");
    }

    private static Long parseIntegerValue(String name, JsonNode node) {
        try {
            if (node.isIntegralNumber() && node.canConvertToLong()) {
                return node.longValue();
            }
            if (node.isTextual()) {
                return Long.parseLong(node.asText().trim());
            }
        } catch (NumberFormatException exception) {
            throw BiException.invalidRequest("Viewer filter " + name + " value must be integer");
        }
        throw BiException.invalidRequest("Viewer filter " + name + " value must be integer");
    }

    private static BigDecimal parseDecimalValue(String name, JsonNode node) {
        try {
            if (node.isNumber()) {
                return node.decimalValue();
            }
            if (node.isTextual()) {
                return new BigDecimal(node.asText().trim());
            }
        } catch (NumberFormatException exception) {
            throw BiException.invalidRequest("Viewer filter " + name + " value must be decimal");
        }
        throw BiException.invalidRequest("Viewer filter " + name + " value must be decimal");
    }
}
