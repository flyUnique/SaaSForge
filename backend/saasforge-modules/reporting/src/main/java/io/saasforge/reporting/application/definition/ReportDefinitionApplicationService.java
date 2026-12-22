package io.saasforge.reporting.application.definition;

import io.saasforge.reporting.application.common.ReportAccessPolicy;
import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingPermissionCodes;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.compilation.ReportCompiler;
import io.saasforge.reporting.application.compilation.ReportDigestService;
import io.saasforge.reporting.application.port.ReportDefinitionRepository;
import io.saasforge.reporting.application.port.ReportPlanCache;
import io.saasforge.reporting.application.port.ReportPlanCacheKey;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.metadatarelease.core.routing.RouteModels.Mode;
import io.saasforge.metadatarelease.core.routing.RouteModels.Origin;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;

import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportNativePublicationRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.security.SecurityContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class ReportDefinitionApplicationService {

    private final ReportAccessPolicy accessPolicy;
    private final ReportDefinitionRepository definitions;
    private final ReportVersionRepository versions;
    private final ReportVersionDependencyRepository dependencies;
    private final ReportNativePublicationRepository nativePublications;
    private final ReportCompiler compiler;
    private final ReportCanonicalJson canonicalJson;
    private final ReportDigestService digests;
    private final ReportPlanCache planCache;
    private final TransactionOperations transactions;
    private final Clock clock;
    private final LongSupplier ids;
    private final Supplier<RouteService> routes;

    public ReportDefinitionApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportVersionDependencyRepository dependencies,
            ReportNativePublicationRepository nativePublications,
            ReportCompiler compiler,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests,
            ReportPlanCache planCache,
            TransactionOperations transactions,
            Clock clock,
            LongSupplier ids
    ) {
        this(accessPolicy, definitions, versions, dependencies, nativePublications, compiler, canonicalJson, digests,
                planCache, transactions, clock, ids, () -> null);
    }

    public ReportDefinitionApplicationService(
            ReportAccessPolicy accessPolicy,
            ReportDefinitionRepository definitions,
            ReportVersionRepository versions,
            ReportVersionDependencyRepository dependencies,
            ReportNativePublicationRepository nativePublications,
            ReportCompiler compiler,
            ReportCanonicalJson canonicalJson,
            ReportDigestService digests,
            ReportPlanCache planCache,
            TransactionOperations transactions,
            Clock clock,
            LongSupplier ids,
            Supplier<RouteService> routes
    ) {
        this.accessPolicy = Objects.requireNonNull(accessPolicy, "accessPolicy");
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.versions = Objects.requireNonNull(versions, "versions");
        this.dependencies = Objects.requireNonNull(dependencies, "dependencies");
        this.nativePublications = Objects.requireNonNull(nativePublications, "nativePublications");
        this.compiler = Objects.requireNonNull(compiler, "compiler");
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
        this.digests = Objects.requireNonNull(digests, "digests");
        this.planCache = Objects.requireNonNull(planCache, "planCache");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.ids = Objects.requireNonNull(ids, "ids");
        this.routes = Objects.requireNonNull(routes, "routes");
    }

    public ReportDefinitionPage page(SecurityContext context, PageReportsQuery query) {
        authorize(context, ReportingPermissionCodes.DEFINITION_READ);
        Objects.requireNonNull(query, "query");
        return definitions.page(new ReportDefinitionPageQuery(
                context.appId(), query.keyword(), query.enabled(), query.offset(), query.limit()));
    }

    public ReportDefinition create(SecurityContext context, CreateReportCommand command) {
        authorize(context, ReportingPermissionCodes.DEFINITION_WRITE);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        ReportDefinition created = execute(() -> {
            Long definitionId = nextId();
            Long draftId = nextId();
            String digest = definitionDigest(command.definition());
            ReportDefinition definition = ReportDefinition.create(definitionId, context.appId(),
                    requiredText(command.code(), "code"), requiredText(command.name(), "name"),
                    command.description(), draftId, actorId(context), now);
            ReportVersion draft = ReportVersion.draft(draftId, context.appId(), definitionId, 1,
                    command.definition(), digest, actorId(context), now);
            definitions.insert(definition);
            versions.insert(draft);
            return definition;
        });
        return created;
    }

    public ReportDefinition get(SecurityContext context, Long definitionId) {
        authorize(context, ReportingPermissionCodes.DEFINITION_READ);
        return requireDefinition(context, definitionId, false);
    }

    public ReportVersionPage versions(SecurityContext context, VersionsQuery query) {
        authorize(context, ReportingPermissionCodes.DEFINITION_READ);
        Objects.requireNonNull(query, "query");
        requireDefinition(context, query.definitionId(), false);
        return versions.pageByDefinition(context.appId(), query.definitionId(), query.offset(), query.limit());
    }

    public ReportVersion currentDraft(SecurityContext context, Long definitionId) {
        authorize(context, ReportingPermissionCodes.DEFINITION_READ);
        ReportDefinition definition = requireDefinition(context, definitionId, false);
        if (definition.currentDraftVersionId() == null) {
            throw error(ReportingErrorCode.NOT_FOUND);
        }
        return requireCurrentDraft(context, definition);
    }

    public ReportVersion version(SecurityContext context, Long definitionId, Long versionId) {
        authorize(context, ReportingPermissionCodes.DEFINITION_READ);
        ReportDefinition definition = requireDefinition(context, definitionId, false);
        return requireVersion(context, versionId, definition.id());
    }

    public ReportVersion currentPublishedByCode(SecurityContext context, String reportCode) {
        authorize(context, ReportingPermissionCodes.DEFINITION_READ);
        return publishedByCode(context, reportCode);
    }

    /** Runtime callers may pin an executable release without receiving configuration-management permissions. */
    public ReportVersion currentPublishedForExecution(SecurityContext context, String reportCode) {
        return runtimeDefinition(context, reportCode).version();
    }

    public RuntimeDefinition runtimeDefinition(SecurityContext context, String reportCode) {
        accessPolicy.requireRuntime(context, ReportingPermissionCodes.EXECUTION_RUN);
        String code = requiredText(reportCode, "reportCode");
        return execute(() -> {
            RouteService authority=Objects.requireNonNull(routes.get(),"REPORT_ROUTE_AUTHORITY_REQUIRED");
            var identity=ReportExecutionApplicationService.identity(context,code);
            final io.saasforge.metadatarelease.core.routing.RouteModels.ExactVersion selected;
            selected=io.saasforge.reporting.application.common.ReportRouteErrors.selection(()->authority.resolve(context,identity,Mode.FOLLOW,null).version());
            boolean prepared=selected.reference().origin()==Origin.PREPARED;
            Long versionId=Long.valueOf(selected.version());
            ReportVersion version=(prepared ? versions.findInstalled(context.appId(),selected.reference().preparation().installationId(),versionId)
                    : versions.findById(context.appId(),versionId)).orElseThrow(()->error(ReportingErrorCode.RELEASE_UNAVAILABLE));
            if(!context.appId().equals(version.appId()) || !selected.digest().equals(prepared?version.installedDigest():version.currentDefinitionContentDigest())) throw error(ReportingErrorCode.RELEASE_UNAVAILABLE);
            return new RuntimeDefinition(version,authority.managed(context,identity));
        });
    }

    public record RuntimeDefinition(ReportVersion version, boolean managed) {
    }

    private ReportVersion publishedByCode(SecurityContext context, String reportCode) {
        ReportDefinition definition = definitions.findByCode(context.appId(), requiredText(reportCode, "reportCode"))
                .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
        requireCurrentApp(context, definition.appId());
        if (!definition.canExecute()) {
            throw error(ReportingErrorCode.NOT_FOUND);
        }
        ReportVersion published = requireVersion(context, definition.currentPublishedVersionId(), definition.id());
        if (published.status() != ReportVersionStatus.PUBLISHED) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
        return published;
    }

    public ReportVersion saveDraft(SecurityContext context, SaveDraftCommand command) {
        authorize(context, ReportingPermissionCodes.DEFINITION_WRITE);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        ReportVersion saved = execute(() -> {
            ReportDefinition definition = requireLockedActiveDefinition(context, command.definitionId());
            ReportVersion draft = requireCurrentDraft(context, definition);
            requireDraftIdentity(draft, command.draftVersionId(), command.expectedVersionNo());
            ReportVersion replacement = draft.replaceDraft(command.definition(),
                    definitionDigest(command.definition()), actorId(context), now);
            versions.updateDraft(replacement, draft.versionNo());
            return replacement;
        });
        planCache.invalidate(saved.appId(), saved.id());
        return saved;
    }

    public ReportVersion createDraft(SecurityContext context, CreateDraftCommand command) {
        authorize(context, ReportingPermissionCodes.DEFINITION_WRITE);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        ReportVersion created = execute(() -> {
            ReportDefinition definition = requireLockedActiveDefinition(context, command.definitionId());
            requireVersionNo(definition.versionNo(), command.expectedDefinitionVersionNo());
            if (definition.currentDraftVersionId() != null) {
                throw error(ReportingErrorCode.STATE_CONFLICT);
            }
            Long sourceVersionId = command.sourceVersionId() == null
                    ? definition.currentPublishedVersionId()
                    : command.sourceVersionId();
            if (sourceVersionId == null) {
                throw error(ReportingErrorCode.STATE_CONFLICT);
            }
            ReportVersion source = requireVersion(context, sourceVersionId, definition.id());
            if (source.status() != ReportVersionStatus.PUBLISHED
                    && source.status() != ReportVersionStatus.ARCHIVED) {
                throw error(ReportingErrorCode.STATE_CONFLICT);
            }
            int nextRevision = versions.pageByDefinition(context.appId(), definition.id(), 0, 1)
                    .items().stream().mapToInt(ReportVersion::revisionNo).max().orElse(source.revisionNo()) + 1;
            ReportVersion draft = ReportVersion.draft(nextId(), context.appId(), definition.id(), nextRevision,
                    source.payload(), source.currentDefinitionContentDigest(), actorId(context), now);
            versions.insert(draft);
            ReportDefinition withDraft = definition.createDraft(draft.id(), actorId(context), now);
            definitions.updateVersionPointers(withDraft, definition.versionNo());
            return draft;
        });
        return created;
    }

    public ReportVersion validate(SecurityContext context, ValidateReportCommand command) {
        authorize(context, ReportingPermissionCodes.DEFINITION_WRITE);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        ReportVersion validated = execute(() -> {
            ReportDefinition definition = requireLockedActiveDefinition(context, command.definitionId());
            ReportVersion draft = requireCurrentDraft(context, definition);
            requireDraftIdentity(draft, command.draftVersionId(), command.expectedVersionNo());
            ReportCompilationResult compilation = compiler.validate(context, draft.payload());
            ReportVersion result = draft.withValidation(compilation, actorId(context), now);
            versions.saveValidation(result, draft.versionNo());
            return result;
        });
        if (validated.validation().successful()) {
            planCache.put(cacheKey(validated), validated.compiledPlan());
        } else {
            planCache.invalidate(validated.appId(), validated.id());
        }
        return validated;
    }

    public ReportVersion publish(SecurityContext context, PublishReportCommand command) {
        return publish(context, command, null);
    }

    /** Selects a precise native draft while retaining dependency locks and publication CAS. */
    public ReportVersion publishExact(SecurityContext context, Long definitionId, Long draftVersionId,
                                      long expectedDraftVersionNo) {
        requiredId(draftVersionId, "draftVersionId");
        return publish(context, new PublishReportCommand(definitionId, expectedDraftVersionNo), draftVersionId);
    }

    private ReportVersion publish(SecurityContext context, PublishReportCommand command, Long expectedDraftId) {
        authorize(context, ReportingPermissionCodes.DEFINITION_PUBLISH);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        Publication publication = execute(() -> publishInTransaction(context, command, now, expectedDraftId));
        if (publication.previousPublishedVersionId() != null) {
            planCache.invalidate(publication.published().appId(), publication.previousPublishedVersionId());
        }
        planCache.put(cacheKey(publication.published()), publication.published().compiledPlan());
        return publication.published();
    }

    public ReportDefinition archive(SecurityContext context, ArchiveReportCommand command) {
        authorize(context, ReportingPermissionCodes.DEFINITION_PUBLISH);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        ArchiveOutcome outcome = execute(() -> {
            ReportDefinition definition = requireLockedActiveDefinition(context, command.definitionId());
            requireVersionNo(definition.versionNo(), command.expectedDefinitionVersionNo());
            ReportDefinition archived = definition.archive(actorId(context), now);
            definitions.updateMetadata(archived, definition.versionNo());
            return new ArchiveOutcome(archived, definition.currentPublishedVersionId());
        });
        if (outcome.publishedVersionId() != null) {
            planCache.invalidate(outcome.definition().appId(), outcome.publishedVersionId());
        }
        return outcome.definition();
    }

    public ReportDefinition enable(SecurityContext context, EnableReportCommand command) {
        authorize(context, ReportingPermissionCodes.DEFINITION_PUBLISH);
        Objects.requireNonNull(command, "command");
        Instant now = clock.instant();
        ReportDefinition enabled = execute(() -> {
            ReportDefinition snapshot = requireDefinition(context, command.definitionId(), false);
            requireVersionNo(snapshot.versionNo(), command.expectedDefinitionVersionNo());
            if (snapshot.currentPublishedVersionId() != null) {
                ReportVersion published = versions.findById(context.appId(), snapshot.currentPublishedVersionId())
                        .filter(version -> version.reportDefinitionId().equals(snapshot.id())
                                && version.status() == ReportVersionStatus.PUBLISHED)
                        .orElseThrow(() -> error(ReportingErrorCode.STATE_CONFLICT));
                ReportCompilationResult fresh = nativePublications.findSelections(context.appId(), published.id())
                        .map(selected -> compiler.compileSelectedPublication(context, published.payload(), selected))
                        .orElseGet(() -> compiler.compileForPublication(context, published.payload()));
                if (fresh == null || !fresh.valid() || !fresh.compiledPlanDigest().equals(published.compiledPlanDigest())
                        || !fresh.definitionContentDigest().equals(published.currentDefinitionContentDigest())
                        || !fresh.dependencies().equals(published.dependencies())) {
                    throw error(ReportingErrorCode.VALIDATION_FAILURE);
                }
            }
            ReportDefinition definition = definitions.findByIdForUpdate(context.appId(), snapshot.id())
                    .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
            requireCurrentApp(context, definition.appId());
            requireVersionNo(definition.versionNo(), command.expectedDefinitionVersionNo());
            if (!Objects.equals(definition.currentPublishedVersionId(), snapshot.currentPublishedVersionId())) {
                throw error(ReportingErrorCode.OPTIMISTIC_LOCK);
            }
            ReportDefinition restored = definition.enable(actorId(context), now);
            definitions.updateMetadata(restored, definition.versionNo());
            return restored;
        });
        return enabled;
    }

    private Publication publishInTransaction(
            SecurityContext context,
            PublishReportCommand command,
            Instant now,
            Long expectedDraftId
    ) {
        RouteService authority=Objects.requireNonNull(routes.get(),"REPORT_ROUTE_AUTHORITY_REQUIRED");
        ReportDefinition observed=requireDefinition(context,command.definitionId(),false);
        authority.lockRoot(ReportExecutionApplicationService.identity(context,observed.code()));
        ReportDefinition snapshot = requireDefinition(context, command.definitionId(), true);
        RouteService initialSelection = routes.get();
        if (initialSelection != null && initialSelection.managed(context, ReportExecutionApplicationService.identity(context,snapshot.code()))) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "REPORT_MANAGED_RELEASE_REQUIRED");
        }
        ReportVersion snapshotDraft = requireCurrentDraft(context, snapshot);
        if (expectedDraftId != null && !expectedDraftId.equals(snapshotDraft.id())) {
            throw error(ReportingErrorCode.OPTIMISTIC_LOCK);
        }
        compiler.lockPublicationDependencies(context, snapshotDraft.payload());
        ReportDefinition definition = requireLockedActiveDefinition(context, command.definitionId());
        RouteService selectionPort = routes.get();
        if (selectionPort != null && selectionPort.managed(context, ReportExecutionApplicationService.identity(context,definition.code()))) {
            throw new ReportingRuntimeException(
                    ReportingErrorCode.STATE_CONFLICT, "REPORT_MANAGED_RELEASE_REQUIRED");
        }
        ReportVersion draft = requireCurrentDraftForUpdate(context, definition);
        if (!draft.id().equals(snapshotDraft.id()) || draft.versionNo() != snapshotDraft.versionNo()) {
            throw error(ReportingErrorCode.OPTIMISTIC_LOCK);
        }
        requireVersionNo(draft.versionNo(), command.expectedDraftVersionNo());
        if (draft.validation() == null
                || !draft.validation().successful()
                || !draft.currentDefinitionContentDigest().equals(draft.validation().definitionContentDigest())) {
            throw error(ReportingErrorCode.VALIDATION_FAILURE);
        }

        ReportCompilationResult fresh = compiler.compileForPublication(context, draft.payload());
        if (!fresh.valid()) {
            throw error(ReportingErrorCode.VALIDATION_FAILURE);
        }
        if (!sameValidatedCompilation(draft, fresh)) {
            throw error(ReportingErrorCode.DEPENDENCY_CHANGED);
        }

        Long previousPublishedVersionId = definition.currentPublishedVersionId();
        if (previousPublishedVersionId != null && !previousPublishedVersionId.equals(draft.id())) {
            ReportVersion previous = requireVersion(context, previousPublishedVersionId, definition.id());
            if (previous.status() != ReportVersionStatus.PUBLISHED) {
                throw error(ReportingErrorCode.STATE_CONFLICT);
            }
            versions.archive(previous.archive(actorId(context), now), previous.versionNo());
        }

        ReportVersion published = draft.publish(actorId(context), now);
        versions.publish(published, draft.versionNo());
        dependencies.insertPublishedDependencies(published, published.versionNo(), fresh.dependencies(), now);
        ReportDefinition updated = definition.publish(published.id(), actorId(context), now);
        definitions.updateVersionPointers(updated, definition.versionNo());
        return new Publication(published, previousPublishedVersionId);
    }

    private static boolean sameValidatedCompilation(ReportVersion draft, ReportCompilationResult fresh) {
        return Objects.equals(draft.compiledPlan().compilerVersion(), fresh.plan().compilerVersion())
                && Objects.equals(draft.compiledPlanDigest(), fresh.compiledPlanDigest())
                && Objects.equals(draft.currentDefinitionContentDigest(), fresh.definitionContentDigest())
                && Objects.equals(draft.dependencies(), fresh.dependencies());
    }

    private static ReportPlanCacheKey cacheKey(ReportVersion version) {
        return new ReportPlanCacheKey(version.appId(), version.id(), version.compiledPlanDigest());
    }

    private ReportDefinition requireDefinition(SecurityContext context, Long definitionId, boolean active) {
        ReportDefinition definition = definitions.findById(context.appId(), requiredId(definitionId, "definitionId"))
                .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
        requireCurrentApp(context, definition.appId());
        if (active && !definition.enabled()) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
        return definition;
    }

    private ReportDefinition requireLockedActiveDefinition(SecurityContext context, Long definitionId) {
        ReportDefinition definition = definitions.findByIdForUpdate(
                        context.appId(), requiredId(definitionId, "definitionId"))
                .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
        requireCurrentApp(context, definition.appId());
        if (!definition.enabled()) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
        return definition;
    }

    private ReportVersion requireCurrentDraft(SecurityContext context, ReportDefinition definition) {
        ReportVersion draft = versions.findCurrentDraft(context.appId(), definition.id())
                .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
        return verifyCurrentDraft(context, definition, draft);
    }

    private ReportVersion requireCurrentDraftForUpdate(SecurityContext context, ReportDefinition definition) {
        ReportVersion draft = versions.findCurrentDraftForUpdate(context.appId(), definition.id())
                .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
        return verifyCurrentDraft(context, definition, draft);
    }

    private static ReportVersion verifyCurrentDraft(
            SecurityContext context,
            ReportDefinition definition,
            ReportVersion draft
    ) {
        requireCurrentApp(context, draft.appId());
        if (!Objects.equals(draft.reportDefinitionId(), definition.id())
                || !Objects.equals(draft.id(), definition.currentDraftVersionId())
                || draft.status() != ReportVersionStatus.DRAFT) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
        return draft;
    }

    private ReportVersion requireVersion(SecurityContext context, Long versionId, Long definitionId) {
        ReportVersion version = versions.findById(context.appId(), requiredId(versionId, "versionId"))
                .orElseThrow(() -> error(ReportingErrorCode.NOT_FOUND));
        requireCurrentApp(context, version.appId());
        if (!Objects.equals(version.reportDefinitionId(), definitionId)) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
        return version;
    }

    private void authorize(SecurityContext context, String permission) {
        accessPolicy.requireDefinitionManagement(context, permission);
    }

    private <T> T execute(Supplier<T> operation) {
        try {
            T result = transactions.execute(status -> operation.get());
            if (result == null) {
                throw error(ReportingErrorCode.INTERNAL_FAILURE);
            }
            return result;
        } catch (ReportingRuntimeException exception) {
            throw exception;
        } catch (DataIntegrityViolationException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT,
                    "REPORT_STATE_CONFLICT", exception);
        } catch (IllegalArgumentException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST,
                    "REPORT_INVALID_REQUEST", exception);
        } catch (IllegalStateException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT,
                    "REPORT_STATE_CONFLICT", exception);
        }
    }

    private String definitionDigest(ReportDefinitionPayload definition) {
        Objects.requireNonNull(definition, "definition");
        return digests.definitionDigest(canonicalJson.write(definition));
    }

    private Long nextId() {
        long value = ids.getAsLong();
        if (value <= 0) {
            throw error(ReportingErrorCode.INTERNAL_FAILURE);
        }
        return value;
    }

    private static void requireDraftIdentity(ReportVersion draft, Long draftId, long expectedVersionNo) {
        if (!Objects.equals(draft.id(), requiredId(draftId, "draftVersionId"))) {
            throw error(ReportingErrorCode.STATE_CONFLICT);
        }
        requireVersionNo(draft.versionNo(), expectedVersionNo);
    }

    private static void requireVersionNo(long actual, long expected) {
        if (expected < 0) {
            throw error(ReportingErrorCode.INVALID_REQUEST);
        }
        if (actual != expected) {
            throw error(ReportingErrorCode.OPTIMISTIC_LOCK);
        }
    }

    private static void requireCurrentApp(SecurityContext context, Long appId) {
        if (!Objects.equals(context.appId(), appId)) {
            throw error(ReportingErrorCode.SECURITY_CONTEXT_CHANGE);
        }
    }

    private static Long actorId(SecurityContext context) {
        return context.actor().actorId();
    }

    private static Long requiredId(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value;
    }

    private static String requiredText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
        return value.strip();
    }

    private static ReportingRuntimeException error(ReportingErrorCode code) {
        return new ReportingRuntimeException(code, code.externalCode());
    }

    public record PageReportsQuery(String keyword, Boolean enabled, int offset, int limit) {
        public PageReportsQuery {
            if (offset < 0 || limit < 1 || limit > 100) {
                throw new IllegalArgumentException("invalid page");
            }
        }
    }

    public record CreateReportCommand(
            String code,
            String name,
            String description,
            ReportDefinitionPayload definition
    ) {
    }

    public record VersionsQuery(Long definitionId, int offset, int limit) {
        public VersionsQuery {
            if (offset < 0 || limit < 1 || limit > 100) {
                throw new IllegalArgumentException("invalid page");
            }
        }
    }

    public record SaveDraftCommand(
            Long definitionId,
            Long draftVersionId,
            long expectedVersionNo,
            ReportDefinitionPayload definition
    ) {
    }

    public record CreateDraftCommand(
            Long definitionId,
            Long sourceVersionId,
            long expectedDefinitionVersionNo
    ) {
    }

    public record ValidateReportCommand(
            Long definitionId,
            Long draftVersionId,
            long expectedVersionNo
    ) {
    }

    public record PublishReportCommand(Long definitionId, long expectedDraftVersionNo) {
    }

    public record ArchiveReportCommand(Long definitionId, long expectedDefinitionVersionNo) {
    }

    public record EnableReportCommand(Long definitionId, long expectedDefinitionVersionNo) {
    }

    private record Publication(ReportVersion published, Long previousPublishedVersionId) {
    }

    private record ArchiveOutcome(ReportDefinition definition, Long publishedVersionId) {
    }
}
