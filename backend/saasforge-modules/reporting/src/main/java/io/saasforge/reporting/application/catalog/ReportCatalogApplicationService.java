package io.saasforge.reporting.application.catalog;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.definition.ReportDefinitionApplicationService;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.application.port.ReportBiReadPort;
import io.saasforge.reporting.application.port.ReportCatalogPage;
import io.saasforge.reporting.application.port.ReportDatasetContract;
import io.saasforge.reporting.application.port.ReportDependencyResolutionMode;
import io.saasforge.reporting.application.port.ReportMetricContract;
import io.saasforge.reporting.config.ReportingProperties;
import io.saasforge.reporting.domain.formula.ReportFunction;
import io.saasforge.reporting.domain.formula.ReportFunctionRegistry;
import io.saasforge.reporting.domain.formula.ReportFunctionScope;
import io.saasforge.reporting.domain.formula.ReportFunctionSignature;
import io.saasforge.reporting.domain.formula.ReportValueType;
import io.saasforge.security.SecurityContext;

import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class ReportCatalogApplicationService {

    private final ReportAccessPolicy accessPolicy;
    private final ReportBiReadPort biReadPort;
    private final ReportDefinitionApplicationService definitions;
    private final ReportFunctionRegistry functions;
    private final ReportingProperties properties;

    public ReportCatalogApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportBiReadPort biReadPort,
            ReportFunctionRegistry functions,
            ReportingProperties properties,
            ReportDefinitionApplicationService definitions
    ) {
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.biReadPort = Objects.requireNonNull(biReadPort, "biReadPort");
        this.functions = Objects.requireNonNull(functions, "functions");
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.properties = Objects.requireNonNull(properties, "properties");
    }

    public ReportCatalogPage<ReportDatasetContract> pageDatasets(
            SecurityContext context,
            DatasetCatalogQuery query
    ) {
        accessPolicy.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_READ);
        Objects.requireNonNull(query, "query");
        return biReadPort.pagePublishedDatasets(
                context, normalizedKeyword(query.keyword()), query.offset(), query.limit());
    }

    /** Resolve an existing binding without changing the published catalog's admission rules. */
    public ReportDatasetContract dataset(SecurityContext context, Long datasetVersionId) {
        accessPolicy.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_READ);
        return biReadPort.resolveDatasetForCompilation(
                context, datasetVersionId, ReportDependencyResolutionMode.INSPECT);
    }

    /** Metadata for an existing reference only. New selections still require a current publication. */
    public ReportDatasetContract boundDataset(
            SecurityContext context, Long reportId, Long reportVersionId, Long datasetVersionId
    ) {
        accessPolicy.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_READ);
        ReportVersion version = definitions.version(context, reportId, reportVersionId);
        if (!Objects.equals(context.appId(), version.appId())
                || !Objects.equals(reportId, version.reportDefinitionId())
                || !Objects.equals(reportVersionId, version.id())
                || version.payload().datasets().stream()
                        .noneMatch(binding -> Objects.equals(binding.datasetVersionId(), datasetVersionId))) {
            throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, ReportingErrorCode.NOT_FOUND.externalCode());
        }
        return biReadPort.resolveDatasetForCompilation(
                context, datasetVersionId, ReportDependencyResolutionMode.INSPECT_PINNED);
    }

    public ReportCatalogPage<ReportMetricContract> pageMetrics(
            SecurityContext context,
            MetricCatalogQuery query
    ) {
        accessPolicy.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_READ);
        Objects.requireNonNull(query, "query");
        return biReadPort.pagePublishedMetrics(
                context, query.datasetId(), normalizedKeyword(query.keyword()), query.offset(), query.limit());
    }

    public List<FunctionCatalogEntry> functions(SecurityContext context) {
        accessPolicy.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_READ);
        return functions.functionsByKey().values().stream()
                .sorted(Comparator.comparing(ReportFunction::functionKey))
                .map(ReportCatalogApplicationService::functionEntry)
                .toList();
    }

    public ReportLimitsCatalog limits(SecurityContext context) {
        accessPolicy.requireDefinitionManagement(context, ReportingPermissionCodes.DEFINITION_READ);
        ReportingProperties.Limits limits = properties.getLimits();
        return new ReportLimitsCatalog(
                limits.getMaximumDatasets(), 8,
                limits.getMaximumSheets(), 20,
                limits.getMaximumDagNodes(), 10_000,
                limits.getPreviewRowsPerDataset(), 5_000,
                limits.getMaximumRepeatRows(), 100_000,
                limits.getInlineSnapshotBytes(), 5L * 1024 * 1024,
                limits.getDefinitionBytes(), 1024 * 1024,
                limits.getCompiledPlanBytes(), 5 * 1024 * 1024,
                limits.getParameterBytes(), 64 * 1024,
                limits.getValidationBytes(), 64 * 1024,
                limits.getManifestBytes(), 1024 * 1024,
                limits.getMaximumValidationIssues(), 200,
                limits.getPreviewTimeout(), Duration.ofSeconds(10)
        );
    }

    private static FunctionCatalogEntry functionEntry(ReportFunction function) {
        ReportFunctionSignature signature = function.signature();
        List<FunctionParameterContract> parameters = signature.argumentContracts().stream()
                .map(contract -> new FunctionParameterContract(
                        contract.minimumArguments(),
                        contract.maximumArguments(),
                        contract.positionalArgumentTypes(),
                        contract.variadicArgumentTypes()))
                .toList();
        return new FunctionCatalogEntry(function.functionKey(), function.version(), parameters,
                signature.returnType(), signature.returnInference(), function.allowedScopes(),
                function.deterministic());
    }

    private static String normalizedKeyword(String keyword) {
        return keyword == null || keyword.isBlank() ? null : keyword.strip();
    }

    private static void validatePage(int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("invalid catalog page");
        }
    }

    public record DatasetCatalogQuery(String keyword, int offset, int limit) {
        public DatasetCatalogQuery {
            validatePage(offset, limit);
        }
    }

    public record MetricCatalogQuery(Long datasetId, String keyword, int offset, int limit) {
        public MetricCatalogQuery {
            if (datasetId != null && datasetId <= 0) {
                throw new IllegalArgumentException("datasetId must be positive");
            }
            validatePage(offset, limit);
        }
    }

    public record FunctionCatalogEntry(
            String name,
            String contractVersion,
            List<FunctionParameterContract> parameters,
            ReportValueType returnType,
            ReportFunctionSignature.ReturnInference returnInference,
            Set<ReportFunctionScope> allowedScopes,
            boolean deterministic
    ) {
        public FunctionCatalogEntry {
            parameters = List.copyOf(parameters);
            allowedScopes = Set.copyOf(allowedScopes);
        }
    }

    public record FunctionParameterContract(
            int minimumArguments,
            int maximumArguments,
            List<Set<ReportValueType>> positionalTypes,
            Set<ReportValueType> variadicTypes
    ) {
        public FunctionParameterContract {
            positionalTypes = positionalTypes.stream().map(Set::copyOf).toList();
            variadicTypes = Set.copyOf(variadicTypes);
        }
    }

    public record ReportLimitsCatalog(
            int maximumDatasets,
            int hardMaximumDatasets,
            int maximumSheets,
            int hardMaximumSheets,
            int maximumDagNodes,
            int hardMaximumDagNodes,
            int previewRowsPerDataset,
            int hardPreviewRowsPerDataset,
            int maximumRepeatRows,
            int hardMaximumRepeatRows,
            long inlineSnapshotBytes,
            long hardInlineSnapshotBytes,
            int definitionBytes,
            int hardDefinitionBytes,
            int compiledPlanBytes,
            int hardCompiledPlanBytes,
            int parameterBytes,
            int hardParameterBytes,
            int validationBytes,
            int hardValidationBytes,
            int manifestBytes,
            int hardManifestBytes,
            int maximumValidationIssues,
            int hardMaximumValidationIssues,
            Duration previewTimeout,
            Duration hardPreviewTimeout
    ) {
    }
}
