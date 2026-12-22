package io.saasforge.dataexchange.application.release;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.common.ExchangeResourceType;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeInstallationCandidateRepository.Candidate;
import io.saasforge.dataexchange.application.port.ExchangeQueryRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateRepository;
import io.saasforge.dataexchange.application.port.ExchangeTemplateDefinitionValidator;
import io.saasforge.dataexchange.application.port.ExchangeInstallationWorkbookSource;
import io.saasforge.dataexchange.application.importing.ImportHandlerRegistry;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.domain.common.ExchangeConfigSource;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.query.ExchangeQuery;
import io.saasforge.dataexchange.domain.query.ExchangeQueryVersion;
import io.saasforge.dataexchange.domain.template.ExchangeTemplate;
import io.saasforge.dataexchange.domain.template.ExchangeTemplateVersion;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/** Owned preparation never publishes, edits an author version or changes an existing runtime head. */
public final class ExchangeInstallationPreparationService {
    private final ExchangeDataSourceRepository sources;
    private final ExchangeQueryRepository queries;
    private final ExchangeTemplateRepository templates;
    private final ExchangeTemplateDefinitionValidator templateValidator;
    private final ImportHandlerRegistry handlers;
    private final ExchangeInstallationCandidateRepository candidates;
    private final DataSourceConfigurationRevisionService configurations;
    private final ExchangeInstallationValidationService validation;
    private final ExchangeDataSourceCandidateFactory sourceFactory = new ExchangeDataSourceCandidateFactory();
    private final MetadataOwnerAuthorizationPort access;
    private final TransactionOperations transactions;
    private final LongSupplier ids;
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules().build();

    public ExchangeInstallationPreparationService(ExchangeDataSourceRepository sources, ExchangeQueryRepository queries,
            ExchangeTemplateRepository templates, ExchangeTemplateDefinitionValidator templateValidator, ImportHandlerRegistry handlers,
            ExchangeInstallationCandidateRepository candidates, DataSourceConfigurationRevisionService configurations,
            ExchangeInstallationValidationService validation, MetadataOwnerAuthorizationPort access,
            TransactionOperations transactions, LongSupplier ids) {
        this.sources = Objects.requireNonNull(sources);
        this.queries = Objects.requireNonNull(queries);
        this.templates = Objects.requireNonNull(templates);
        this.templateValidator = Objects.requireNonNull(templateValidator);
        this.handlers = Objects.requireNonNull(handlers);
        this.candidates = Objects.requireNonNull(candidates);
        this.configurations = Objects.requireNonNull(configurations);
        this.validation = Objects.requireNonNull(validation);
        this.access = Objects.requireNonNull(access);
        this.transactions = Objects.requireNonNull(transactions);
        this.ids = Objects.requireNonNull(ids);
    }

