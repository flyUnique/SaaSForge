package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;

import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.file.ExchangeFileRole;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceConnectionTester;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeFilePort;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory;
import io.saasforge.dataexchange.application.port.PreparedSqlOutputSchemaInferer;
import io.saasforge.dataexchange.application.port.QueryVersionBindingRepository;
import io.saasforge.dataexchange.application.port.SqlOutputSchemaInferenceRequest;
import io.saasforge.dataexchange.application.port.SqlSafetyValidator;
import io.saasforge.dataexchange.application.port.SqlValidationRequest;
import io.saasforge.dataexchange.application.query.QueryOutputSchemaCompatibility;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Instant;
import java.util.Objects;

/** Genuine target connection, SQL, file/stamp and deployed Handler checks, entirely outside publication transactions. */
public final class ExchangeInstallationValidationService {
    private final ExchangeInstallationCandidateRepository candidates;
    private final ExchangeDataSourceRepository sources;
    private final ExchangeQueryRepository queries;
    private final ExchangeTemplateRepository templates;
    private final DataSourceConfigurationRevisionService configurations;
    private final ExchangeDataSourceConnectionTester connectionTests;
    private final PreparationDataSourceConnectionFactory connections;
    private final PreparedSqlOutputSchemaInferer schemas;
    private final SqlSafetyValidator safety;
    private final ExchangeTemplateDefinitionValidator templateValidator;
    private final ExchangeFilePort files;
    private final ImportHandlerRegistry handlers;
    private final QueryVersionBindingRepository queryBindings;
    private final MetadataOwnerAuthorizationPort access;
    private final TransactionOperations transactions;

    public ExchangeInstallationValidationService(ExchangeInstallationCandidateRepository candidates,
            ExchangeDataSourceRepository sources, ExchangeQueryRepository queries, ExchangeTemplateRepository templates,
            DataSourceConfigurationRevisionService configurations, ExchangeDataSourceConnectionTester connectionTests,
            PreparationDataSourceConnectionFactory connections, PreparedSqlOutputSchemaInferer schemas, SqlSafetyValidator safety,
            ExchangeTemplateDefinitionValidator templateValidator, ExchangeFilePort files, ImportHandlerRegistry handlers, QueryVersionBindingRepository queryBindings,
            MetadataOwnerAuthorizationPort access, TransactionOperations transactions) {
        this.candidates = Objects.requireNonNull(candidates);
        this.sources = Objects.requireNonNull(sources);
        this.queries = Objects.requireNonNull(queries);
        this.templates = Objects.requireNonNull(templates);
        this.configurations = Objects.requireNonNull(configurations);
        this.connectionTests = Objects.requireNonNull(connectionTests);
        this.connections = Objects.requireNonNull(connections);
        this.schemas = Objects.requireNonNull(schemas);
        this.safety = Objects.requireNonNull(safety);
        this.templateValidator = Objects.requireNonNull(templateValidator);
        this.files = Objects.requireNonNull(files);
        this.handlers = Objects.requireNonNull(handlers);
        this.queryBindings = Objects.requireNonNull(queryBindings);
        this.access = Objects.requireNonNull(access);
        this.transactions = Objects.requireNonNull(transactions);
    }

