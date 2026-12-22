package io.saasforge.bi.application.release;

import io.saasforge.bi.application.dataset.BiDatasetSchemaContract;
import io.saasforge.bi.application.dataset.BiDatasetValidator;
import io.saasforge.bi.application.semantic.BiSemanticValidator;
import io.saasforge.bi.application.common.BiDependencySelection;
import io.saasforge.bi.domain.version.BiValidationIssue;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiSemanticRepository;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.semantic.BiMetric;
import io.saasforge.bi.domain.semantic.BiMetricVersion;
import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;

public final class BiMetadataReleaseService {

    private final BiDatasetRepository datasets;
    private final BiSemanticRepository semantics;
    private final BiDatasetQueryPort queries;
    private final BiDatasetSchemaContract schemas;
    private final BiDatasetValidator datasetValidator;
    private final BiSemanticValidator semanticValidator;
    private final Clock clock;
    private final LongSupplier ids;
    private final TransactionOperations transactions;

    public BiMetadataReleaseService(
            BiDatasetRepository datasets,
            BiSemanticRepository semantics,
            BiDatasetQueryPort queries,
            BiDatasetSchemaContract schemas,
            BiDatasetValidator datasetValidator,
            BiSemanticValidator semanticValidator,
            Clock clock,
            LongSupplier ids,
            TransactionOperations transactions
    ) {
        this.datasets = Objects.requireNonNull(datasets, "datasets");
        this.semantics = Objects.requireNonNull(semantics, "semantics");
        this.queries = Objects.requireNonNull(queries, "queries");
        this.schemas = Objects.requireNonNull(schemas, "schemas");
        this.datasetValidator = Objects.requireNonNull(datasetValidator, "datasetValidator");
        this.semanticValidator = Objects.requireNonNull(semanticValidator, "semanticValidator");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    public BiPortableContent.Dataset exportDataset(SecurityContext context, Long versionId) {
        Trusted trusted = trusted(context);
        BiDatasetVersion version = datasets.findPinnedAggregate(trusted.appId(), versionId)
                .filter(BiMetadataReleaseService::exportable)
                .orElseThrow(() -> failure("BI_RELEASE_DATASET_UNAVAILABLE"));
        BiDataset stable = datasets.find(trusted.appId(), version.datasetId())
                .orElseThrow(() -> failure("BI_RELEASE_DATASET_UNAVAILABLE"));
        BiPublishedQuery query = queries.listCatalog(context).stream()
                .filter(candidate -> candidate.queryVersionId().equals(
                        version.exchangeQueryVersionId()))
                .findFirst()
                .orElseThrow(() -> failure("BI_RELEASE_QUERY_UNAVAILABLE"));
        requireDatasetSnapshot(version, query);
        return new BiPortableContent.Dataset(
                new BiPortableContent.Parent(stable.code(), stable.name(), stable.description(), stable.enabled()), version.revisionNo(),
                new BiPortableContent.Reference("EXCHANGE_QUERY_VERSION", query.queryCode(), query.queryRevisionNo()), version.parameterSchemaSnapshot(),
                version.outputSchemaSnapshot(), version.parameterBindings().stream().map(BiPortableContent.ParameterBinding::fromNative).toList(),
                version.dataScopeResourceCode(), version.dataScopeEnforcement(),
                version.querySecurityScopeContractDigest(), version.maxRows(),
                version.queryTimeoutSeconds(), version.cacheTtlSeconds());
    }

    public BiPortableContent.Dataset exportDataset(
            SecurityContext context,
            String datasetCode,
            int revisionNo
    ) {
        Trusted trusted = trusted(context);
        BiDataset dataset = datasets.findByCode(trusted.appId(), datasetCode)
                .orElseThrow(() -> failure("BI_RELEASE_DATASET_UNAVAILABLE"));
        BiDatasetVersion version = datasets.findVersionByRevision(
                trusted.appId(), dataset.id(), revisionNo
        ).filter(BiMetadataReleaseService::exportable)
                .orElseThrow(() -> failure("BI_RELEASE_DATASET_UNAVAILABLE"));
        return exportDataset(context, version.versionId());
    }

    public BiPortableContent.Metric exportMetric(SecurityContext context, Long versionId) {
        Trusted trusted = trusted(context);
        BiMetricVersion version = semantics.findPinnedMetric(trusted.appId(), versionId)
                .filter(BiMetadataReleaseService::exportable)
                .orElseThrow(() -> failure("BI_RELEASE_METRIC_UNAVAILABLE"));
        BiMetric stable = semantics.findMetric(trusted.appId(), version.metricId())
                .orElseThrow(() -> failure("BI_RELEASE_METRIC_UNAVAILABLE"));
        BiDataset dataset = datasets.find(trusted.appId(), version.datasetId())
                .orElseThrow(() -> failure("BI_RELEASE_DATASET_UNAVAILABLE"));
        BiDatasetVersion datasetVersion = datasets.findPinnedAggregate(
                trusted.appId(), version.datasetVersionId()
        ).filter(BiMetadataReleaseService::exportable)
                .orElseThrow(() -> failure("BI_RELEASE_DATASET_UNAVAILABLE"));
        return new BiPortableContent.Metric(
                new BiPortableContent.Parent(stable.code(), stable.name(), stable.description(), stable.enabled()), version.revisionNo(),
                new BiPortableContent.Reference("BI_DATASET_VERSION", dataset.code(), datasetVersion.revisionNo()), version.sourceColumn(),
                version.aggregation(), version.resultType(), version.displayFormat(),
                version.currencyOrUnit(), version.emptyValuePolicy());
    }

    public BiPortableContent.Metric exportMetric(
            SecurityContext context,
            String datasetCode,
            String metricCode,
            int revisionNo
    ) {
        Trusted trusted = trusted(context);
        BiDataset dataset = datasets.findByCode(trusted.appId(), datasetCode)
                .orElseThrow(() -> failure("BI_RELEASE_DATASET_UNAVAILABLE"));
        BiMetric metric = semantics.findMetricByCode(
                trusted.appId(), dataset.id(), metricCode
        ).orElseThrow(() -> failure("BI_RELEASE_METRIC_UNAVAILABLE"));
        BiMetricVersion version = semantics.findMetricVersionByRevision(
                trusted.appId(), metric.id(), revisionNo
        ).filter(BiMetadataReleaseService::exportable)
                .orElseThrow(() -> failure("BI_RELEASE_METRIC_UNAVAILABLE"));
        return exportMetric(context, version.versionId());
    }

    public void validateDataset(
            SecurityContext context,
            BiPortableContent.Dataset content,
            Long targetQueryVersionId,
            io.saasforge.metadata.installation.NativeInstallationReference installation,
            io.saasforge.metadata.installation.NativeExecutionFence fence
    ) {
        trusted(context);
        Objects.requireNonNull(content, "content");
        BiPublishedQuery target = queries.resolveInstalledQuery(
                context, Objects.requireNonNull(installation, "installation"),
                requirePositive(targetQueryVersionId, "targetQueryVersionId"), fence);
        requireDatasetCompatibility(content, target);
    }

    public void validateMetric(
            SecurityContext context,
            BiPortableContent.Metric content,
            Long targetDatasetVersionId,
            Long installationId
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(content, "content");
        BiDatasetVersion datasetVersion = datasets.findInstalledAggregate(
                trusted.appId(), requirePositive(installationId, "installationId"),
                requirePositive(targetDatasetVersionId, "targetDatasetVersionId")
        ).orElseThrow(() -> failure("BI_RELEASE_DATASET_NOT_INSTALLED"));
        BiDataset dataset = datasets.find(trusted.appId(), datasetVersion.datasetId())
                .filter(value -> value.code().equals(content.dataset().resourceCode()))
                .orElseThrow(() -> conflict("$.datasetCode"));
        requireMetricCompatibility(content, datasetVersion);
    }

    public BiDatasetVersion verifyDataset(
            SecurityContext context,
            Long installationId,
            Long versionId
    ) {
        Trusted trusted = trusted(context);
        return datasets.findInstalledAggregate(
                trusted.appId(), requirePositive(installationId, "installationId"),
                requirePositive(versionId, "versionId")
        ).orElseThrow(() -> failure("BI_RELEASE_DATASET_NOT_INSTALLED"));
    }

    public BiMetricVersion verifyMetric(
            SecurityContext context,
            Long installationId,
            Long versionId
    ) {
        Trusted trusted = trusted(context);
        return semantics.findInstalledMetric(
                trusted.appId(), requirePositive(installationId, "installationId"),
                requirePositive(versionId, "versionId")
        ).orElseThrow(() -> failure("BI_RELEASE_METRIC_NOT_INSTALLED"));
    }

    public BiPortableContent.Dataset installedDatasetContent(SecurityContext context, Long installationId, Long versionId) {
        Trusted trusted = trusted(context);
        return datasets.findInstalledDatasetContent(trusted.appId(), requirePositive(installationId, "installationId"),
                requirePositive(versionId, "versionId")).orElseThrow(() -> failure("BI_RELEASE_DATASET_CONTENT_UNAVAILABLE"));
    }

    public BiPortableContent.Metric installedMetricContent(SecurityContext context, Long installationId, Long versionId) {
        Trusted trusted = trusted(context);
        return semantics.findInstalledMetricContent(trusted.appId(), requirePositive(installationId, "installationId"),
                requirePositive(versionId, "versionId")).orElseThrow(() -> failure("BI_RELEASE_METRIC_CONTENT_UNAVAILABLE"));
    }

    public BiDatasetVersion sealDataset(
            SecurityContext context,
            BiPortableContent.Dataset content,
            Long targetQueryVersionId,
            io.saasforge.metadata.installation.NativeInstallationReference installation,
            io.saasforge.metadata.installation.NativeExecutionFence fence
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(installation,"installation");
        Objects.requireNonNull(content, "content");
        BiPublishedQuery target = queries.resolveInstalledQuery(
                context, installation,
                requirePositive(targetQueryVersionId, "targetQueryVersionId"), fence);
        requireDatasetCompatibility(content, target);
        Instant now = clock.instant();
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            BiDataset stable = datasets.findByCode(trusted.appId(), content.parent().code())
                    .orElseGet(() -> createDataset(trusted, content, now));
            BiDataset locked = datasets.lock(trusted.appId(), stable.id())
                    .orElseThrow(() -> failure("BI_RELEASE_DATASET_UNAVAILABLE"));
            int revisionNo = datasets.nextRevisionNo(trusted.appId(), locked.id());
            BiDatasetVersion draft = BiDatasetVersion.draft(
                    ids.getAsLong(), trusted.appId(), locked.id(), revisionNo, target,
                    content.parameterBindings().stream().map(BiPortableContent.ParameterBinding::toNative).toList(), content.maxRows(), content.timeoutSeconds(),
                    content.cacheTtlSeconds(), trusted.actorId(), now);
            var validation = datasetValidator.validate(draft, target);
            requireValid(validation.issues());
            BiDatasetVersion sealed = draft.seal(validation, trusted.actorId(), clock.instant());
            var existing = datasets.findPreparedVersion(trusted.appId(),locked.id(),installation);
            if (existing.isPresent()) {
                var prior = existing.get();
                if (prior.status() != BiVersionStatus.SEALED || !prior.contentDigest().equals(sealed.contentDigest())
                        || !installedDatasetContent(context, installation.installationId(), prior.versionId()).equals(content))
                    throw failure("BI_RELEASE_DATASET_RETRY_SUBJECT_CHANGED");
                return prior;
            }
            datasets.insertSealed(
                    sealed, content, installation, trusted.actorId(), sealed.audit().updatedAt());
            return sealed;
        }));
    }

    public BiMetricVersion sealMetric(
            SecurityContext context,
            BiPortableContent.Metric content,
            Long targetDatasetVersionId,
            io.saasforge.metadata.installation.NativeInstallationReference installation,
            io.saasforge.metadata.installation.NativeExecutionFence fence
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(installation,"installation");
        Objects.requireNonNull(content, "content");
        Long requiredInstallationId = installation.installationId();
        BiDatasetVersion datasetVersion = datasets.findInstalledAggregate(
                trusted.appId(), requiredInstallationId,
                requirePositive(targetDatasetVersionId, "targetDatasetVersionId")
        ).orElseThrow(() -> failure("BI_RELEASE_DATASET_NOT_INSTALLED"));
        BiDataset dataset = datasets.find(trusted.appId(), datasetVersion.datasetId())
                .filter(value -> value.code().equals(content.dataset().resourceCode()))
                .orElseThrow(() -> conflict("$.datasetCode"));
        requireMetricCompatibility(content, datasetVersion);
        Instant now = clock.instant();
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            BiMetric stable = semantics.findMetricByCode(
                    trusted.appId(), dataset.id(), content.parent().code()
            ).orElseGet(() -> createMetric(trusted, dataset, content, now));
            BiMetric locked = semantics.lockMetric(trusted.appId(), stable.id())
                    .orElseThrow(() -> failure("BI_RELEASE_METRIC_UNAVAILABLE"));
            int revisionNo = semantics.nextMetricRevisionNo(trusted.appId(), locked.id());
            BiMetricVersion draft = BiMetricVersion.draft(
                    ids.getAsLong(), trusted.appId(), locked.id(), revisionNo,
                    dataset.id(), datasetVersion.versionId(), content.sourceColumn(),
                    content.aggregation(), content.resultType(), content.displayFormat(),
                    content.currencyOrUnit(), content.emptyValuePolicy(), trusted.actorId(), now);
            var validation = semanticValidator.validateMetric(locked, draft, dataset, datasetVersion,
                    BiDependencySelection.INSTALLATION);
            requireValid(validation.issues());
            BiMetricVersion sealed = draft.seal(validation, trusted.actorId(), clock.instant());
            var existing = semantics.findPreparedMetricVersion(trusted.appId(),locked.id(),installation);
            if (existing.isPresent()) {
                var prior = existing.get();
                if (prior.status() != BiVersionStatus.SEALED || !prior.contentDigest().equals(sealed.contentDigest())
                        || !installedMetricContent(context, installation.installationId(), prior.versionId()).equals(content))
                    throw failure("BI_RELEASE_METRIC_RETRY_SUBJECT_CHANGED");
                return prior;
            }
            semantics.insertSealedMetric(
                    sealed, content, installation, trusted.actorId(), sealed.audit().updatedAt());
            return sealed;
        }));
    }

    private BiDataset createDataset(Trusted trusted, BiPortableContent.Dataset content, Instant now) {
        BiDataset created = BiDataset.create(
                ids.getAsLong(), trusted.appId(), content.parent().code(), content.parent().name(),
                content.parent().description(), trusted.actorId(), now);
        datasets.insert(created);
        return created;
    }

    private BiMetric createMetric(
            Trusted trusted,
            BiDataset dataset,
            BiPortableContent.Metric content,
            Instant now
    ) {
        BiMetric created = BiMetric.create(
                ids.getAsLong(), trusted.appId(), dataset.id(), content.parent().code(),
                content.parent().name(), content.parent().description(), trusted.actorId(), now);
        semantics.insertMetric(created);
        return created;
    }

    private void requireDatasetCompatibility(BiPortableContent.Dataset content, BiPublishedQuery target) {
        if (!content.query().resourceCode().equals(target.queryCode())) {
            throw conflict("$.queryCode");
        }
        // The contributor resolves the portable identity to this installed version.
        // Target revisions are allocated locally and need not equal source revisions.
        if (content.query().revisionNo() <= 0) {
            throw conflict("$.queryPortableVersion");
        }
        BiDatasetSchemaContract.ValidatedSchemas sourceSchemas = validateSchemas(
                content.parameterSchema(), content.outputSchema(), "$.payload");
        BiDatasetSchemaContract.ValidatedSchemas targetSchemas = validateSchemas(
                target.parameterSchemaSnapshot(), target.outputSchemaSnapshot(), "$.targetQuery");
        if (!sourceSchemas.parameters().equals(targetSchemas.parameters())) {
            throw conflict("$.parameterSchema");
        }
        if (!sourceSchemas.columns().equals(targetSchemas.columns())) {
            throw conflict("$.outputSchema");
        }
        if (!content.dataScopeResourceCode().equals(target.dataScopeResourceCode())
                || content.dataScopeEnforcement() != target.dataScopeEnforcement()
                || !content.securityContractDigest().equals(
                target.securityScopeContractDigest())) {
            throw conflict("$.securityContract");
        }
        if (content.maxRows() > target.maxRows()) {
            throw conflict("$.maxRows");
        }
        if (content.timeoutSeconds() > target.queryTimeoutSeconds()) {
            throw conflict("$.timeoutSeconds");
        }
        requireValid(datasetValidator.validateParameterBindings(content.parameterSchema(), content.outputSchema(),
                content.parameterBindings().stream().map(BiPortableContent.ParameterBinding::toNative).toList()));
    }

    private void requireMetricCompatibility(
            BiPortableContent.Metric content,
            BiDatasetVersion datasetVersion
    ) {
        if (content.dataset().revisionNo() <= 0) {
            throw conflict("$.datasetPortableVersion");
        }
        requireValid(semanticValidator.validateMetricConfiguration(content.sourceColumn(), content.aggregation(),
                content.resultType(), content.emptyValuePolicy(), datasetVersion));
    }

    private BiDatasetSchemaContract.ValidatedSchemas validateSchemas(
            String parameterSchema,
            String outputSchema,
            String path
    ) {
        try {
            return schemas.validate(parameterSchema, outputSchema);
        } catch (RuntimeException exception) {
            throw conflict(path);
        }
    }

    private static void requireDatasetSnapshot(
            BiDatasetVersion version,
            BiPublishedQuery query
    ) {
        if (!version.snapshotsMatch(query)) {
            throw failure("BI_RELEASE_QUERY_CHANGED");
        }
    }

    private static boolean exportable(BiDatasetVersion version) {
        return version.status() == BiVersionStatus.PUBLISHED
                || version.status() == BiVersionStatus.ARCHIVED;
    }

    private static boolean exportable(BiMetricVersion version) {
        return version.status() == BiVersionStatus.PUBLISHED
                || version.status() == BiVersionStatus.ARCHIVED;
    }

    private static Trusted trusted(SecurityContext context) {
        Objects.requireNonNull(context, "context");
        if (context.appId() == null || context.appId() <= 0
                || context.tenantId() == null || context.tenantId() <= 0
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0) {
            throw failure("BI_RELEASE_CONTEXT_INVALID");
        }
        return new Trusted(context.appId(), context.actor().actorId());
    }

    private static Long requirePositive(Long value, String field) {
        return BiContractSupport.requirePositive(value, field);
    }

    private static void requireValid(List<BiValidationIssue> issues) {
        if (!issues.isEmpty()) {
            throw failure(issues.getFirst().code());
        }
    }

    private static IllegalStateException conflict(String path) {
        return failure("BI_RELEASE_CONFLICT:" + path);
    }

    private static IllegalStateException failure(String code) {
        return new IllegalStateException(code);
    }

    private record Trusted(Long appId, Long actorId) {
    }

}
