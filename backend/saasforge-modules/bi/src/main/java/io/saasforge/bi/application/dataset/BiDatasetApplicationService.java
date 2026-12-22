package io.saasforge.bi.application.dataset;

import io.saasforge.bi.application.common.BiRepositoryConflictException;
import io.saasforge.bi.application.common.BiPostgresqlStorageTime;
import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.port.BiDatasetExecutionStamp;
import io.saasforge.bi.application.port.BiDatasetQueryPort;
import io.saasforge.bi.application.port.BiDatasetQueryRequest;
import io.saasforge.bi.application.port.BiDatasetQueryResult;
import io.saasforge.bi.application.port.BiDatasetRepository;
import io.saasforge.bi.application.port.BiMetrics;
import io.saasforge.bi.application.port.BiPublishedQuery;
import io.saasforge.bi.application.port.BiScalar;
import io.saasforge.bi.application.port.NoopBiMetrics;
import io.saasforge.bi.domain.dataset.BiDataset;
import io.saasforge.bi.domain.dataset.BiDatasetVersion;
import io.saasforge.bi.domain.dataset.DatasetParameterBinding;
import io.saasforge.bi.domain.dataset.DatasetParameterBindingType;
import io.saasforge.bi.domain.version.BiResourceType;
import io.saasforge.bi.domain.version.BiValidationResult;
import io.saasforge.bi.domain.version.BiVersionAudit;
import io.saasforge.bi.domain.version.BiVersionStatus;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class BiDatasetApplicationService {

    private final BiDatasetRepository repository;
    private final BiDatasetQueryPort queryPort;
    private final BiDatasetValidator validator;
    private final Clock clock;
    private final LongSupplier ids;
    private final TransactionOperations transactions;
    private final PublishedQueryCatalogService catalog;
    private final BiDatasetSchemaContract schemaContract;
    private final BiMetrics metrics;

    public BiDatasetApplicationService(
            BiDatasetRepository repository,
            BiDatasetQueryPort queryPort,
            BiDatasetValidator validator,
            BiDatasetSchemaContract schemaContract,
            Clock clock,
            LongSupplier ids,
            TransactionOperations transactions) {
        this(repository, queryPort, validator, schemaContract, clock, ids, transactions, NoopBiMetrics.INSTANCE);
    }

    public BiDatasetApplicationService(
            BiDatasetRepository repository,
            BiDatasetQueryPort queryPort,
            BiDatasetValidator validator,
            BiDatasetSchemaContract schemaContract,
            Clock clock,
            LongSupplier ids,
            TransactionOperations transactions,
            BiMetrics metrics
    ) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.queryPort = Objects.requireNonNull(queryPort, "queryPort");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.schemaContract = Objects.requireNonNull(schemaContract, "schemaContract");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.catalog = new PublishedQueryCatalogService(queryPort, schemaContract);
    }

    public DatasetPage page(
            SecurityContext context,
            String keyword,
            Boolean enabled,
            BiVersionStatus versionStatus,
            int offset,
            int limit
    ) {
        Trusted trusted = trusted(context);
        long total = repositoryCall(() ->
                repository.count(trusted.appId(), keyword, enabled, versionStatus));
        List<BiDataset> items = repositoryCall(() ->
                repository.list(trusted.appId(), keyword, enabled, versionStatus, offset, limit));
        return new DatasetPage(items, total);
    }

    public BiDataset get(SecurityContext context, Long datasetId) {
        Trusted trusted = trusted(context);
        return repositoryCall(() -> repository.find(trusted.appId(), datasetId))
                .orElseThrow(BiDatasetApplicationService::notFound);
    }

    public BiDatasetVersion getVersion(SecurityContext context, Long versionId) {
        Trusted trusted = trusted(context);
        return repositoryCall(() -> repository.findPinnedAggregate(trusted.appId(), versionId))
                .orElseThrow(BiDatasetApplicationService::notFound);
    }

    public DatasetCreation create(SecurityContext context, CreateDatasetCommand command) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        BiPublishedQuery query = currentQuery(context, command.queryVersionId());
        Instant now = clock.instant();
        BiDataset dataset = BiDataset.create(
                nextId(), trusted.appId(), command.code(), command.name(),
                command.description(), trusted.actorId(), now);
        BiDatasetVersion draft = BiDatasetVersion.draft(
                nextId(), trusted.appId(), dataset.id(), 1, query, command.bindings(),
                command.maxRows(), command.queryTimeoutSeconds(), command.cacheTtlSeconds(),
                trusted.actorId(), now);
        DatasetCreation created;
        try {
            created = inTransactionPreservingIntegrity(() -> {
                queryPort.lockPublishedQuery(context, query);
                repositoryRunPreservingIntegrity(() -> repository.insert(dataset));
                repositoryRunPreservingIntegrity(() ->
                        repository.insertDraftAggregate(draft));
                return new DatasetCreation(dataset, draft);
            });
        } catch (DataIntegrityViolationException exception) {
            throw conflict();
        }
        return created;
    }

    public void updateMetadata(SecurityContext context, UpdateMetadataCommand command) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        inTransaction(() -> {
            requireDataset(trusted.appId(), command.datasetId());
            if (!repositoryCall(() -> repository.updateDatasetMetadata(
                    trusted.appId(), command.datasetId(), command.name(),
                    command.description(), trusted.actorId(), clock.instant(),
                    command.expectedVersionNo()))) {
                throw conflict();
            }
            return null;
        });
    }

    public void enable(SecurityContext context, Long datasetId, long expectedVersionNo) {
        Trusted trusted = trusted(context);
        BiDataset initial = requireDataset(trusted.appId(), datasetId);
        BiDatasetVersion published = repositoryCall(() ->
                repository.findCurrentPublishedAggregate(trusted.appId(), datasetId))
                .orElseThrow(BiDatasetApplicationService::dependencyChanged);
        if (!Objects.equals(initial.currentPublishedVersionId(), published.versionId())) {
            throw dependencyChanged();
        }
        try {
            Objects.requireNonNull(
                    queryPort.resolveExecutionStamp(
                            context, published.exchangeQueryVersionId()),
                    "execution stamp");
        } catch (RuntimeException exception) {
            throw dependencyChanged();
        }
        inTransaction(() -> {
            BiDataset current = requireDataset(trusted.appId(), datasetId);
            if (!Objects.equals(current.currentPublishedVersionId(), published.versionId())
                    || current.versionNo() != expectedVersionNo
                    || !repositoryCall(() -> repository.updateDatasetEnabled(
                            trusted.appId(), datasetId, true, trusted.actorId(),
                            clock.instant(), expectedVersionNo))) {
                throw conflict();
            }
            return null;
        });
    }

    public void disable(SecurityContext context, Long datasetId, long expectedVersionNo) {
        Trusted trusted = trusted(context);
        inTransaction(() -> {
            BiDataset current = requireDataset(trusted.appId(), datasetId);
            if (current.versionNo() != expectedVersionNo
                    || !repositoryCall(() -> repository.updateDatasetEnabled(
                            trusted.appId(), datasetId, false, trusted.actorId(),
                            clock.instant(), expectedVersionNo))) {
                throw conflict();
            }
            return null;
        });
    }

    public BiDatasetVersion createDraft(SecurityContext context, Long datasetId) {
        Trusted trusted = trusted(context);
        DraftCreation<BiDatasetVersion> draftCreation;
        try {
            draftCreation = inTransactionPreservingIntegrity(() -> {
                BiDataset stable = repositoryCall(() ->
                        repository.lock(trusted.appId(), datasetId))
                        .orElseThrow(BiDatasetApplicationService::notFound);
                Optional<BiDatasetVersion> existingDraft = repositoryCall(() ->
                        repository.findDraftAggregate(trusted.appId(), datasetId));
                if (existingDraft.isPresent()) {
                    return new DraftCreation<>(existingDraft.get(), false);
                }
                Long currentVersionId = stable.currentPublishedVersionId();
                if (currentVersionId == null) {
                    throw noPublishedVersion();
                }
                BiDatasetVersion current = repositoryCall(() ->
                        repository.findPinnedAggregate(trusted.appId(), currentVersionId))
                        .filter(version -> version.datasetId().equals(stable.id())
                                && version.status() == BiVersionStatus.PUBLISHED)
                        .orElseThrow(
                                BiDatasetApplicationService::noPublishedVersion);
                BiDatasetVersion draft = current.cloneDraft(
                        nextId(), current.revisionNo() + 1, trusted.actorId(), clock.instant());
                repositoryRunPreservingIntegrity(() ->
                        repository.insertDraftAggregate(draft));
                return new DraftCreation<>(draft, true);
            });
        } catch (DataIntegrityViolationException exception) {
            Optional<BiDatasetVersion> racedDraft = repositoryCall(() ->
                    repository.findDraftAggregate(trusted.appId(), datasetId));
            if (racedDraft.isPresent()) {
                return racedDraft.get();
            }
            throw conflict();
        }
        return draftCreation.version();
    }

    public BiDatasetVersion updateDraft(
            SecurityContext context,
            UpdateDraftCommand command
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        BiPublishedQuery query = currentQuery(context, command.queryVersionId());
        BiDatasetVersion edited = inTransaction(() -> {
            queryPort.lockPublishedQuery(context, query);
            BiDatasetVersion current = lockDraft(
                    trusted.appId(), command.versionId(), command.expectedVersionNo());
            BiDatasetVersion updated = current.edit(
                    query, command.bindings(), command.maxRows(),
                    command.queryTimeoutSeconds(), command.cacheTtlSeconds(),
                    trusted.actorId(), clock.instant());
            if (!repositoryCall(() ->
                    repository.replaceDraftAggregate(updated, current.versionNo()))) {
                throw conflict();
            }
            return updated;
        });
        return edited;
    }

    public BiValidationResult validate(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        BiDatasetVersion snapshot = requireDraftSnapshot(
                trusted.appId(), versionId, expectedVersionNo);
        BiPublishedQuery query = currentQuery(context, snapshot.exchangeQueryVersionId());
        BiValidationResult validation = inTransaction(() -> {
            BiDatasetVersion locked = lockDraft(
                    trusted.appId(), versionId, expectedVersionNo);
            BiValidationResult result = validator.validate(locked, query);
            if (!repositoryCall(() -> repository.saveValidation(
                    trusted.appId(), versionId, result, trusted.actorId(), clock.instant(), locked.versionNo()))) {
                throw conflict();
            }
            return result;
        });
        metrics.recordValidation(BiResourceType.DATASET, validation.valid()
                ? BiMetrics.ValidationOutcome.VALID : BiMetrics.ValidationOutcome.INVALID);
        return validation;
    }

    public BiDatasetQueryResult preview(
            SecurityContext context,
            PreviewDatasetCommand command
    ) {
        Trusted trusted = trusted(context);
        Objects.requireNonNull(command, "command");
        BiDatasetVersion draft = repositoryCall(() -> repository.findPinnedAggregate(
                trusted.appId(), command.versionId()))
                .filter(version -> version.status() == BiVersionStatus.DRAFT)
                .orElseThrow(BiDatasetApplicationService::notFound);
        BiPublishedQuery query = currentQuery(context, draft.exchangeQueryVersionId());
        BiDatasetSchemaContract.ValidatedSchemas schemas;
        try {
            schemas = schemaContract.validate(
                    draft.parameterSchemaSnapshot(), draft.outputSchemaSnapshot());
        } catch (RuntimeException exception) {
            throw configurationInvalid();
        }
        Map<String, BiScalar> parameters = previewParameters(
                draft, schemas.parameters(), command.viewerFilterValues());
        BiValidationResult local = validator.validate(draft, query);
        if (!local.valid()) {
            throw configurationInvalid();
        }
        BiDatasetExecutionStamp stamp;
        try {
            stamp = Objects.requireNonNull(queryPort.resolveExecutionStamp(
                    context, draft.exchangeQueryVersionId()));
        } catch (RuntimeException exception) {
            throw dependencyChanged();
        }
        try {
            BiDatasetQueryResult result = queryPort.execute(
                    context,
                    new BiDatasetQueryRequest(
                            draft.versionId(), draft.exchangeQueryVersionId(), parameters,
                            draft.maxRows(), draft.queryTimeoutSeconds()),
                    stamp);
            if (result == null) {
                throw previewUnavailable();
            }
            return result;
        } catch (BiRuntimeException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw previewUnavailable();
        }
    }

    public BiDatasetVersion publish(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo,
            long expectedDatasetVersionNo
    ) {
        return publish(context, versionId, expectedVersionNo, Long.valueOf(expectedDatasetVersionNo));
    }

    public BiDatasetVersion publish(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo
    ) {
        return publish(context, versionId, expectedVersionNo, null);
    }

    private BiDatasetVersion publish(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo,
            Long expectedDatasetVersionNo
    ) {
        Trusted trusted = trusted(context);
        BiDatasetVersion snapshot = requireDraftSnapshot(
                trusted.appId(), versionId, expectedVersionNo);
        BiPublishedQuery fetched = currentQuery(context, snapshot.exchangeQueryVersionId());
        if (!snapshot.snapshotsMatch(fetched)) {
            throw dependencyChanged();
        }
        try {
            DatasetPublishResult result = inTransaction(() -> {
                queryPort.lockPublishedQuery(context, fetched);
                repositoryCall(() -> repository.lock(trusted.appId(), snapshot.datasetId()))
                        .orElseThrow(BiDatasetApplicationService::notFound);
                BiDatasetVersion locked = lockDraft(
                        trusted.appId(), versionId, expectedVersionNo);
                if (!locked.contentDigest().equals(locked.recalculateContentDigest())) {
                    throw configurationInvalid();
                }
                if (!locked.snapshotsMatch(fetched)) {
                    throw dependencyChanged();
                }
                if (locked.validation() == null || !locked.validation().valid()
                        || !locked.contentDigest().equals(
                                locked.validation().validatedDigest())) {
                    throw configurationInvalid();
                }
                BiDataset stable = requireDataset(trusted.appId(), locked.datasetId());
                if (expectedDatasetVersionNo != null
                        && stable.versionNo() != expectedDatasetVersionNo) {
                    throw conflict();
                }
                Long archivedVersionId = stable.currentPublishedVersionId();
                BiDatasetVersion published = locked.publish(
                        trusted.actorId(), clock.instant());
                if (!repositoryCall(() -> repository.publish(
                        trusted.appId(), stable.id(), published,
                        archivedVersionId, stable.versionNo()))) {
                    throw conflict();
                }
                BiDatasetVersion persisted = repositoryCall(() ->
                        repository.findPinnedAggregate(trusted.appId(), versionId))
                        .filter(candidate -> persistedPublishedMatches(candidate, published))
                        .orElseThrow(() -> new BiRepositoryConflictException(
                                "DatasetVersion", versionId, "reload published"));
                return new DatasetPublishResult(persisted, archivedVersionId);
            });
            metrics.recordPublish(BiResourceType.DATASET, BiMetrics.PublishOutcome.SUCCESS);
            return result.version();
        } catch (BiRuntimeException exception) {
            metrics.recordPublish(BiResourceType.DATASET, publishOutcome(exception));
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            metrics.recordPublish(BiResourceType.DATASET, BiMetrics.PublishOutcome.CONFLICT);
            throw conflict();
        }
    }

    public void discardDraft(
            SecurityContext context,
            Long versionId,
            long expectedVersionNo
    ) {
        Trusted trusted = trusted(context);
        inTransaction(() -> {
            BiDatasetVersion draft = lockDraft(
                    trusted.appId(), versionId, expectedVersionNo);
            if (!repositoryCall(() -> repository.discardDraft(
                    trusted.appId(), versionId, draft.versionNo()))) {
                throw conflict();
            }
            return null;
        });
    }

    private Map<String, BiScalar> previewParameters(
            BiDatasetVersion draft,
            Map<String, BiDatasetSchemaContract.ParameterDefinition> definitions,
            Map<String, BiScalar> viewerValues
    ) {
        Objects.requireNonNull(viewerValues, "viewerFilterValues");
        Set<String> allowedFilterKeys = new HashSet<>();
        LinkedHashMap<String, BiScalar> parameters = new LinkedHashMap<>();
        for (DatasetParameterBinding binding : draft.parameterBindings()) {
            if (binding.bindingType() == DatasetParameterBindingType.FIXED) {
                parameters.put(binding.parameterName(), binding.fixedValue());
                continue;
            }
            allowedFilterKeys.add(binding.viewerFilterKey());
            boolean supplied = viewerValues.containsKey(binding.viewerFilterKey());
            BiScalar value = supplied
                    ? viewerValues.get(binding.viewerFilterKey()) : binding.defaultValue();
            if (supplied && value == null) {
                throw invalidFilter();
            }
            if (value == null && binding.required()) {
                throw new BiRuntimeException(
                        "BI_DATASET_PARAMETER_MISSING",
                        "A required Dataset preview parameter is missing");
            }
            if (value != null) {
                BiDatasetSchemaContract.ParameterDefinition definition =
                        definitions.get(binding.parameterName());
                if (definition == null || !schemaContract.compatible(value, definition)) {
                    throw invalidFilter();
                }
                parameters.put(binding.parameterName(), value);
            }
        }
        for (String key : viewerValues.keySet()) {
            if (key == null || key.startsWith("__") || !allowedFilterKeys.contains(key)) {
                throw invalidFilter();
            }
        }
        return Collections.unmodifiableMap(parameters);
    }

    private BiPublishedQuery currentQuery(SecurityContext context, Long queryVersionId) {
        return catalog.list(context).stream()
                .filter(query -> query.queryVersionId().equals(queryVersionId))
                .findFirst()
                .orElseThrow(BiDatasetApplicationService::dependencyChanged);
    }

    private BiDataset requireDataset(Long appId, Long datasetId) {
        return repositoryCall(() -> repository.find(appId, datasetId))
                .orElseThrow(BiDatasetApplicationService::notFound);
    }

    private BiDatasetVersion requireDraftSnapshot(
            Long appId,
            Long versionId,
            long expectedVersionNo
    ) {
        BiDatasetVersion version = repositoryCall(() ->
                repository.findPinnedAggregate(appId, versionId))
                .filter(candidate -> candidate.status() == BiVersionStatus.DRAFT)
                .orElseThrow(BiDatasetApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw conflict();
        }
        return version;
    }

    private BiDatasetVersion lockDraft(
            Long appId,
            Long versionId,
            long expectedVersionNo
    ) {
        BiDatasetVersion version = repositoryCall(() ->
                repository.lockDraftAggregate(appId, versionId))
                .orElseThrow(BiDatasetApplicationService::notFound);
        if (version.versionNo() != expectedVersionNo) {
            throw conflict();
        }
        return version;
    }

    private boolean persistedPublishedMatches(
            BiDatasetVersion candidate,
            BiDatasetVersion expected
    ) {
        return candidate.status() == BiVersionStatus.PUBLISHED
                && candidate.versionId().equals(expected.versionId())
                && candidate.appId().equals(expected.appId())
                && candidate.datasetId().equals(expected.datasetId())
                && candidate.revisionNo() == expected.revisionNo()
                && candidate.versionNo() == expected.versionNo() + 1
                && candidate.exchangeQueryId().equals(expected.exchangeQueryId())
                && candidate.exchangeQueryVersionId().equals(expected.exchangeQueryVersionId())
                && candidate.exchangeQueryDigest().equals(expected.exchangeQueryDigest())
                && candidate.exchangeDataSourceId().equals(expected.exchangeDataSourceId())
                && candidate.exchangeDataSourceVersionId().equals(
                        expected.exchangeDataSourceVersionId())
                && candidate.exchangeDataSourceDigest().equals(
                        expected.exchangeDataSourceDigest())
                && candidate.parameterSchemaSnapshot().equals(
                        expected.parameterSchemaSnapshot())
                && candidate.outputSchemaSnapshot().equals(expected.outputSchemaSnapshot())
                && candidate.parameterBindings().equals(expected.parameterBindings())
                && candidate.dataScopeResourceCode().equals(
                        expected.dataScopeResourceCode())
                && candidate.dataScopeEnforcement() == expected.dataScopeEnforcement()
                && candidate.querySecurityScopeContractDigest().equals(
                        expected.querySecurityScopeContractDigest())
                && candidate.maxRows() == expected.maxRows()
                && candidate.queryTimeoutSeconds() == expected.queryTimeoutSeconds()
                && candidate.cacheTtlSeconds() == expected.cacheTtlSeconds()
                && candidate.contentDigest().equals(expected.contentDigest())
                && Objects.equals(candidate.validation(), expected.validation())
                && persistedAuditMatches(candidate.audit(), expected.audit());
    }

    private static boolean persistedAuditMatches(
            BiVersionAudit candidate,
            BiVersionAudit expected
    ) {
        return candidate.createdBy().equals(expected.createdBy())
                && candidate.updatedByType() == expected.updatedByType()
                && Objects.equals(candidate.updatedBy(), expected.updatedBy())
                && candidate.publishedBy().equals(expected.publishedBy())
                && BiPostgresqlStorageTime.roundToMicroseconds(candidate.createdAt()).equals(
                        BiPostgresqlStorageTime.roundToMicroseconds(expected.createdAt()))
                && BiPostgresqlStorageTime.roundToMicroseconds(candidate.updatedAt()).equals(
                        BiPostgresqlStorageTime.roundToMicroseconds(expected.updatedAt()))
                && BiPostgresqlStorageTime.roundToMicroseconds(candidate.publishedAt()).equals(
                        BiPostgresqlStorageTime.roundToMicroseconds(expected.publishedAt()));
    }

    private <T> T inTransaction(Supplier<T> action) {
        try {
            return transactions.execute(status -> transactionAction(action));
        } catch (TransactionActionException exception) {
            throw transactionActionFailure(exception, false);
        } catch (BiRuntimeException exception) {
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            throw conflict();
        } catch (DataIntegrityViolationException exception) {
            throw conflict();
        } catch (DataAccessException | TransactionException exception) {
            throw persistenceUnavailable();
        } catch (RuntimeException exception) {
            throw persistenceUnavailable();
        }
    }

    private <T> T inTransactionPreservingIntegrity(Supplier<T> action) {
        try {
            return transactions.execute(status -> transactionAction(action));
        } catch (TransactionActionException exception) {
            throw transactionActionFailure(exception, true);
        } catch (BiRuntimeException | DataIntegrityViolationException exception) {
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            throw conflict();
        } catch (DataAccessException | TransactionException exception) {
            throw persistenceUnavailable();
        } catch (RuntimeException exception) {
            throw persistenceUnavailable();
        }
    }

    private static <T> T transactionAction(Supplier<T> action) {
        try {
            return action.get();
        } catch (RuntimeException exception) {
            throw new TransactionActionException(exception);
        }
    }

    private static RuntimeException transactionActionFailure(
            TransactionActionException wrapper,
            boolean preserveIntegrity
    ) {
        RuntimeException failure = wrapper.failure();
        if (failure instanceof BiRuntimeException exception) {
            return exception;
        }
        if (failure instanceof BiRepositoryConflictException) {
            return conflict();
        }
        if (failure instanceof DataIntegrityViolationException exception) {
            return preserveIntegrity ? exception : conflict();
        }
        if (failure instanceof DataAccessException) {
            return persistenceUnavailable();
        }
        return failure;
    }

    private <T> T repositoryCall(Supplier<T> action) {
        try {
            return action.get();
        } catch (BiRuntimeException exception) {
            throw exception;
        } catch (DataIntegrityViolationException exception) {
            throw conflict();
        } catch (BiRepositoryConflictException exception) {
            throw conflict();
        } catch (DataAccessException exception) {
            throw persistenceUnavailable();
        } catch (RuntimeException exception) {
            throw persistenceUnavailable();
        }
    }

    private void repositoryRunPreservingIntegrity(Runnable action) {
        try {
            action.run();
        } catch (BiRuntimeException exception) {
            throw exception;
        } catch (DataIntegrityViolationException exception) {
            throw exception;
        } catch (BiRepositoryConflictException exception) {
            throw conflict();
        } catch (DataAccessException exception) {
            throw persistenceUnavailable();
        } catch (RuntimeException exception) {
            throw persistenceUnavailable();
        }
    }

    private Trusted trusted(SecurityContext context) {
        PublishedQueryCatalogService.requireTrustedContext(context);
        return new Trusted(context.appId(), context.actor().actorId());
    }

    private Long nextId() {
        long value = ids.getAsLong();
        if (value <= 0) {
            throw new IllegalStateException("BI ID generator returned an invalid value");
        }
        return value;
    }

    private static BiRuntimeException notFound() {
        return new BiRuntimeException("BI_RESOURCE_NOT_FOUND", "BI resource was not found");
    }

    private static BiRuntimeException noPublishedVersion() {
        return new BiRuntimeException(
                "BI_NO_PUBLISHED_VERSION", "Dataset has no published version to clone");
    }

    private static BiRuntimeException conflict() {
        return new BiRuntimeException("BI_VERSION_CONFLICT", "BI version conflict");
    }

    private static BiRuntimeException dependencyChanged() {
        return new BiRuntimeException(
                "BI_DEPENDENCY_CHANGED", "Governed Query dependency changed");
    }

    private static BiRuntimeException configurationInvalid() {
        return new BiRuntimeException(
                "BI_CONFIGURATION_INVALID", "Dataset configuration is invalid");
    }

    private static BiRuntimeException invalidFilter() {
        return new BiRuntimeException(
                "BI_FILTER_INVALID", "Dataset preview filter is invalid");
    }

    private static BiRuntimeException previewUnavailable() {
        return new BiRuntimeException(
                "BI_PREVIEW_UNAVAILABLE", "Dataset preview is unavailable");
    }

    private static BiRuntimeException persistenceUnavailable() {
        return new BiRuntimeException(
                "BI_PERSISTENCE_UNAVAILABLE", "BI persistence is unavailable");
    }

    private static BiMetrics.PublishOutcome publishOutcome(BiRuntimeException exception) {
        return switch (exception.code()) {
            case "BI_VERSION_CONFLICT", "BI_CONFLICT" -> BiMetrics.PublishOutcome.CONFLICT;
            default -> BiMetrics.PublishOutcome.REJECTED;
        };
    }

    public record CreateDatasetCommand(
            String code,
            String name,
            String description,
            Long queryVersionId,
            List<DatasetParameterBinding> bindings,
            int maxRows,
            int queryTimeoutSeconds,
            int cacheTtlSeconds
    ) {
        public CreateDatasetCommand {
            bindings = List.copyOf(Objects.requireNonNull(bindings, "bindings"));
        }
    }

    public record UpdateMetadataCommand(
            Long datasetId,
            String name,
            String description,
            long expectedVersionNo
    ) {
    }

    public record UpdateDraftCommand(
            Long versionId,
            long expectedVersionNo,
            Long queryVersionId,
            List<DatasetParameterBinding> bindings,
            int maxRows,
            int queryTimeoutSeconds,
            int cacheTtlSeconds
    ) {
        public UpdateDraftCommand {
            bindings = List.copyOf(Objects.requireNonNull(bindings, "bindings"));
        }
    }

    public record PreviewDatasetCommand(
            Long versionId,
            Map<String, BiScalar> viewerFilterValues
    ) {
        public PreviewDatasetCommand {
            viewerFilterValues = Collections.unmodifiableMap(new LinkedHashMap<>(
                    Objects.requireNonNull(viewerFilterValues, "viewerFilterValues")));
        }
    }

    public record DatasetCreation(BiDataset dataset, BiDatasetVersion draft) {
        public DatasetCreation {
            Objects.requireNonNull(dataset, "dataset");
            Objects.requireNonNull(draft, "draft");
        }
    }

    public record DatasetPage(List<BiDataset> items, long total) {
        public DatasetPage {
            items = List.copyOf(Objects.requireNonNull(items, "items"));
            if (total < 0) {
                throw new IllegalArgumentException("total must not be negative");
            }
        }
    }

    private record DatasetPublishResult(
            BiDatasetVersion version,
            Long archivedVersionId
    ) {
    }

    private record DraftCreation<T>(T version, boolean created) {
    }

    private record Trusted(Long appId, Long actorId) {
    }

    private static final class TransactionActionException extends RuntimeException {

        private final RuntimeException failure;

        private TransactionActionException(RuntimeException failure) {
            super(null, failure, false, false);
            this.failure = Objects.requireNonNull(failure, "failure");
        }

        private RuntimeException failure() {
            return failure;
        }
    }
}
