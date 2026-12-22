package io.saasforge.app.bi.web;

import io.saasforge.app.web.page.PageRequest;
import io.saasforge.app.web.page.PageResult;
import io.saasforge.app.web.response.WebResponse;
import io.saasforge.app.web.security.AllowAuthenticationMethods;
import io.saasforge.app.web.security.RequirePrincipal;
import io.saasforge.bi.application.common.BiPermissionCodes;
import io.saasforge.bi.application.semantic.BiSemanticApplicationService;
import io.saasforge.bi.domain.semantic.DimensionFilterOperator;
import io.saasforge.bi.domain.semantic.DimensionSemanticType;
import io.saasforge.bi.domain.semantic.DimensionValueType;
import io.saasforge.bi.domain.semantic.MetricAggregation;
import io.saasforge.bi.domain.semantic.MetricEmptyValuePolicy;
import io.saasforge.bi.domain.semantic.TemporalSemantics;
import io.saasforge.bi.domain.semantic.TimeGranularity;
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

import java.util.List;

@RestController
@RequestMapping("/api/v1/bi")
@RequirePrincipal(PrincipalType.SYS_USER)
@AllowAuthenticationMethods(AuthenticationMethod.BEARER)
public class BiSemanticController extends BiControllerSupport {

    private final ObjectProvider<BiSemanticApplicationService> semanticService;

    public BiSemanticController(
            ObjectProvider<BiSemanticApplicationService> semanticService
    ) {
        this.semanticService = semanticService;
    }

