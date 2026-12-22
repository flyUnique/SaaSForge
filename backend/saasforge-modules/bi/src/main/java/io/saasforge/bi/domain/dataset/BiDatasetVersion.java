package io.saasforge.bi.domain.dataset;

import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.version.BiContentDigest;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.bi.application.port.BiPublishedQuery;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public record BiDatasetVersion(
        Long versionId,
        Long appId,
        Long datasetId,
        int revisionNo,
        BiVersionStatus status,
        Long exchangeQueryId,
        Long exchangeQueryVersionId,
        String exchangeQueryDigest,
        Long exchangeDataSourceId,
        Long exchangeDataSourceVersionId,
        String exchangeDataSourceDigest,
        String parameterSchemaSnapshot,
        String outputSchemaSnapshot,
        List<DatasetParameterBinding> parameterBindings,
        String dataScopeResourceCode,
        BiDataScopeEnforcement dataScopeEnforcement,
        String querySecurityScopeContractDigest,
        int maxRows,
        int queryTimeoutSeconds,
        int cacheTtlSeconds,
        String contentDigest,
        BiValidationResult validation,
        BiVersionAudit audit,
        long versionNo
) {

    public BiDatasetVersion {
        BiContractSupport.requirePositive(versionId, "versionId");
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requirePositive(datasetId, "datasetId");
        BiContractSupport.requirePositive(revisionNo, "revisionNo");
        Objects.requireNonNull(status, "status");
        BiContractSupport.requirePositive(exchangeQueryId, "exchangeQueryId");
        BiContractSupport.requirePositive(exchangeQueryVersionId, "exchangeQueryVersionId");
        BiContractSupport.requireDigest(exchangeQueryDigest, "exchangeQueryDigest");
        BiContractSupport.requirePositive(exchangeDataSourceId, "exchangeDataSourceId");
        BiContractSupport.requirePositive(exchangeDataSourceVersionId, "exchangeDataSourceVersionId");
        BiContractSupport.requireDigest(exchangeDataSourceDigest, "exchangeDataSourceDigest");
        BiContractSupport.requireText(parameterSchemaSnapshot, "parameterSchemaSnapshot");
        BiContractSupport.requireText(outputSchemaSnapshot, "outputSchemaSnapshot");
        parameterBindings = canonicalBindings(parameterBindings);
        BiContractSupport.requireText(dataScopeResourceCode, "dataScopeResourceCode");
        Objects.requireNonNull(dataScopeEnforcement, "dataScopeEnforcement");
        BiContractSupport.requireDigest(
                querySecurityScopeContractDigest, "querySecurityScopeContractDigest");
        BiContractSupport.requirePositive(maxRows, "maxRows");
        BiContractSupport.requirePositive(queryTimeoutSeconds, "queryTimeoutSeconds");
        if (cacheTtlSeconds < 60 || cacheTtlSeconds > 300) {
            throw new IllegalArgumentException("cacheTtlSeconds must be between 60 and 300");
        }
        BiContractSupport.requireDigest(contentDigest, "contentDigest");
        BiContractSupport.requireValidation(contentDigest, validation, status);
        Objects.requireNonNull(audit, "audit").validateFor(status, validation);
        BiContractSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static BiDatasetVersion draft(
            Long versionId,
            Long appId,
            Long datasetId,
            int revisionNo,
            BiPublishedQuery query,
            List<DatasetParameterBinding> parameterBindings,
            int maxRows,
            int queryTimeoutSeconds,
            int cacheTtlSeconds,
            Long actorId,
            Instant now
    ) {
        Objects.requireNonNull(query, "query");
        List<DatasetParameterBinding> bindings = canonicalBindings(parameterBindings);
        requireWithinQueryLimits(query, maxRows, queryTimeoutSeconds);
        String contentDigest = contentDigest(
                query.queryId(), query.queryVersionId(), query.queryVersionDigest(),
                query.dataSourceId(), query.dataSourceVersionId(),
                query.dataSourceVersionDigest(), query.parameterSchemaSnapshot(),
                query.outputSchemaSnapshot(), bindings, query.dataScopeResourceCode(),
                query.dataScopeEnforcement(), query.securityScopeContractDigest(),
                maxRows, queryTimeoutSeconds, cacheTtlSeconds);
        return new BiDatasetVersion(
                versionId, appId, datasetId, revisionNo, BiVersionStatus.DRAFT,
                query.queryId(), query.queryVersionId(), query.queryVersionDigest(),
                query.dataSourceId(), query.dataSourceVersionId(),
                query.dataSourceVersionDigest(), query.parameterSchemaSnapshot(),
                query.outputSchemaSnapshot(), bindings, query.dataScopeResourceCode(),
                query.dataScopeEnforcement(), query.securityScopeContractDigest(),
                maxRows, queryTimeoutSeconds, cacheTtlSeconds, contentDigest, null,
                BiVersionAudit.created(actorId, now), 0L);
    }

    public BiDatasetVersion seal(BiValidationResult result, Long actorId, Instant now) {
        requireDraft();
        BiContractSupport.requirePositive(actorId, "actorId");
        requireMonotonicUpdate(now);
        Objects.requireNonNull(result, "result");
        if (!result.valid() || !contentDigest.equals(result.validatedDigest())) {
            throw new IllegalStateException("Dataset installation requires successful validation");
        }
        if (result.validatedAt().isBefore(audit.createdAt()) || now.isBefore(result.validatedAt())) {
            throw new IllegalArgumentException("Dataset validation chronology is invalid");
        }
        if (!audit.createdBy().equals(actorId)) {
            throw new IllegalArgumentException("installation actor differs from creator");
        }
        return new BiDatasetVersion(
                versionId, appId, datasetId, revisionNo, BiVersionStatus.SEALED,
                exchangeQueryId, exchangeQueryVersionId, exchangeQueryDigest,
                exchangeDataSourceId, exchangeDataSourceVersionId, exchangeDataSourceDigest,
                parameterSchemaSnapshot, outputSchemaSnapshot, parameterBindings,
                dataScopeResourceCode, dataScopeEnforcement, querySecurityScopeContractDigest,
                maxRows, queryTimeoutSeconds, cacheTtlSeconds, contentDigest, result,
                audit.maintainedBy(actorId, now), versionNo);
    }

    public BiDatasetVersion cloneDraft(
            Long newVersionId,
            int newRevisionNo,
            Long actorId,
            Instant now
    ) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only current PUBLISHED Dataset can be cloned");
        }
        return new BiDatasetVersion(
                newVersionId, appId, datasetId, newRevisionNo, BiVersionStatus.DRAFT,
                exchangeQueryId, exchangeQueryVersionId, exchangeQueryDigest,
                exchangeDataSourceId, exchangeDataSourceVersionId, exchangeDataSourceDigest,
                parameterSchemaSnapshot, outputSchemaSnapshot, parameterBindings,
                dataScopeResourceCode, dataScopeEnforcement,
                querySecurityScopeContractDigest, maxRows, queryTimeoutSeconds,
                cacheTtlSeconds, contentDigest, null,
                BiVersionAudit.created(actorId, now), 0L);
    }

    public BiDatasetVersion edit(
            BiPublishedQuery query,
            List<DatasetParameterBinding> bindings,
            int newMaxRows,
            int newQueryTimeoutSeconds,
            int newCacheTtlSeconds,
            Long actorId,
            Instant now
    ) {
        requireDraft();
        Objects.requireNonNull(actorId, "actorId");
        requireMonotonicUpdate(now);
        BiDatasetVersion edited = draft(
                versionId, appId, datasetId, revisionNo, query, bindings,
                newMaxRows, newQueryTimeoutSeconds, newCacheTtlSeconds,
                audit.createdBy(), audit.createdAt());
        return new BiDatasetVersion(
                edited.versionId, edited.appId, edited.datasetId, edited.revisionNo,
                edited.status, edited.exchangeQueryId, edited.exchangeQueryVersionId,
                edited.exchangeQueryDigest, edited.exchangeDataSourceId,
                edited.exchangeDataSourceVersionId, edited.exchangeDataSourceDigest,
                edited.parameterSchemaSnapshot, edited.outputSchemaSnapshot,
                edited.parameterBindings, edited.dataScopeResourceCode,
                edited.dataScopeEnforcement, edited.querySecurityScopeContractDigest,
                edited.maxRows, edited.queryTimeoutSeconds, edited.cacheTtlSeconds,
                edited.contentDigest, null,
                audit.maintainedBy(actorId, now),
                versionNo + 1);
    }

    public BiDatasetVersion withValidation(BiValidationResult result, Long actorId, Instant updatedAt) {
        requireDraft();
        Objects.requireNonNull(result, "result");
        requireMonotonicUpdate(updatedAt);
        if (updatedAt.isBefore(result.validatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede validatedAt");
        }
        if (!contentDigest.equals(result.validatedDigest())) {
            throw new IllegalArgumentException("validatedDigest must match contentDigest");
        }
        return new BiDatasetVersion(
                versionId, appId, datasetId, revisionNo, status, exchangeQueryId,
                exchangeQueryVersionId, exchangeQueryDigest, exchangeDataSourceId,
                exchangeDataSourceVersionId, exchangeDataSourceDigest,
                parameterSchemaSnapshot, outputSchemaSnapshot, parameterBindings,
                dataScopeResourceCode, dataScopeEnforcement,
                querySecurityScopeContractDigest, maxRows, queryTimeoutSeconds,
                cacheTtlSeconds, contentDigest, result,
                audit.maintainedBy(actorId, updatedAt),
                versionNo + 1);
    }

    public BiDatasetVersion publish(Long actorId, Instant now) {
        requireDraft();
        requireMonotonicUpdate(now);
        if (validation == null || !validation.valid()
                || !contentDigest.equals(validation.validatedDigest())) {
            throw new IllegalStateException("Dataset publication requires successful validation");
        }
        return new BiDatasetVersion(
                versionId, appId, datasetId, revisionNo, BiVersionStatus.PUBLISHED,
                exchangeQueryId, exchangeQueryVersionId, exchangeQueryDigest,
                exchangeDataSourceId, exchangeDataSourceVersionId, exchangeDataSourceDigest,
                parameterSchemaSnapshot, outputSchemaSnapshot, parameterBindings,
                dataScopeResourceCode, dataScopeEnforcement,
                querySecurityScopeContractDigest, maxRows, queryTimeoutSeconds,
                cacheTtlSeconds, contentDigest, validation,
                audit.publishedBy(actorId, now),
                versionNo);
    }

    public BiDatasetVersion archive(Long actorId, Instant now) {
        if (status != BiVersionStatus.PUBLISHED) {
            throw new IllegalStateException("only PUBLISHED Dataset can be archived");
        }
        requireMonotonicUpdate(now);
        return new BiDatasetVersion(
                versionId, appId, datasetId, revisionNo, BiVersionStatus.ARCHIVED,
                exchangeQueryId, exchangeQueryVersionId, exchangeQueryDigest,
                exchangeDataSourceId, exchangeDataSourceVersionId, exchangeDataSourceDigest,
                parameterSchemaSnapshot, outputSchemaSnapshot, parameterBindings,
                dataScopeResourceCode, dataScopeEnforcement,
                querySecurityScopeContractDigest, maxRows, queryTimeoutSeconds,
                cacheTtlSeconds, contentDigest, validation,
                audit.maintainedBy(actorId, now), versionNo + 1);
    }

    public BiDatasetVersion restorePublished(Long actorId, Instant now) {
        if (status != BiVersionStatus.ARCHIVED) throw new IllegalStateException("only archived Dataset can be restored");
        requireMonotonicUpdate(now);
        return new BiDatasetVersion(versionId, appId, datasetId, revisionNo, BiVersionStatus.PUBLISHED,
                exchangeQueryId, exchangeQueryVersionId, exchangeQueryDigest, exchangeDataSourceId,
                exchangeDataSourceVersionId, exchangeDataSourceDigest, parameterSchemaSnapshot,
                outputSchemaSnapshot, parameterBindings, dataScopeResourceCode, dataScopeEnforcement,
                querySecurityScopeContractDigest, maxRows, queryTimeoutSeconds, cacheTtlSeconds, contentDigest,
                validation, audit.maintainedBy(actorId, now), versionNo + 1);
    }

    public BiDatasetVersion withdraw(Long actorId, Instant now) {
        if (status != BiVersionStatus.ARCHIVED) throw new IllegalStateException("only archived Dataset can be withdrawn");
        requireMonotonicUpdate(now);
        return new BiDatasetVersion(versionId, appId, datasetId, revisionNo, BiVersionStatus.WITHDRAWN,
                exchangeQueryId, exchangeQueryVersionId, exchangeQueryDigest, exchangeDataSourceId,
                exchangeDataSourceVersionId, exchangeDataSourceDigest, parameterSchemaSnapshot,
                outputSchemaSnapshot, parameterBindings, dataScopeResourceCode, dataScopeEnforcement,
                querySecurityScopeContractDigest, maxRows, queryTimeoutSeconds, cacheTtlSeconds, contentDigest,
                validation, audit.maintainedBy(actorId, now), versionNo + 1);
    }

    public String recalculateContentDigest() {
        return contentDigest(
                exchangeQueryId, exchangeQueryVersionId, exchangeQueryDigest,
                exchangeDataSourceId, exchangeDataSourceVersionId, exchangeDataSourceDigest,
                parameterSchemaSnapshot, outputSchemaSnapshot, parameterBindings,
                dataScopeResourceCode, dataScopeEnforcement,
                querySecurityScopeContractDigest, maxRows, queryTimeoutSeconds,
                cacheTtlSeconds);
    }

    public boolean snapshotsMatch(BiPublishedQuery query) {
        return query != null
                && exchangeQueryId.equals(query.queryId())
                && exchangeQueryVersionId.equals(query.queryVersionId())
                && exchangeQueryDigest.equals(query.queryVersionDigest())
                && exchangeDataSourceId.equals(query.dataSourceId())
                && exchangeDataSourceVersionId.equals(query.dataSourceVersionId())
                && exchangeDataSourceDigest.equals(query.dataSourceVersionDigest())
                && parameterSchemaSnapshot.equals(query.parameterSchemaSnapshot())
                && outputSchemaSnapshot.equals(query.outputSchemaSnapshot())
                && dataScopeResourceCode.equals(query.dataScopeResourceCode())
                && dataScopeEnforcement == query.dataScopeEnforcement()
                && querySecurityScopeContractDigest.equals(query.securityScopeContractDigest())
                && maxRows <= query.maxRows()
                && queryTimeoutSeconds <= query.queryTimeoutSeconds();
    }

    private static String contentDigest(
            Long exchangeQueryId,
            Long exchangeQueryVersionId,
            String exchangeQueryDigest,
            Long exchangeDataSourceId,
            Long exchangeDataSourceVersionId,
            String exchangeDataSourceDigest,
            String parameterSchemaSnapshot,
            String outputSchemaSnapshot,
            List<DatasetParameterBinding> parameterBindings,
            String dataScopeResourceCode,
            BiDataScopeEnforcement dataScopeEnforcement,
            String querySecurityScopeContractDigest,
            int maxRows,
            int queryTimeoutSeconds,
            int cacheTtlSeconds
    ) {
        if (cacheTtlSeconds < 60 || cacheTtlSeconds > 300) {
            throw new IllegalArgumentException("cacheTtlSeconds must be between 60 and 300");
        }
        return BiContentDigest.sha256(
                "bi-dataset-definition-v1",
                exchangeQueryId, exchangeQueryVersionId, exchangeQueryDigest,
                exchangeDataSourceId, exchangeDataSourceVersionId, exchangeDataSourceDigest,
                parameterSchemaSnapshot, outputSchemaSnapshot,
                canonicalBindings(parameterBindings), dataScopeResourceCode,
                dataScopeEnforcement, querySecurityScopeContractDigest,
                maxRows, queryTimeoutSeconds, cacheTtlSeconds);
    }

    private static List<DatasetParameterBinding> canonicalBindings(
            List<DatasetParameterBinding> bindings
    ) {
        List<DatasetParameterBinding> canonical = Objects.requireNonNull(
                bindings, "parameterBindings").stream()
                .map(binding -> Objects.requireNonNull(binding, "parameter binding"))
                .sorted(Comparator.comparing(DatasetParameterBinding::parameterName))
                .toList();
        Set<String> names = new HashSet<>();
        for (DatasetParameterBinding binding : canonical) {
            if (!names.add(binding.parameterName())) {
                throw new IllegalArgumentException(
                        "duplicate parameterName: " + binding.parameterName());
            }
        }
        return List.copyOf(canonical);
    }

    private static void requireWithinQueryLimits(
            BiPublishedQuery query,
            int maxRows,
            int queryTimeoutSeconds
    ) {
        BiContractSupport.requirePositive(maxRows, "maxRows");
        BiContractSupport.requirePositive(queryTimeoutSeconds, "queryTimeoutSeconds");
        if (maxRows > query.maxRows()) {
            throw new IllegalArgumentException("maxRows exceeds governed Query limit");
        }
        if (queryTimeoutSeconds > query.queryTimeoutSeconds()) {
            throw new IllegalArgumentException(
                    "queryTimeoutSeconds exceeds governed Query limit");
        }
    }

    private void requireDraft() {
        if (status != BiVersionStatus.DRAFT) {
            throw new IllegalStateException("Dataset version must be DRAFT");
        }
    }

    private void requireMonotonicUpdate(Instant now) {
        Objects.requireNonNull(now, "updatedAt");
        if (now.isBefore(audit.updatedAt())) {
            throw new IllegalArgumentException("updatedAt must not precede prior updatedAt");
        }
    }
}
