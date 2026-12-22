package io.saasforge.bi.application.port;

import io.saasforge.bi.application.dashboard.BiDatasetPlan;
import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public record BiQueryCacheKey(Long queryVersionId, String digest, int ttlSeconds) {

    public BiQueryCacheKey {
        BiContractSupport.requirePositive(queryVersionId, "queryVersionId");
        BiContractSupport.requireDigest(digest, "digest");
        if (ttlSeconds < 60 || ttlSeconds > 300) {
            throw new IllegalArgumentException("ttlSeconds must be between 60 and 300");
        }
    }

    public static BiQueryCacheKey of(
            SecurityContext context,
            BiDatasetPlan plan,
            BiDatasetExecutionStamp stamp
    ) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(stamp, "stamp");
        BiDatasetVersionView dataset = BiDatasetVersionView.of(plan);
        return new BiQueryCacheKey(
                dataset.exchangeQueryVersionId(),
                BiContentDigest.sha256(
                        "bi-query-cache-key-v1",
                        context.appId(),
                        context.tenantId(),
                        context.actor().actorType(),
                        context.actor().actorId(),
                        canonicalDataScopes(
                                context.dataScopes(), dataset.dataScopeResourceCode()),
                        dataset.versionId(),
                        dataset.contentDigest(),
                        dataset.exchangeQueryId(),
                        dataset.exchangeQueryVersionId(),
                        dataset.exchangeQueryDigest(),
                        dataset.exchangeDataSourceId(),
                        dataset.exchangeDataSourceVersionId(),
                        dataset.exchangeDataSourceDigest(),
                        dataset.outputSchemaSnapshot(),
                        canonicalParameters(plan.parameters()),
                        plan.maximumRows(),
                        dataset.queryTimeoutSeconds(),
                        plan.bindingId(),
                        plan.installedDigest(),
                        plan.validationOnly(),
                        stamp.digest()
                ),
                dataset.cacheTtlSeconds());
    }

    private static Map<String, Object> canonicalParameters(Map<String, BiScalar> parameters) {
        LinkedHashMap<String, Object> canonical = new LinkedHashMap<>();
        parameters.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> canonical.put(entry.getKey(), canonicalScalar(entry.getValue())));
        return canonical;
    }

    private static Map<String, Object> canonicalScalar(BiScalar scalar) {
        Objects.requireNonNull(scalar, "scalar");
        LinkedHashMap<String, Object> canonical = new LinkedHashMap<>();
        canonical.put("type", scalar.type().name());
        canonical.put("value", switch (scalar.type()) {
            case NULL -> null;
            case DECIMAL -> canonicalDecimal((BigDecimal) scalar.value());
            default -> scalar.value();
        });
        return canonical;
    }

    private static String canonicalDecimal(BigDecimal value) {
        BigDecimal normalized = value.signum() == 0 ? BigDecimal.ZERO : value.stripTrailingZeros();
        return normalized.toString();
    }

    private static List<Map<String, Object>> canonicalDataScopes(
            List<SecurityDataScope> dataScopes,
            String resourceCode
    ) {
        List<SecurityDataScope> relevant = dataScopes.stream()
                .filter(scope -> resourceCode.equals(scope.resourceCode()))
                .toList();
        if (relevant.stream().anyMatch(scope -> scope.scopeType() == DataScopeType.ALL)) {
            relevant = List.of(new SecurityDataScope(resourceCode, DataScopeType.ALL, null));
        }
        return relevant.stream()
                .sorted(Comparator
                        .comparing(SecurityDataScope::resourceCode)
                        .thenComparing(scope -> scope.scopeType().name())
                        .thenComparing(scope -> scope.bindingId() == null
                                ? "" : scope.bindingId()))
                .distinct()
                .<Map<String, Object>>map(scope -> {
                    LinkedHashMap<String, Object> value = new LinkedHashMap<>();
                    value.put("resourceCode", scope.resourceCode());
                    value.put("scopeType", scope.scopeType().name());
                    value.put("bindingId", scope.bindingId());
                    return value;
                })
                .toList();
    }

    private record BiDatasetVersionView(
            Long versionId,
            String contentDigest,
            Long exchangeQueryId,
            Long exchangeQueryVersionId,
            String exchangeQueryDigest,
            Long exchangeDataSourceId,
            Long exchangeDataSourceVersionId,
            String exchangeDataSourceDigest,
            String outputSchemaSnapshot,
            String dataScopeResourceCode,
            int queryTimeoutSeconds,
            int cacheTtlSeconds
    ) {

        private static BiDatasetVersionView of(BiDatasetPlan plan) {
            return new BiDatasetVersionView(
                    plan.datasetVersion().versionId(),
                    plan.datasetVersion().contentDigest(),
                    plan.datasetVersion().exchangeQueryId(),
                    plan.datasetVersion().exchangeQueryVersionId(),
                    plan.datasetVersion().exchangeQueryDigest(),
                    plan.datasetVersion().exchangeDataSourceId(),
                    plan.datasetVersion().exchangeDataSourceVersionId(),
                    plan.datasetVersion().exchangeDataSourceDigest(),
                    plan.datasetVersion().outputSchemaSnapshot(),
                    plan.datasetVersion().dataScopeResourceCode(),
                    plan.datasetVersion().queryTimeoutSeconds(),
                    plan.datasetVersion().cacheTtlSeconds());
        }
    }
}