    @GetMapping("/dimensions")
    public WebResponse<PageResult<BiWebMapper.DimensionView>> listDimensions(
            @RequestParam(required = false) Long datasetId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) String versionStatus,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_READ);
        PageRequest page = page(pageNo, pageSize);
        BiSemanticApplicationService.DimensionPage result = required(semanticService)
                .pageDimensions(context, datasetId, keyword, enabled, status(versionStatus),
                        offset(page), page.pageSize());
        return WebResponse.success(PageResult.of(
                result.items().stream().map(BiWebMapper::dimension).toList(),
                result.total(), page));
    }

    @PostMapping("/dimensions")
    public WebResponse<BiWebMapper.DimensionVersionView> createDimension(
            @RequestBody CreateDimensionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        return WebResponse.success(BiWebMapper.dimensionVersion(required(semanticService)
                .createDimension(context, request.toCommand()).draft()));
    }

    @GetMapping("/dimensions/{dimensionId}")
    public WebResponse<BiWebMapper.DimensionView> getDimension(@PathVariable Long dimensionId) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_READ);
        return WebResponse.success(BiWebMapper.dimension(
                required(semanticService).getDimension(context, dimensionId)));
    }

    @PutMapping("/dimensions/{dimensionId}")
    public WebResponse<Void> updateDimensionMetadata(
            @PathVariable Long dimensionId,
            @RequestBody UpdateMetadataRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        required(semanticService).updateDimensionMetadata(
                context, request.toCommand(dimensionId));
        return WebResponse.success(null);
    }

    @PostMapping("/dimensions/{dimensionId}/enable")
    public WebResponse<Void> enableDimension(
            @PathVariable Long dimensionId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_PUBLISH);
        required(semanticService).enableDimension(
                context, dimensionId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PostMapping("/dimensions/{dimensionId}/disable")
    public WebResponse<Void> disableDimension(
            @PathVariable Long dimensionId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_PUBLISH);
        required(semanticService).disableDimension(
                context, dimensionId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PostMapping("/dimensions/{dimensionId}/drafts")
    public WebResponse<BiWebMapper.DimensionVersionView> createDimensionDraft(
            @PathVariable Long dimensionId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        return WebResponse.success(BiWebMapper.dimensionVersion(
                required(semanticService).createDimensionDraft(context, dimensionId)));
    }

    @GetMapping("/dimension-versions/{versionId}")
    public WebResponse<BiWebMapper.DimensionVersionView> getDimensionVersion(
            @PathVariable Long versionId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_READ);
        return WebResponse.success(BiWebMapper.dimensionVersion(
                required(semanticService).getDimensionVersion(context, versionId)));
    }

    @PutMapping("/dimension-versions/{versionId}")
    public WebResponse<BiWebMapper.DimensionVersionView> updateDimensionDraft(
            @PathVariable Long versionId,
            @RequestBody UpdateDimensionDraftRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        return WebResponse.success(BiWebMapper.dimensionVersion(required(semanticService)
                .updateDimensionDraft(context, request.toCommand(versionId))));
    }

    @PostMapping("/dimension-versions/{versionId}/validate")
    public WebResponse<BiWebMapper.ValidationView> validateDimension(
            @PathVariable Long versionId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        return WebResponse.success(BiWebMapper.validation(required(semanticService).validateDimension(
                context, versionId, request.expectedVersionNo())));
    }

    @PostMapping("/dimension-versions/{versionId}/publish")
    public WebResponse<BiWebMapper.DimensionVersionView> publishDimension(
            @PathVariable Long versionId,
            @RequestBody PublishDimensionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_PUBLISH);
        return WebResponse.success(BiWebMapper.dimensionVersion(required(semanticService)
                .publishDimension(context, versionId, request.expectedVersionNo(),
                        request.expectedDimensionVersionNo())));
    }

    @DeleteMapping("/dimension-versions/{versionId}")
    public WebResponse<Void> discardDimensionDraft(
            @PathVariable Long versionId,
            @RequestParam long expectedVersionNo
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        required(semanticService).discardDimensionDraft(context, versionId, expectedVersionNo);
        return WebResponse.success(null);
    }

    @GetMapping("/metrics")
    public WebResponse<PageResult<BiWebMapper.MetricView>> listMetrics(
            @RequestParam(required = false) Long datasetId,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) String versionStatus,
            @RequestParam(required = false) Integer pageNo,
            @RequestParam(required = false) Integer pageSize
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_READ);
        PageRequest page = page(pageNo, pageSize);
        BiSemanticApplicationService.MetricPage result = required(semanticService)
                .pageMetrics(context, datasetId, keyword, enabled, status(versionStatus),
                        offset(page), page.pageSize());
        return WebResponse.success(PageResult.of(
                result.items().stream().map(BiWebMapper::metric).toList(),
                result.total(), page));
    }

    @PostMapping("/metrics")
    public WebResponse<BiWebMapper.MetricVersionView> createMetric(
            @RequestBody CreateMetricRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        return WebResponse.success(BiWebMapper.metricVersion(required(semanticService)
                .createMetric(context, request.toCommand()).draft()));
    }

    @GetMapping("/metrics/{metricId}")
    public WebResponse<BiWebMapper.MetricView> getMetric(@PathVariable Long metricId) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_READ);
        return WebResponse.success(BiWebMapper.metric(
                required(semanticService).getMetric(context, metricId)));
    }

    @PutMapping("/metrics/{metricId}")
    public WebResponse<Void> updateMetricMetadata(
            @PathVariable Long metricId,
            @RequestBody UpdateMetadataRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        required(semanticService).updateMetricMetadata(context, request.toCommand(metricId));
        return WebResponse.success(null);
    }

    @PostMapping("/metrics/{metricId}/enable")
    public WebResponse<Void> enableMetric(
            @PathVariable Long metricId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_PUBLISH);
        required(semanticService).enableMetric(context, metricId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PostMapping("/metrics/{metricId}/disable")
    public WebResponse<Void> disableMetric(
            @PathVariable Long metricId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_PUBLISH);
        required(semanticService).disableMetric(context, metricId, request.expectedVersionNo());
        return WebResponse.success(null);
    }

    @PostMapping("/metrics/{metricId}/drafts")
    public WebResponse<BiWebMapper.MetricVersionView> createMetricDraft(
            @PathVariable Long metricId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        return WebResponse.success(BiWebMapper.metricVersion(
                required(semanticService).createMetricDraft(context, metricId)));
    }

    @GetMapping("/metric-versions/{versionId}")
    public WebResponse<BiWebMapper.MetricVersionView> getMetricVersion(
            @PathVariable Long versionId
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_READ);
        return WebResponse.success(BiWebMapper.metricVersion(
                required(semanticService).getMetricVersion(context, versionId)));
    }

    @PutMapping("/metric-versions/{versionId}")
    public WebResponse<BiWebMapper.MetricVersionView> updateMetricDraft(
            @PathVariable Long versionId,
            @RequestBody UpdateMetricDraftRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        return WebResponse.success(BiWebMapper.metricVersion(required(semanticService)
                .updateMetricDraft(context, request.toCommand(versionId))));
    }

    @PostMapping("/metric-versions/{versionId}/validate")
    public WebResponse<BiWebMapper.ValidationView> validateMetric(
            @PathVariable Long versionId,
            @RequestBody ExpectedVersionRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        return WebResponse.success(BiWebMapper.validation(required(semanticService).validateMetric(
                context, versionId, request.expectedVersionNo())));
    }

    @PostMapping("/metric-versions/{versionId}/publish")
    public WebResponse<BiWebMapper.MetricVersionView> publishMetric(
            @PathVariable Long versionId,
            @RequestBody PublishMetricRequest request
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_PUBLISH);
        return WebResponse.success(BiWebMapper.metricVersion(required(semanticService)
                .publishMetric(context, versionId, request.expectedVersionNo(),
                        request.expectedMetricVersionNo())));
    }

    @DeleteMapping("/metric-versions/{versionId}")
    public WebResponse<Void> discardMetricDraft(
            @PathVariable Long versionId,
            @RequestParam long expectedVersionNo
    ) {
        SecurityContext context = requireControlPlane(BiPermissionCodes.SEMANTIC_WRITE);
        required(semanticService).discardMetricDraft(context, versionId, expectedVersionNo);
        return WebResponse.success(null);
    }

    record ExpectedVersionRequest(long expectedVersionNo) implements BiStrictRequest {
    }

    record PublishDimensionRequest(
            long expectedVersionNo,
            long expectedDimensionVersionNo
    ) implements BiStrictRequest {
    }

    record PublishMetricRequest(
            long expectedVersionNo,
            long expectedMetricVersionNo
    ) implements BiStrictRequest {
    }

    record UpdateMetadataRequest(
            String name,
            String description,
            long expectedVersionNo
    ) implements BiStrictRequest {
        BiSemanticApplicationService.UpdateMetadataCommand toCommand(Long resourceId) {
            return new BiSemanticApplicationService.UpdateMetadataCommand(
                    resourceId, name, description, expectedVersionNo);
        }
    }

    record CreateDimensionRequest(
            String code,
            String name,
            String description,
            Long datasetId,
            String sourceColumn,
            DimensionValueType valueType,
            DimensionSemanticType semanticType,
            List<TimeGranularity> timeGranularities,
            String analysisTimeZone,
            TemporalSemantics temporalSemantics,
            List<DimensionFilterOperator> allowedFilterOperators,
            String nullLabel,
            String displayFormat,
            String defaultSort
    ) implements BiStrictRequest {
        BiSemanticApplicationService.CreateDimensionCommand toCommand() {
            return new BiSemanticApplicationService.CreateDimensionCommand(
                    code, name, description, datasetId, sourceColumn, valueType,
                    semanticType, timeGranularities, analysisTimeZone, temporalSemantics,
                    allowedFilterOperators, nullLabel, displayFormat, defaultSort);
        }
    }

    record UpdateDimensionDraftRequest(
            long expectedVersionNo,
            String sourceColumn,
            DimensionValueType valueType,
            DimensionSemanticType semanticType,
            List<TimeGranularity> timeGranularities,
            String analysisTimeZone,
            TemporalSemantics temporalSemantics,
            List<DimensionFilterOperator> allowedFilterOperators,
            String nullLabel,
            String displayFormat,
            String defaultSort
    ) implements BiStrictRequest {
        BiSemanticApplicationService.UpdateDimensionDraftCommand toCommand(Long versionId) {
            return new BiSemanticApplicationService.UpdateDimensionDraftCommand(
                    versionId, expectedVersionNo, sourceColumn, valueType, semanticType,
                    timeGranularities, analysisTimeZone, temporalSemantics,
                    allowedFilterOperators, nullLabel, displayFormat, defaultSort);
        }
    }

    record CreateMetricRequest(
            String code,
            String name,
            String description,
            Long datasetId,
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            String displayFormat,
            String currencyOrUnit,
            MetricEmptyValuePolicy emptyValuePolicy
    ) implements BiStrictRequest {
        BiSemanticApplicationService.CreateMetricCommand toCommand() {
            return new BiSemanticApplicationService.CreateMetricCommand(
                    code, name, description, datasetId, sourceColumn, aggregation,
                    resultType, displayFormat, currencyOrUnit, emptyValuePolicy);
        }
    }

    record UpdateMetricDraftRequest(
            long expectedVersionNo,
            String sourceColumn,
            MetricAggregation aggregation,
            DimensionValueType resultType,
            String displayFormat,
            String currencyOrUnit,
            MetricEmptyValuePolicy emptyValuePolicy
    ) implements BiStrictRequest {
        BiSemanticApplicationService.UpdateMetricDraftCommand toCommand(Long versionId) {
            return new BiSemanticApplicationService.UpdateMetricDraftCommand(
                    versionId, expectedVersionNo, sourceColumn, aggregation, resultType,
                    displayFormat, currencyOrUnit, emptyValuePolicy);
        }
    }
}