    public Validation validate(SecurityContext original, ExchangeCandidateRef ref, String expectedSubjectDigest, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_IN_TRANSACTION");
        authorize(original, ref);
        var candidate = ExchangeInstallationChecks.selected(candidates.find(ref), expectedSubjectDigest);
        switch (ref.type()) {
            case DATA_SOURCE -> {
                var target = dataSource(original, candidate.bindings().dataSource(), consumerTenant(original, ref));
                if (!fence.probe(() -> connectionTests.testBound(JdbcCredentialExecution.prepare(original, fence, consumerTenant(original, ref)),
                        target.source(), target.version(), target.configuration())).status().equals("SUCCEEDED"))
                    throw new IllegalStateException("EXCHANGE_INSTALLATION_CONNECTION_VALIDATION_FAILED");
            }
            case QUERY -> validateQuery(original, candidate, consumerTenant(original, ref), fence);
            case TEMPLATE -> validateTemplate(original, candidate, fence);
        }
        authorize(original, ref);
        ExchangeInstallationChecks.selected(candidates.find(ref), expectedSubjectDigest);
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authorize(original, ref);
            lockTargets(original, candidate, consumerTenant(original, ref), false);
            ExchangeInstallationChecks.selected(candidates.lock(ref), expectedSubjectDigest);
            var now = candidates.validationTime();
            var proof = new Validation(ref, expectedSubjectDigest, original.actor().actorId(), now, now.plusSeconds(600));
            candidates.recordValidation(proof);
            return proof;
        }));
    }

    /** Rechecks an already published candidate without issuing another review or changing its preparation identity. */
    public ExchangePublishedSelection verifyPublishedCandidate(SecurityContext original, ExchangeCandidateRef ref, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_IN_TRANSACTION");
        var candidate = requirePublishedCandidate(original, ref, false);
        var selected = preparePublishedSelection(original, ref.owner(), ref.type(), ref.resourceId(), ref.versionId(),
                consumerTenant(original, ref), candidate.bindings().enabledIntent(), fence);
        requirePublishedTargets(candidate, selected);
        requirePublishedCandidate(original, ref, false);
        return selected;
    }

    /** Pure database replay fence; retains the original native version and approval facts. */
    public ExchangePublishedSelection lockPublishedCandidate(SecurityContext original, ExchangeCandidateRef ref) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_FINALIZATION_TRANSACTION_REQUIRED");
        var candidate = requirePublishedCandidate(original, ref, true);
        var bindings = candidate.bindings();
        var source = bindings.dataSource();
        var query = bindings.query();
        var selected = projectPublishedSelection(ref.owner(), ref.type(), ref.resourceId(), ref.versionId(),
                source == null ? null : new ExchangeCandidateBindings.DataSourceTarget(source.owner(), source.resourceId(), source.versionId(),
                        source.contentDigest(), source.configurationRevisionId(), source.configurationIdentityDigest(),
                        source.connectionSnapshotDigest(), source.currentReference(), null),
                query == null ? null : new ExchangeCandidateBindings.QueryTarget(query.owner(), query.resourceId(), query.versionId(),
                        query.contentDigest(), query.bindingDigest(), null), bindings.workbook(), bindings.handler());
        lockPublishedSelection(original, selected, consumerTenant(original, ref), bindings.enabledIntent());
        requirePublishedTargets(candidate, selected);
        requirePublishedCandidate(original, ref, true);
        return selected;
    }

    private ExchangeInstallationCandidateRepository.Candidate requirePublishedCandidate(SecurityContext original, ExchangeCandidateRef ref, boolean lock) {
        authorize(original, ref);
        var candidate = (lock ? candidates.lock(ref) : candidates.find(ref)).orElseThrow(ExchangeInstallationValidationService::changed);
        var publication = candidates.findPublication(ref).orElseThrow(ExchangeInstallationValidationService::changed);
        var head = (lock ? candidates.lockHead(ref) : candidates.findHead(ref)).orElseThrow(ExchangeInstallationValidationService::changed);
        if (!publication.subjectDigest().equals(candidate.subjectDigest()) || candidate.status() != ExchangeVersionStatus.PUBLISHED
                || head.codeOwned() || head.enabled() != candidate.bindings().enabledIntent()) throw changed();
        var review = candidates.findReview(ref).orElseThrow(ExchangeInstallationValidationService::changed);
        review.requireSubject(ref, candidate.contentDigest(), candidate.bindingDigest(), candidate.originAudit());
        var audit = switch (ref.type()) {
            case DATA_SOURCE -> sourceVersion(ref.owner(), ref.versionId()).audit();
            case QUERY -> queryVersion(ref.owner(), ref.versionId()).audit();
            case TEMPLATE -> templateVersion(ref.owner(), ref.versionId()).audit();
        };
        if (!review.publishedAudit().equals(audit)) throw changed();
        return candidate;
    }

    private void requirePublishedTargets(ExchangeInstallationCandidateRepository.Candidate candidate, ExchangePublishedSelection selected) {
        var expected = candidate.bindings();
        if (!candidate.contentDigest().equals(selected.contentDigest()) || !Objects.equals(expected.workbook(), selected.workbook())
                || !Objects.equals(expected.handler(), selected.handler())) throw changed();
        var source = expected.dataSource();
        if (source == null ? selected.dataSource() != null : !new ExchangeCandidateBindings.DataSourceTarget(source.owner(), source.resourceId(),
                source.versionId(), source.contentDigest(), source.configurationRevisionId(), source.configurationIdentityDigest(),
                source.connectionSnapshotDigest(), source.currentReference(), null).equals(selected.dataSource())) throw changed();
        var query = expected.query();
        if (query == null ? selected.query() != null : !new ExchangeCandidateBindings.QueryTarget(query.owner(), query.resourceId(), query.versionId(),
                query.contentDigest(), query.bindingDigest(), null).equals(selected.query())) throw changed();
    }

    public ExchangeRestorationPlan prepareRestorationProof(SecurityContext original,
            ExchangeInstallationFinalizer.Publication publication, ExchangeInstallationFinalizer.Head expectedCurrent, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_IN_TRANSACTION");
        var ref = publication.ref();
        authorizeRestorationProof(original, ref);
        var target = publication.disposition() == ExchangeInstallationFinalizer.Disposition.CURRENT ? publication.before() : expectedCurrent;
        var previous = target.currentPublishedVersionId() == null || publication.disposition() == ExchangeInstallationFinalizer.Disposition.PINNED
                ? null : preparePublishedSelection(original, ref.owner(), ref.type(), ref.resourceId(), target.currentPublishedVersionId(),
                    consumerTenant(original, ref), target.enabled(), SelectionPhase.RESTORATION_PREPARATION, fence);
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authorizeRestorationProof(original, ref);
            if (previous != null) lockPublishedSelection(original, previous, consumerTenant(original, ref), target.enabled(), SelectionPhase.RESTORATION_PREPARATION);
            if (!candidates.lockHead(ref).filter(expectedCurrent::equals).isPresent()
                    || !candidates.findPublication(ref).filter(publication::equals).isPresent()) throw changed();
            var now = candidates.validationTime();
            var plan = new ExchangeRestorationPlan(ref, publication.subjectDigest(), publication.disposition(), expectedCurrent,
                    target, previous, original.actor().actorId(), now, now.plusSeconds(600));
            candidates.recordRestorationValidation(plan);
            return plan;
        }));
    }

    public void revalidateRestorationSelection(SecurityContext original, ExchangeRestorationPlan plan, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_IN_TRANSACTION");
        authorizeRestorationProof(original, plan.ref());
        if (plan.previous() != null) {
            var selected = plan.previous();
            var actual = preparePublishedSelection(original, selected.owner(), selected.type(), selected.resourceId(), selected.versionId(),
                    consumerTenant(original, plan.ref()), plan.restoreTarget().enabled(), SelectionPhase.RESTORATION_PREPARATION, fence);
            if (!actual.equals(selected)) throw changed();
        }
    }

    public ExchangePublishedSelection preparePublishedSelection(SecurityContext original, NativeMetadataOwner owner,
            ExchangeResourceType type, Long resourceId, Long versionId, Long consumingTenantId, boolean enabledIntent, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        return preparePublishedSelection(original, owner, type, resourceId, versionId, consumingTenantId, enabledIntent, SelectionPhase.CURRENT_USE, fence);
    }

    boolean hasReusablePublishedQueryConfiguration(NativeMetadataOwner owner, Long versionId) {
        return queryVersion(owner, versionId).source() == io.saasforge.dataexchange.domain.common.ExchangeConfigSource.CODE
                || queryBindings.find(owner.appId(), versionId).isPresent();
    }

    public ExchangeCandidateBindings.QueryTarget preparePublishedQueryTarget(SecurityContext original, NativeMetadataOwner owner,
            Long resourceId, Long versionId, Long consumingTenantId, boolean enabledIntent, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        var selected = preparePublishedSelection(original, owner, ExchangeResourceType.QUERY, resourceId, versionId, consumingTenantId, enabledIntent, fence);
        return new ExchangeCandidateBindings.QueryTarget(owner, selected.resourceId(), selected.versionId(), selected.contentDigest(),
                publishedQueryBindingDigest(original, owner, versionId, selected.dataSource()), null);
    }

    private ExchangePublishedSelection preparePublishedSelection(SecurityContext original, NativeMetadataOwner owner,
            ExchangeResourceType type, Long resourceId, Long versionId, Long consumingTenantId, boolean enabledIntent, SelectionPhase phase, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_VALIDATION_IN_TRANSACTION");
        authorizePublished(original, owner, type);
        ExchangeCandidateBindings.DataSourceTarget source = null;
        ExchangeCandidateBindings.QueryTarget query = null;
        ExchangeCandidateBindings.Workbook workbook = null;
        ExchangeCandidateBindings.Handler handler = null;
        switch (type) {
            case DATA_SOURCE -> {
                var version = sourceVersion(owner, versionId);
                if (!version.dataSourceId().equals(resourceId) || !version.isExecutableWhenPinned()) throw changed();
                var installed = candidates.findByVersion(owner, type, versionId);
                var configuration = installed.isPresent()
                        ? configurations.verifyOwnedPublishedBinding(original, owner, installed.orElseThrow().bindings().dataSource().configurationRevisionId(),
                            versionId, version.contentDigest())
                        : configurations.preparePublishedConfiguration(original, owner, versionId);
                source = publishedSourceTarget(owner, version, configuration);
                var parent = sources.findForAcquisition(original.appId(), resourceId).orElseThrow(ExchangeInstallationValidationService::changed);
                requireOwner(owner, parent.scope(), parent.tenantId());
                if (!fence.probe(() -> connectionTests.testBound(JdbcCredentialExecution.prepare(original, fence, consumingTenantId),
                        parent, version, configuration)).status().equals("SUCCEEDED"))
                    throw new IllegalStateException("EXCHANGE_INSTALLATION_CONNECTION_VALIDATION_FAILED");
            }
            case QUERY -> {
                var version = queryVersion(owner, versionId);
                if (!version.queryId().equals(resourceId) || !version.isExecutableWhenPinned()) throw changed();
                var binding = queryBindings.find(original.appId(), versionId);
                if (binding.isPresent() && !binding.orElseThrow().dataSourceVersionId().equals(version.dataSourceVersionId())) throw changed();
                if (binding.isEmpty() && version.source() != io.saasforge.dataexchange.domain.common.ExchangeConfigSource.CODE) throw changed();
                var parent = sources.findForAcquisition(original.appId(), version.dataSourceId()).orElseThrow(ExchangeInstallationValidationService::changed);
                var sourceOwner = new NativeMetadataOwner(parent.scope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT, original.appId(), parent.tenantId());
                var sourceVersion = sourceVersion(sourceOwner, version.dataSourceVersionId());
                var revisionId = binding.isPresent() ? binding.orElseThrow().configRevisionId()
                        : configurations.preparePublishedConfiguration(original, sourceOwner, sourceVersion.versionId()).id();
                var configuration = enabledIntent && phase == SelectionPhase.CURRENT_USE
                        ? configurations.verifyInstallationBinding(original, sourceOwner, revisionId, sourceVersion.versionId(), consumingTenantId)
                        : configurations.verifyOwnedPublishedBinding(original, sourceOwner, revisionId, sourceVersion.versionId(), sourceVersion.contentDigest());
                source = publishedSourceTarget(sourceOwner, sourceVersion, configuration);
                validateQueryTarget(original, version, new Target(parent, sourceVersion, configuration), consumingTenantId, fence);
            }
            case TEMPLATE -> {
                var parent = templateParent(owner, resourceId);
                var version = templateVersion(owner, versionId);
                if (!version.templateId().equals(resourceId)
                        || version.status() != ExchangeVersionStatus.PUBLISHED && version.status() != ExchangeVersionStatus.ARCHIVED) throw changed();
                if (version.queryVersionId() != null) {
                    var queryId = queryResourceId(owner, version.queryVersionId());
                    var platformParent = queries.findAppShared(original.appId(), queryId);
                    var queryOwner = new NativeMetadataOwner(platformParent.isPresent() ? MetadataScope.APP : MetadataScope.TENANT, original.appId(),
                            platformParent.isPresent() ? null : owner.tenantId());
                    var queryParent = queryParent(queryOwner, queryId);
                    var selected = preparePublishedSelection(original, queryOwner, ExchangeResourceType.QUERY,
                            queryParent.queryId(), version.queryVersionId(), consumingTenantId, enabledIntent, phase, fence);
                    query = new ExchangeCandidateBindings.QueryTarget(queryOwner, selected.resourceId(), selected.versionId(), selected.contentDigest(),
                            publishedQueryBindingDigest(original, queryOwner, selected.versionId(), selected.dataSource()), null);
                    if (enabledIntent && phase == SelectionPhase.CURRENT_USE && !queryParent.enabled()) throw changed();
                }
                if (version.importHandlerCode() != null)
                    handler = new ExchangeCandidateBindings.Handler(version.importHandlerCode(), handlers.contractDigest(version.importHandlerCode()));
                var fileTenant = owner.tenantId() == null ? original.tenantId() : owner.tenantId();
                var file = version.templateFileCode() == null ? null : files.findByTemplateVersionRole(fileTenant, owner.appId(), versionId,
                        ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE).orElseThrow(ExchangeInstallationValidationService::changed);
                if (file != null) workbook = new ExchangeCandidateBindings.Workbook(owner.appId(), fileTenant, file.fileCode(),
                        file.checksumSha256(), file.sizeBytes(), file.contentType());
                fence.probe(() -> templateValidator.validatePublishedWorkbook(owner.appId(), fileTenant, parent, version, file));
            }
        }
        authorizePublished(original, owner, type);
        var result = projectPublishedSelection(owner, type, resourceId, versionId, source, query, workbook, handler);
        return result;
    }

    /** Database and deployed-code fences only: no provider, connection, schema or object-store I/O. */
    public void lockPublishedSelection(SecurityContext original, ExchangePublishedSelection selected, Long consumingTenantId, boolean enabledIntent) {
        lockPublishedSelection(original, selected, consumingTenantId, enabledIntent, SelectionPhase.CURRENT_USE);
    }

    private void lockPublishedSelection(SecurityContext original, ExchangePublishedSelection selected,
            Long consumingTenantId, boolean enabledIntent, SelectionPhase phase) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_FINALIZATION_TRANSACTION_REQUIRED");
        authorizePublished(original, selected.owner(), selected.type());
        if (selected.dataSource() != null) {
            var target = selected.dataSource();
            lockOwned(target.owner(), ExchangeResourceType.DATA_SOURCE, target.resourceId());
            var configuration = selected.type() != ExchangeResourceType.DATA_SOURCE && enabledIntent
                    ? phase == SelectionPhase.CURRENT_USE
                        ? configurations.lockInstallationBinding(original, target.owner(), target.configurationRevisionId(), target.versionId(), consumingTenantId)
                        : configurations.lockOwnedPublishedConsumptionBinding(original, target.owner(), target.configurationRevisionId(), target.versionId(), target.contentDigest(), consumingTenantId)
                    : configurations.lockOwnedPublishedBinding(original, target.owner(), target.configurationRevisionId(), target.versionId(), target.contentDigest());
            requireConfiguration(target, configuration);
        }
        if (selected.query() != null) {
            var target = selected.query();
            var version = queryVersion(target.owner(), target.versionId());
            if (!version.queryId().equals(target.resourceId()) || !version.isExecutableWhenPinned()
                    || !version.contentDigest().equals(target.contentDigest())) throw changed();
            var parent = sources.findForAcquisition(original.appId(), version.dataSourceId()).orElseThrow(ExchangeInstallationValidationService::changed);
            var owner = new NativeMetadataOwner(parent.scope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT, original.appId(), parent.tenantId());
            var sourceVersion = sourceVersion(owner, version.dataSourceVersionId());
            var binding = queryBindings.find(original.appId(), target.versionId());
            if (binding.isEmpty() && version.source() != io.saasforge.dataexchange.domain.common.ExchangeConfigSource.CODE) throw changed();
            var revisionId = binding.isPresent() ? binding.orElseThrow().configRevisionId()
                    : configurations.requireExistingPublishedConfiguration(original, owner, sourceVersion.versionId()).id();
            var expectedDigest = binding.isPresent() ? binding.orElseThrow().bindingDigest()
                    : io.saasforge.dataexchange.application.query.QueryVersionBindingService.digest(version.dataSourceVersionId(), revisionId);
            if (!expectedDigest.equals(target.bindingDigest()) || binding.isPresent()
                    && !binding.orElseThrow().dataSourceVersionId().equals(version.dataSourceVersionId())) throw changed();
            if (enabledIntent) {
                if (phase == SelectionPhase.CURRENT_USE)
                    configurations.lockInstallationBinding(original, owner, revisionId, version.dataSourceVersionId(), consumingTenantId);
                else configurations.lockOwnedPublishedConsumptionBinding(original, owner, revisionId, version.dataSourceVersionId(),
                        version.dataSourceVersionDigest(), consumingTenantId);
            } else configurations.lockOwnedPublishedBinding(original, owner, revisionId, version.dataSourceVersionId(), version.dataSourceVersionDigest());
            lockOwned(target.owner(), ExchangeResourceType.QUERY, target.resourceId());
            var lockedQuery = queryVersion(target.owner(), target.versionId());
            if (!lockedQuery.isExecutableWhenPinned() || !lockedQuery.queryId().equals(target.resourceId())
                    || !lockedQuery.contentDigest().equals(target.contentDigest())) throw changed();
            if (enabledIntent && phase == SelectionPhase.CURRENT_USE && !queryParent(target.owner(), target.resourceId()).enabled()) throw changed();
        }
        if (selected.handler() != null && !handlers.contractDigest(selected.handler().code()).equals(selected.handler().contractDigest())) throw changed();
        if (selected.workbook() != null) {
            var expected = selected.workbook();
            var file = files.lockByTemplateVersionRole(expected.tenantId(), expected.appId(), selected.versionId(),
                    ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE).orElseThrow(ExchangeInstallationValidationService::changed);
            if (!expected.fileCode().equals(file.fileCode()) || !expected.checksumSha256().equals(file.checksumSha256())
                    || expected.sizeBytes() != file.sizeBytes() || !expected.contentType().equals(file.contentType())) throw changed();
        }
        lockOwned(selected.owner(), selected.type(), selected.resourceId());
        var actual = refreshPublishedSelection(selected);
        if (!actual.equals(selected)) throw changed();
        if (selected.type() == ExchangeResourceType.QUERY) {
            var version = queryVersion(selected.owner(), selected.versionId());
            if (!version.isExecutableWhenPinned()
                    || !version.dataSourceVersionId().equals(selected.dataSource().versionId())) throw changed();
            publishedQueryBindingDigest(original, selected.owner(), selected.versionId(), selected.dataSource());
        }
    }

    private String publishedQueryBindingDigest(SecurityContext original, NativeMetadataOwner owner, Long versionId,
            ExchangeCandidateBindings.DataSourceTarget source) {
        var version = queryVersion(owner, versionId);
        if (!version.dataSourceId().equals(source.resourceId()) || !version.dataSourceVersionId().equals(source.versionId())
                || !version.dataSourceVersionDigest().equals(source.contentDigest())) throw changed();
        var binding = queryBindings.find(original.appId(), versionId);
        if (binding.isPresent()) {
            var stored = binding.orElseThrow();
            if (!stored.dataSourceVersionId().equals(source.versionId()) || !stored.configRevisionId().equals(source.configurationRevisionId())) throw changed();
            return stored.bindingDigest();
        }
        if (version.source() != io.saasforge.dataexchange.domain.common.ExchangeConfigSource.CODE) throw changed();
        return io.saasforge.dataexchange.application.query.QueryVersionBindingService.digest(source.versionId(), source.configurationRevisionId());
    }

    public ExchangePublishedSelection refreshPublishedSelection(ExchangePublishedSelection selected) {
        return projectPublishedSelection(selected.owner(), selected.type(), selected.resourceId(), selected.versionId(),
                selected.dataSource(), selected.query(), selected.workbook(), selected.handler());
    }

    private ExchangePublishedSelection projectPublishedSelection(NativeMetadataOwner owner, ExchangeResourceType type, Long resourceId, Long versionId,
            ExchangeCandidateBindings.DataSourceTarget source, ExchangeCandidateBindings.QueryTarget query,
            ExchangeCandidateBindings.Workbook workbook, ExchangeCandidateBindings.Handler handler) {
        Object version = switch (type) {
            case DATA_SOURCE -> sourceVersion(owner, versionId);
            case QUERY -> queryVersion(owner, versionId);
            case TEMPLATE -> templateVersion(owner, versionId);
        };
        var digest = switch (type) {
            case DATA_SOURCE -> ((ExchangeDataSourceVersion) version).contentDigest();
            case QUERY -> ((ExchangeQueryVersion) version).contentDigest();
            case TEMPLATE -> ((ExchangeTemplateVersion) version).contentDigest();
        };
        try {
            var json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules()
                    .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
            return new ExchangePublishedSelection(owner, type, resourceId, versionId, digest,
                    ExchangeContentDigest.sha256(ExchangeJsonCanonicalizer.canonicalObject(json.writeValueAsString(version), "nativeVersion")),
                    source, query, workbook, handler);
        } catch (JacksonException failure) { throw new IllegalStateException("EXCHANGE_PUBLISHED_SELECTION_INVALID", failure); }
    }

    private static ExchangeCandidateBindings.DataSourceTarget publishedSourceTarget(NativeMetadataOwner owner,
            ExchangeDataSourceVersion version, DataSourceConfigurationRevision configuration) {
        return new ExchangeCandidateBindings.DataSourceTarget(owner, version.dataSourceId(), version.versionId(), version.contentDigest(),
                configuration.id(), configuration.configurationIdentityDigest(),
                ExchangeContentDigest.sha256(ExchangeJsonCanonicalizer.canonicalObject(configuration.connectionSnapshotJson(), "connectionSnapshot")),
                configuration.currentReference(), null);
    }

    private Long queryResourceId(NativeMetadataOwner templateOwner, Long versionId) {
        var platform = queries.findAppSharedVersion(templateOwner.appId(), versionId);
        if (platform.isPresent()) return platform.orElseThrow().queryId();
        if (templateOwner.tenantId() == null) throw changed();
        return queries.findVersionForManagement(templateOwner.appId(), templateOwner.tenantId(), versionId)
                .orElseThrow(ExchangeInstallationValidationService::changed).queryId();
    }

    private ExchangeDataSourceVersion sourceVersion(NativeMetadataOwner owner, Long versionId) {
        var version = (owner.scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(owner.appId(), versionId)
                : sources.findVersionForManagement(owner.appId(), owner.tenantId(), versionId)).orElseThrow(ExchangeInstallationValidationService::changed);
        var parent = sources.findForAcquisition(owner.appId(), version.dataSourceId()).orElseThrow(ExchangeInstallationValidationService::changed);
        requireOwner(owner, parent.scope(), parent.tenantId());
        return version;
    }

    private ExchangeTemplate templateParent(NativeMetadataOwner owner, Long resourceId) {
        var parent = (owner.scope().equals(MetadataScope.APP) ? templates.findAppShared(owner.appId(), resourceId)
                : templates.findForManagement(owner.appId(), owner.tenantId(), resourceId)).orElseThrow(ExchangeInstallationValidationService::changed);
        requireOwner(owner, parent.scope(), parent.tenantId());
        return parent;
    }

    private ExchangeTemplateVersion templateVersion(NativeMetadataOwner owner, Long versionId) {
        var version = (owner.scope().equals(MetadataScope.APP) ? templates.findAppSharedVersion(owner.appId(), versionId)
                : templates.findVersionForManagement(owner.appId(), owner.tenantId(), versionId)).orElseThrow(ExchangeInstallationValidationService::changed);
        templateParent(owner, version.templateId());
        return version;
    }

    private void lockOwned(NativeMetadataOwner owner, ExchangeResourceType type, Long resourceId) {
        if (!candidates.lockOwnedResource(owner, type, resourceId)) throw changed();
    }

    private void authorizeRestorationProof(SecurityContext original, ExchangeCandidateRef ref) {
        authorize(original, ref);
        ExchangeInstallationChecks.authorize(access, original, ref, switch (ref.type()) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_APPROVE;
            case QUERY -> ExchangePermissionCodes.QUERY_APPROVE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_APPROVE;
        });
    }

    private void authorizePublished(SecurityContext original, NativeMetadataOwner owner, ExchangeResourceType type) {
        if (!original.appId().equals(owner.appId())) throw changed();
        access.requireAllowed(original, owner, switch (type) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_UPDATE;
            case QUERY -> ExchangePermissionCodes.QUERY_UPDATE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_UPDATE;
        });
    }

    /** Stable dependency order: Data Source/config, Query, then Template. Only database and deployed-code facts are read. */
    public void lockPreparedTargets(SecurityContext original, ExchangeInstallationCandidateRepository.Candidate candidate) {
        lockTargets(original, candidate, consumerTenant(original, candidate.ref()), false);
    }

    public void lockTargetsForFinalization(SecurityContext original, ExchangeInstallationCandidateRepository.Candidate candidate) {
        lockTargets(original, candidate, consumerTenant(original, candidate.ref()), true);
    }

    private void lockTargets(SecurityContext original, ExchangeInstallationCandidateRepository.Candidate candidate,
            Long consumingTenantId, boolean publication) {
        if (!TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_FINALIZATION_TRANSACTION_REQUIRED");
        authorize(original, candidate.ref());
        var selected = candidate.bindings();
        if (selected.dataSource() != null) lockDataSource(original, candidate, selected.dataSource(), consumingTenantId, publication);
        if (selected.query() != null) {
            var target = selected.query();
            var version = queryVersion(target.owner(), target.versionId());
            if ((!version.isExecutableWhenPinned() && (publication || target.candidate() == null || version.status() != ExchangeVersionStatus.SEALED))
                    || !target.resourceId().equals(version.queryId())
                    || !target.contentDigest().equals(version.contentDigest())) throw changed();
            if (target.candidate() != null) {
                var provider = candidates.find(target.candidate()).orElseThrow(ExchangeInstallationValidationService::changed);
                if (!provider.contentDigest().equals(target.contentDigest()) || !provider.bindingDigest().equals(target.bindingDigest())) throw changed();
                lockTargets(original, provider, consumingTenantId, publication);
            } else {
                access.requireAllowed(original, target.owner(), ExchangePermissionCodes.QUERY_READ);
                var binding = queryBindings.find(original.appId(), target.versionId()).orElseThrow(ExchangeInstallationValidationService::changed);
                if (!binding.bindingDigest().equals(target.bindingDigest()) || !binding.dataSourceVersionId().equals(version.dataSourceVersionId())) throw changed();
                var source = sources.findForAcquisition(original.appId(), version.dataSourceId()).orElseThrow(ExchangeInstallationValidationService::changed);
                var owner = new NativeMetadataOwner(source.scope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT, original.appId(), source.tenantId());
                lockHead(original, candidate.ref(), owner, ExchangeResourceType.DATA_SOURCE,
                        source.dataSourceId(), version.dataSourceVersionId());
                configurations.lockInstallationBinding(original, owner, binding.configRevisionId(), version.dataSourceVersionId(),
                        consumingTenantId);
                lockHead(original, candidate.ref(), target.owner(), ExchangeResourceType.QUERY,
                        target.resourceId(), target.versionId());
            }
            if (target.candidate() != null) {
                var provider = candidates.lock(target.candidate()).orElseThrow(ExchangeInstallationValidationService::changed);
                if (publication && provider.status() != ExchangeVersionStatus.PUBLISHED) throw changed();
                requireProvider(provider);
                if (selected.enabledIntent() && provider.status() == ExchangeVersionStatus.SEALED && !provider.bindings().enabledIntent()) throw changed();
                if (selected.enabledIntent() && provider.status() == ExchangeVersionStatus.PUBLISHED
                        && !queryParent(target.owner(), target.resourceId()).enabled()) throw changed();
            } else if (selected.enabledIntent() && !queryParent(target.owner(), target.resourceId()).enabled()) throw changed();
        }
        if (selected.handler() != null && !handlers.contractDigest(selected.handler().code()).equals(selected.handler().contractDigest()))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_HANDLER_CONTRACT_CHANGED");
        if (selected.workbook() != null) {
            var expected = selected.workbook();
            var actual = files.lockByTemplateVersionRole(expected.tenantId(), expected.appId(), candidate.ref().versionId(),
                    ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE).orElseThrow(ExchangeInstallationValidationService::changed);
            if (!expected.fileCode().equals(actual.fileCode()) || !expected.checksumSha256().equals(actual.checksumSha256())
                    || expected.sizeBytes() != actual.sizeBytes() || !expected.contentType().equals(actual.contentType())) throw changed();
        }
        candidates.lockHead(candidate.ref()).orElseThrow(ExchangeInstallationValidationService::changed);
        var current = candidates.lock(candidate.ref()).orElseThrow(ExchangeInstallationValidationService::changed);
        if (!current.subjectDigest().equals(candidate.subjectDigest())) throw changed();
    }

    private void lockDataSource(SecurityContext original, ExchangeInstallationCandidateRepository.Candidate consumer,
            ExchangeCandidateBindings.DataSourceTarget target, Long consumingTenantId, boolean publication) {
        lockHead(original, consumer.ref(), target.owner(), ExchangeResourceType.DATA_SOURCE,
                target.resourceId(), target.versionId());
        DataSourceConfigurationRevision configuration;
        if (target.candidate() != null) {
            authorize(original, target.candidate());
            var provider = candidates.lock(target.candidate()).orElseThrow(ExchangeInstallationValidationService::changed);
            if (!provider.bindings().dataSource().equals(target)) throw changed();
            requireProvider(provider);
            if (!consumer.ref().equals(target.candidate()) && publication && provider.status() != ExchangeVersionStatus.PUBLISHED) throw changed();
            configuration = configurations.lockCandidateInstallationBinding(original, target.owner(), target.configurationRevisionId(),
                    target.versionId(), target.contentDigest());
            if (!consumer.ref().equals(target.candidate()) && consumer.bindings().enabledIntent()) {
                if (provider.status() == ExchangeVersionStatus.SEALED) {
                    requireFutureConsumption(target, provider, consumingTenantId);
                    configurations.lockCandidateConsumptionBinding(original, target.owner(), target.configurationRevisionId(),
                            target.versionId(), target.contentDigest(), consumingTenantId);
                }
                else configurations.lockInstallationBinding(original, target.owner(), target.configurationRevisionId(), target.versionId(), consumingTenantId);
            }
        } else {
            configuration = configurations.lockInstallationBinding(original, target.owner(), target.configurationRevisionId(),
                    target.versionId(), consumingTenantId);
        }
        requireConfiguration(target, configuration);
    }

    private void lockHead(SecurityContext original, ExchangeCandidateRef consumer, NativeMetadataOwner owner,
            ExchangeResourceType type, Long resourceId, Long versionId) {
        if (!original.appId().equals(owner.appId())) throw changed();
        lockOwned(owner, type, resourceId);
    }

    private static Long consumerTenant(SecurityContext original, ExchangeCandidateRef ref) {
        return ref.owner().tenantId() == null ? original.tenantId() : ref.owner().tenantId();
    }

    private void validateQuery(SecurityContext original, ExchangeInstallationCandidateRepository.Candidate candidate, Long consumingTenantId, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        var ref = candidate.ref();
        var version = queryVersion(ref.owner(), ref.versionId());
        if (!version.queryId().equals(ref.resourceId()) || !version.contentDigest().equals(candidate.contentDigest())) throw changed();
        var target = dataSource(original, candidate.bindings().dataSource(), consumingTenantId);
        validateQueryTarget(original, version, target, consumingTenantId, fence);
    }

    private void validateQueryTarget(SecurityContext original, ExchangeQueryVersion version, Target target, Long consumerTenant, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        if (!version.dataSourceId().equals(target.source().dataSourceId())
                || !version.dataSourceVersionId().equals(target.version().versionId())
                || !version.dataSourceVersionDigest().equals(target.version().contentDigest())) throw changed();
        if (!safety.validate(new SqlValidationRequest(version.sql(), version.dataScope(), target.version(),
                version.outputSchemaJson(), version.securityScopeContract(), null)).valid())
            throw new IllegalStateException("EXCHANGE_INSTALLATION_SQL_SAFETY_REJECTED");
        var inferred = fence.probe(() -> schemas.inferPrepared(new SqlOutputSchemaInferenceRequest(original.appId(), version.sql(),
                version.dataScope(), target.version(), consumerTenant), connections.open(JdbcCredentialExecution.prepare(original, fence, consumerTenant),
                        target.source(), target.version(), target.configuration())));
        if (!QueryOutputSchemaCompatibility.matches(version.outputSchemaJson(), inferred))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_OUTPUT_SCHEMA_MISMATCH");
    }

    private void validateTemplate(SecurityContext original, ExchangeInstallationCandidateRepository.Candidate candidate, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        var ref = candidate.ref();
        var parent = (ref.owner().scope().equals(MetadataScope.APP) ? templates.findAppShared(ref.owner().appId(), ref.resourceId())
                : templates.findForManagement(ref.owner().appId(), ref.owner().tenantId(), ref.resourceId())).orElseThrow(ExchangeInstallationValidationService::changed);
        requireOwner(ref.owner(), parent.scope(), parent.tenantId());
        var version = (ref.owner().scope().equals(MetadataScope.APP) ? templates.findAppSharedVersion(ref.owner().appId(), ref.versionId())
                : templates.findVersionForManagement(ref.owner().appId(), ref.owner().tenantId(), ref.versionId())).orElseThrow(ExchangeInstallationValidationService::changed);
        if (!version.templateId().equals(ref.resourceId()) || !version.contentDigest().equals(candidate.contentDigest())) throw changed();
        var bindings = candidate.bindings();
        if (bindings.query() != null) {
            var selected = bindings.query();
            if (selected.candidate() != null) {
                authorize(original, selected.candidate());
                var query = candidates.find(selected.candidate()).orElseThrow(ExchangeInstallationValidationService::changed);
                requireProvider(query);
                if (!selected.contentDigest().equals(query.contentDigest()) || !selected.bindingDigest().equals(query.bindingDigest())) throw changed();
                validateQuery(original, query, consumerTenant(original, ref), fence);
            } else {
                access.requireAllowed(original, selected.owner(), ExchangePermissionCodes.QUERY_READ);
                var query = queryVersion(selected.owner(), selected.versionId());
                var binding = queryBindings.find(original.appId(), selected.versionId()).orElseThrow(ExchangeInstallationValidationService::changed);
                if (!binding.bindingDigest().equals(selected.bindingDigest())) throw changed();
                if (!query.isExecutableWhenPinned() || !query.queryId().equals(selected.resourceId())
                        || !query.contentDigest().equals(selected.contentDigest())) throw changed();
                var source = sources.findForAcquisition(original.appId(), query.dataSourceId()).orElseThrow(ExchangeInstallationValidationService::changed);
                var owner = new NativeMetadataOwner(source.scope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT, original.appId(), source.tenantId());
                var configuration = configurations.verifyInstallationBinding(original, owner, binding.configRevisionId(), query.dataSourceVersionId(),
                        consumerTenant(original, ref));
                var sourceVersion = (owner.scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(original.appId(), query.dataSourceVersionId())
                        : sources.findVersionForManagement(original.appId(), owner.tenantId(), query.dataSourceVersionId()))
                        .orElseThrow(ExchangeInstallationValidationService::changed);
                validateQueryTarget(original, query, new Target(source, sourceVersion, configuration), consumerTenant(original, ref), fence);
            }
            if (bindings.enabledIntent()) {
                if (selected.candidate() != null) {
                    var provider = candidates.find(selected.candidate()).orElseThrow(ExchangeInstallationValidationService::changed);
                    if (provider.status() == ExchangeVersionStatus.SEALED && !provider.bindings().enabledIntent()) throw changed();
                    if (provider.status() == ExchangeVersionStatus.PUBLISHED && !queryParent(selected.owner(), selected.resourceId()).enabled()) throw changed();
                } else if (!queryParent(selected.owner(), selected.resourceId()).enabled()) throw changed();
            }
        }
        if (bindings.handler() != null && !handlers.contractDigest(bindings.handler().code()).equals(bindings.handler().contractDigest()))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_HANDLER_CONTRACT_CHANGED");
        var workbook = bindings.workbook();
        var expectedFile = workbook == null ? null : files.findByTemplateVersionRole(workbook.tenantId(), workbook.appId(), ref.versionId(),
                ExchangeFileRole.EXCHANGE_TEMPLATE_SOURCE).orElseThrow(() -> new IllegalStateException("EXCHANGE_INSTALLATION_WORKBOOK_BINDING_CHANGED"));
        if (workbook != null && (!workbook.fileCode().equals(expectedFile.fileCode()) || !workbook.checksumSha256().equals(expectedFile.checksumSha256())
                || workbook.sizeBytes() != expectedFile.sizeBytes() || !workbook.contentType().equals(expectedFile.contentType())))
            throw new IllegalStateException("EXCHANGE_INSTALLATION_WORKBOOK_BINDING_CHANGED");
        fence.probe(() -> templateValidator.validateSealedWorkbook(original.appId(), workbook == null ? original.tenantId() : workbook.tenantId(), parent, version, expectedFile));
    }

    private Target dataSource(SecurityContext original, ExchangeCandidateBindings.DataSourceTarget target, Long consumerTenant) {
        DataSourceConfigurationRevision configuration;
        if (target.candidate() != null) {
            authorize(original, target.candidate());
            var provider = candidates.find(target.candidate()).orElseThrow(ExchangeInstallationValidationService::changed);
            requireProvider(provider);
            if (!provider.bindings().dataSource().equals(target)) throw changed();
            configuration = configurations.verifyCandidateInstallationBinding(original, target.owner(), target.configurationRevisionId(), target.versionId(), target.contentDigest());
        } else {
            access.requireAllowed(original, target.owner(), ExchangePermissionCodes.DATA_SOURCE_READ);
            configuration = configurations.verifyInstallationBinding(original, target.owner(), target.configurationRevisionId(), target.versionId(), consumerTenant);
        }
        var parent = sources.findForAcquisition(original.appId(), target.resourceId()).orElseThrow(ExchangeInstallationValidationService::changed);
        requireOwner(target.owner(), parent.scope(), parent.tenantId());
        var version = (target.owner().scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(original.appId(), target.versionId())
                : sources.findVersion(original.appId(), target.owner().tenantId(), target.versionId())).orElseThrow(ExchangeInstallationValidationService::changed);
        if (!version.dataSourceId().equals(target.resourceId()) || !version.contentDigest().equals(target.contentDigest())) throw changed();
        requireConfiguration(target, configuration);
        return new Target(parent, version, configuration);
    }

    private static void requireProvider(ExchangeInstallationCandidateRepository.Candidate provider) {
        if (provider.status() != ExchangeVersionStatus.SEALED
                && provider.status() != ExchangeVersionStatus.PUBLISHED) throw changed();
    }

    private void requireFutureConsumption(ExchangeCandidateBindings.DataSourceTarget target,
            ExchangeInstallationCandidateRepository.Candidate provider, Long consumingTenantId) {
        if (!provider.bindings().enabledIntent()
                || target.owner().tenantId() != null && !target.owner().tenantId().equals(consumingTenantId)
                || target.owner().tenantId() == null && !sources.hasActiveGrant(target.owner().appId(), target.resourceId(), consumingTenantId))
            throw changed();
    }

    private static void requireConfiguration(ExchangeCandidateBindings.DataSourceTarget target, DataSourceConfigurationRevision configuration) {
        if (!configuration.dataSourceId().equals(target.resourceId()) || !configuration.dataSourceVersionId().equals(target.versionId())
                || !configuration.dataSourceVersionDigest().equals(target.contentDigest()) || configuration.revoked()
                || !configuration.configurationIdentityDigest().equals(target.configurationIdentityDigest())
                || configuration.currentReference() != target.currentReference()
                || !ExchangeContentDigest.sha256(ExchangeJsonCanonicalizer.canonicalObject(configuration.connectionSnapshotJson(), "connectionSnapshot"))
                    .equals(target.connectionSnapshotDigest())) throw changed();
    }

    private ExchangeQuery queryParent(NativeMetadataOwner owner, Long resourceId) {
        var parent = (owner.scope().equals(MetadataScope.APP) ? queries.findAppShared(owner.appId(), resourceId)
                : queries.findForManagement(owner.appId(), owner.tenantId(), resourceId)).orElseThrow(ExchangeInstallationValidationService::changed);
        requireOwner(owner, parent.scope(), parent.tenantId());
        return parent;
    }

    private ExchangeQueryVersion queryVersion(NativeMetadataOwner owner, Long versionId) {
        var version = (owner.scope().equals(MetadataScope.APP) ? queries.findAppSharedVersion(owner.appId(), versionId)
                : queries.findVersionForManagement(owner.appId(), owner.tenantId(), versionId)).orElseThrow(ExchangeInstallationValidationService::changed);
        queryParent(owner, version.queryId());
        return version;
    }

    private void authorize(SecurityContext original, ExchangeCandidateRef ref) {
        var permission = switch (ref.type()) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_UPDATE;
            case QUERY -> ExchangePermissionCodes.QUERY_UPDATE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_UPDATE;
        };
        ExchangeInstallationChecks.authorize(access, original, ref, permission);
    }

    private static void requireOwner(NativeMetadataOwner owner, MetadataScope scope, Long tenant) {
        if (owner.scope().equals(MetadataScope.APP) && scope != MetadataScope.APP
                || owner.scope().equals(MetadataScope.TENANT) && (scope != MetadataScope.TENANT || !Objects.equals(owner.tenantId(), tenant))) throw changed();
    }
    private static IllegalStateException changed() { return new IllegalStateException("EXCHANGE_INSTALLATION_TARGET_BINDING_CHANGED"); }
    private enum SelectionPhase { CURRENT_USE, RESTORATION_PREPARATION }
    private record Target(ExchangeDataSource source, ExchangeDataSourceVersion version, DataSourceConfigurationRevision configuration) { }
    public record Validation(ExchangeCandidateRef ref, String subjectDigest,
            @JsonSerialize(using = ToStringSerializer.class) Long validatedBy,
            Instant validatedAt, Instant expiresAt) {
        public Validation {
            Objects.requireNonNull(ref); ExchangeContentDigest.requireLowercaseSha256(subjectDigest, "subjectDigest");
            ExchangeCandidateRef.positive(validatedBy, "validatedBy"); Objects.requireNonNull(validatedAt); Objects.requireNonNull(expiresAt);
            if (!expiresAt.isAfter(validatedAt) || expiresAt.isAfter(validatedAt.plusSeconds(600)))
                throw new IllegalArgumentException("EXCHANGE_INSTALLATION_VALIDATION_EXPIRY_INVALID");
        }
    }
}