    public Candidate prepareDataSource(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference installation,
            String stepKey, ExchangePortableContent.DataSource content, ExchangeCandidateBindings.DataSourceTarget target, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        requireOutsideTransaction();
        authorize(original, owner, ExchangeResourceType.DATA_SOURCE);
        requireOnline(content.source());
        if (target.candidate() != null) throw failure("CONFIGURATION_TEMPLATE_MUST_BE_PUBLISHED");
        var configuration = configurations.verifyInstallationBinding(original, target.owner(), target.configurationRevisionId(),
                target.versionId(), consumerTenant(original, owner));
        requireTarget(target, configuration);
        var targetVersion = sources.findExactVersion(target.owner().appId(), target.owner().tenantId(), target.resourceId(), target.versionId())
                .filter(value -> value.contentDigest().equals(target.contentDigest())).orElseThrow(() -> failure("TARGET_CHANGED"));
        String input = input(content, target);
        var previous = previous(original, owner, ExchangeResourceType.DATA_SOURCE, installation, stepKey, input);
        if (previous != null) return checked(original, previous, fence);
        var allocation = allocateSource(original, owner, installation, stepKey, content.parent().resourceCode(), fence);
        var parent = sources.findForAcquisition(owner.appId(), allocation.ref().resourceId()).orElseThrow(() -> failure("TARGET_CHANGED"));
        var version = sourceFactory.createOnline(owner, parent, allocation.ref().versionId(), allocation.revisionNo(), content,
                targetVersion, new SecretContext(target.resourceId(), target.versionId(), target.owner().asMetadataOwner()),
                original.actor().actorId(), allocation.createdAt()).seal();
        var preparedConfiguration = configurations.prepareInstallationConfiguration(original, owner, version,
                targetVersion, configuration);
        var binding = new ExchangeCandidateBindings(allocation.ref(), content.parent().enabled(), new ExchangeCandidateBindings.DataSourceTarget(
                owner, parent.dataSourceId(), version.versionId(), version.contentDigest(), preparedConfiguration.id(),
                preparedConfiguration.configurationIdentityDigest(), snapshotDigest(preparedConfiguration),
                preparedConfiguration.currentReference(), allocation.ref()), null, null, null);
        // A target re-read and all physical validation remain outside this short seal transaction.
        requireTarget(target, configurations.verifyInstallationBinding(original, target.owner(), target.configurationRevisionId(),
                target.versionId(), consumerTenant(original, owner)));
        var sealed = Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authorize(original, owner, ExchangeResourceType.DATA_SOURCE);
            var concurrent = previous(original, owner, ExchangeResourceType.DATA_SOURCE, installation, stepKey, input);
            if (concurrent != null) return concurrent;
            requireAllocation(allocation);
            candidates.seal(allocation.ref(), version, binding, original.actor().actorId(), candidates.validationTime());
            configurations.storeInstallationConfiguration(original, owner, preparedConfiguration, configuration,
                    consumerTenant(original, owner));
            candidates.recordPreparation(ExchangePreparationInput.create(allocation.ref(), input));
            return candidates.find(allocation.ref()).orElseThrow(() -> failure("TARGET_CHANGED"));
        }));
        return checked(original, sealed, fence);
    }

    public Candidate prepareQuery(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference installation,
            String stepKey, ExchangePortableContent.Query content, ExchangeCandidateBindings.DataSourceTarget target, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        requireOutsideTransaction();
        authorize(original, owner, ExchangeResourceType.QUERY);
        requireOnline(content.source());
        String input = input(content, target);
        var previous = previous(original, owner, ExchangeResourceType.QUERY, installation, stepKey, input);
        if (previous != null) return checked(original, previous, fence);
        var sealed = Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authorize(original, owner, ExchangeResourceType.QUERY);
            var parent = queries.findOwnedByCode(owner, content.parent().resourceCode()).orElseGet(() -> {
                var now = candidates.validationTime();
                var created = ExchangeQuery.create(ids.getAsLong(), owner.appId(), content.parent().resourceCode(), scope(owner), owner.tenantId(), now).disable(now);
                queries.saveQuery(owner.appId(), created);
                return created;
            });
            var ref = new ExchangeCandidateRef(owner, ExchangeResourceType.QUERY, parent.queryId(), ids.getAsLong(), installation, original.tenantId(), stepKey);
            var head = candidates.lockHead(ref).orElseThrow(() -> failure("TARGET_CHANGED"));
            var concurrent = previous(original, owner, ExchangeResourceType.QUERY, installation, stepKey, input);
            if (concurrent != null) return concurrent;
            requireOnlineOwnership(head);
            var now = candidates.validationTime();
            var version = ExchangeQueryVersion.draft(ref.versionId(), parent.queryId(), queries.nextVersionNo(owner.appId(), parent.queryId()),
                    content.source(), content.sql(), content.dataScope(), target.resourceId(), target.versionId(), target.contentDigest(),
                    content.securityContract(), content.parameterSchemaJson(), content.outputSchemaJson(), content.maxRows(), content.timeoutSeconds(),
                    original.actor().actorId(), now).seal();
            var bindings = new ExchangeCandidateBindings(ref, content.parent().enabled(), target, null, null, null);
            candidates.seal(ref, version, bindings, original.actor().actorId(), now);
            candidates.recordPreparation(ExchangePreparationInput.create(ref, input));
            return candidates.find(ref).orElseThrow(() -> failure("TARGET_CHANGED"));
        }));
        return checked(original, sealed, fence);
    }

    private Allocation allocateSource(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference installation,
            String stepKey, String code, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        return Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authorize(original, owner, ExchangeResourceType.DATA_SOURCE);
            var now = candidates.validationTime();
            var parent = sources.findOwnedByCode(owner, code).orElseGet(() -> {
                var created = ExchangeDataSource.create(ids.getAsLong(), owner.appId(), code, scope(owner), owner.tenantId(), now).disable(now);
                sources.saveDataSource(owner.appId(), created);
                return created;
            });
            var ref = new ExchangeCandidateRef(owner, ExchangeResourceType.DATA_SOURCE, parent.dataSourceId(), ids.getAsLong(), installation, original.tenantId(), stepKey);
            var head = candidates.lockHead(ref).orElseThrow(() -> failure("TARGET_CHANGED"));
            requireOnlineOwnership(head);
            return new Allocation(ref, sources.nextVersionNo(owner.appId(), parent.dataSourceId()), now, head);
        }));
    }

    public Candidate prepareTemplate(SecurityContext original, NativeMetadataOwner owner, NativeInstallationReference installation,
            String stepKey, ExchangePortableContent.Template content, ExchangeCandidateBindings.QueryTarget query,
            ExchangeInstallationWorkbookSource workbook, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        requireOutsideTransaction();
        authorize(original, owner, ExchangeResourceType.TEMPLATE);
        requireOnline(content.source());
        var descriptor = workbook == null ? null : workbook.descriptor();
        if ((content.query() == null) != (query == null) || (content.attachmentLogicalKey() == null) != (descriptor == null)
                || descriptor != null && (!content.attachmentLogicalKey().equals(descriptor.logicalKey())
                    || !owner.appId().equals(descriptor.appId()) || !consumerTenant(original, owner).equals(descriptor.tenantId())))
            throw failure("INPUT_DEPENDENCY_MISMATCH");
        var handler = content.importHandlerCode() == null ? null : new ExchangeCandidateBindings.Handler(
                content.importHandlerCode(), handlers.contractDigest(content.importHandlerCode()));
        String input = input(content, new TemplateTargets(query, descriptor, handler));
        var previous = previous(original, owner, ExchangeResourceType.TEMPLATE, installation, stepKey, input);
        if (previous != null) return checked(original, previous, fence);
        var allocation = Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authorize(original, owner, ExchangeResourceType.TEMPLATE);
            var now = candidates.validationTime();
            var parent = templates.findOwnedByCode(owner, content.parent().resourceCode()).orElseGet(() -> {
                var created = ExchangeTemplate.create(ids.getAsLong(), owner.appId(), content.parent().resourceCode(), content.direction(), scope(owner), owner.tenantId(), now).disable(now);
                templates.saveTemplate(owner.appId(), created);
                return created;
            });
            if (parent.direction() != content.direction()) throw failure("RESOURCE_DIRECTION_CONFLICT");
            var ref = new ExchangeCandidateRef(owner, ExchangeResourceType.TEMPLATE, parent.templateId(), ids.getAsLong(), installation, original.tenantId(), stepKey);
            var head = candidates.lockHead(ref).orElseThrow(() -> failure("TARGET_CHANGED"));
            requireOnlineOwnership(head);
            if (descriptor != null) {
                var reservedAt = candidates.validationTime();
                candidates.reserveWorkbook(new ExchangeWorkbookReservation(ref, original.actor().actorId(), reservedAt, reservedAt.plusSeconds(600)));
            }
            return new Allocation(ref, templates.nextVersionNo(owner.appId(), parent.templateId()), now, head);
        }));
        var parent = (owner.scope().equals(MetadataScope.APP) ? templates.findAppShared(owner.appId(), allocation.ref().resourceId())
                : templates.findForManagement(owner.appId(), owner.tenantId(), allocation.ref().resourceId())).orElseThrow(() -> failure("TARGET_CHANGED"));
        var draft = ExchangeTemplateVersion.draft(allocation.ref().versionId(), parent.templateId(), allocation.revisionNo(), content.source(),
                content.processingMode(), descriptor == null ? null : descriptor.fileCode(), query == null ? null : query.versionId(), content.importHandlerCode(),
                content.importCommitMode(), content.importExecutionMode(), content.definitionJson(), content.maxRows(), content.timeoutSeconds(),
                original.actor().actorId(), allocation.createdAt());
        var archived = fence.probe(() -> templateValidator.prepareInstallationWorkbook(original, consumerTenant(original, owner), parent, draft, workbook));
        var version = (archived == null ? draft : draft.replaceTemplateFile(archived.fileCode(), original.actor().actorId(), candidates.validationTime())).seal();
        var frozenFile = archived == null ? null : new ExchangeCandidateBindings.Workbook(owner.appId(), consumerTenant(original, owner),
                archived.fileCode(), archived.checksumSha256(), archived.sizeBytes(), archived.contentType());
        var bindings = new ExchangeCandidateBindings(allocation.ref(), content.parent().enabled(), null, query, frozenFile, handler);
        var sealed = Objects.requireNonNull(transactions.execute(status -> {
            fence.requireCurrent(true);
            authorize(original, owner, ExchangeResourceType.TEMPLATE);
            var concurrent = previous(original, owner, ExchangeResourceType.TEMPLATE, installation, stepKey, input);
            if (concurrent != null) return concurrent;
            requireAllocation(allocation);
            candidates.seal(allocation.ref(), version, bindings, original.actor().actorId(), candidates.validationTime());
            candidates.recordPreparation(ExchangePreparationInput.create(allocation.ref(), input));
            return candidates.find(allocation.ref()).orElseThrow(() -> failure("TARGET_CHANGED"));
        }));
        return checked(original, sealed, fence);
    }

    private Candidate previous(SecurityContext original, NativeMetadataOwner owner, ExchangeResourceType type,
            NativeInstallationReference installation, String stepKey, String input) {
        var previous = candidates.findPreparation(owner, type, installation, original.tenantId(), stepKey);
        if (previous.isEmpty()) return null;
        if (!previous.get().inputJson().equals(input)) throw failure("RETRY_INPUT_CHANGED");
        var found = candidates.find(previous.get().ref());
        return ExchangeInstallationChecks.selected(found, found.orElseThrow(() -> failure("TARGET_CHANGED")).subjectDigest());
    }

    private Candidate checked(SecurityContext original, Candidate candidate, io.saasforge.metadata.installation.NativeExecutionFence fence) {
        validation.validate(original, candidate.ref(), candidate.subjectDigest(), fence);
        return candidates.find(candidate.ref()).orElseThrow(() -> failure("TARGET_CHANGED"));
    }

    private void requireAllocation(Allocation allocation) {
        if (!candidates.lockHead(allocation.ref()).filter(allocation.head()::equals).isPresent()) throw failure("TARGET_CHANGED");
    }

    private void authorize(SecurityContext original, NativeMetadataOwner owner, ExchangeResourceType type) {
        ExchangeInstallationChecks.authorizeOwner(access, original, owner, switch (type) {
            case DATA_SOURCE -> ExchangePermissionCodes.DATA_SOURCE_UPDATE;
            case QUERY -> ExchangePermissionCodes.QUERY_UPDATE;
            case TEMPLATE -> ExchangePermissionCodes.TEMPLATE_UPDATE;
        });
    }

    private String input(Object content, Object target) {
        try { return ExchangeJsonCanonicalizer.canonicalObject(json.writeValueAsString(Map.of("content", content, "target", target)), "inputJson"); }
        catch (JacksonException failure) { throw new IllegalArgumentException("EXCHANGE_INSTALLATION_INPUT_INVALID", failure); }
    }

    private static void requireTarget(ExchangeCandidateBindings.DataSourceTarget expected, DataSourceConfigurationRevision actual) {
        if (!expected.resourceId().equals(actual.dataSourceId()) || !expected.versionId().equals(actual.dataSourceVersionId())
                || !expected.contentDigest().equals(actual.dataSourceVersionDigest()) || !expected.configurationIdentityDigest().equals(actual.configurationIdentityDigest())
                || !expected.connectionSnapshotDigest().equals(snapshotDigest(actual)) || expected.currentReference() != actual.currentReference() || actual.revoked())
            throw failure("TARGET_CHANGED");
    }

    private static String snapshotDigest(DataSourceConfigurationRevision revision) {
        return ExchangeContentDigest.sha256(ExchangeJsonCanonicalizer.canonicalObject(revision.connectionSnapshotJson(), "connectionSnapshot"));
    }

    private static MetadataScope scope(NativeMetadataOwner owner) {
        return owner.scope().equals(MetadataScope.APP) ? MetadataScope.APP : MetadataScope.TENANT;
    }

    private static Long consumerTenant(SecurityContext original, NativeMetadataOwner owner) {
        return owner.tenantId() == null ? original.tenantId() : owner.tenantId();
    }

    private static void requireOnline(ExchangeConfigSource source) {
        if (source != ExchangeConfigSource.ONLINE) throw failure("CODE_REQUIRES_REGISTERED_TARGET");
    }

    private static void requireOnlineOwnership(ExchangeInstallationFinalizer.Head head) {
        if (head.codeOwned()) throw failure("CODE_OWNERSHIP_CONFLICT");
    }

    private static void requireOutsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) throw failure("PREPARATION_IN_TRANSACTION");
    }

    private static IllegalStateException failure(String reason) { return new IllegalStateException("EXCHANGE_INSTALLATION_" + reason); }
    private record Allocation(ExchangeCandidateRef ref, int revisionNo, Instant createdAt, ExchangeInstallationFinalizer.Head head) { }
    private record TemplateTargets(ExchangeCandidateBindings.QueryTarget query, ExchangeInstallationWorkbookSource.Descriptor workbook,
                                   ExchangeCandidateBindings.Handler handler) { }
}
