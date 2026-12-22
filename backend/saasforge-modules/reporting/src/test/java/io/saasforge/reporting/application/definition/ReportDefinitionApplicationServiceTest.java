package io.saasforge.reporting.application.definition;

import tools.jackson.databind.node.JsonNodeFactory;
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
import io.saasforge.reporting.application.port.ReportVersionDependencyRepository;
import io.saasforge.reporting.application.port.ReportVersionRepository;
import io.saasforge.reporting.domain.definition.ReportDefinition;
import io.saasforge.reporting.application.execution.ReportExecutionApplicationService;
import io.saasforge.reporting.testsupport.ReportRouteTestFixture;
import io.saasforge.metadatarelease.core.routing.RouteChecks;
import io.saasforge.metadatarelease.core.routing.RouteModels;
import io.saasforge.metadatarelease.core.routing.RouteService;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportVersion;
import io.saasforge.reporting.domain.definition.ReportVersionStatus;
import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportDependencyType;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportDefinitionApplicationServiceTest {

    private static final Long APP_ID = 1L;
    private static final Long DEFINITION_ID = 100L;
    private static final Long DRAFT_ID = 101L;
    private static final Long PUBLISHED_ID = 99L;
    private static final Long ACTOR_ID = 17L;
    private static final String DEFINITION_DIGEST = "d".repeat(64);
    private static final Instant NOW = Instant.parse("2026-08-21T12:00:00Z");

    @Mock private ReportDefinitionRepository definitions;
    @Mock private ReportVersionRepository versions;
    @Mock private ReportVersionDependencyRepository dependencies;
    @Mock private io.saasforge.reporting.application.port.ReportNativePublicationRepository nativePublications;
    @Mock private ReportCompiler compiler;
    @Mock private ReportCanonicalJson canonicalJson;
    @Mock private ReportDigestService digests;
    @Mock private ReportPlanCache cache;
    @Mock private TransactionOperations transactions;
    @Mock private RouteService routes;

    private final SecurityContext context = context(APP_ID);
    private final ReportDefinitionPayload payload = mock(ReportDefinitionPayload.class);
    private ReportDefinitionApplicationService service;

    @BeforeEach
    void setUp() {
        lenient().doAnswer(invocation -> invocation.<org.springframework.transaction.support.TransactionCallback<?>>getArgument(0)
                        .doInTransaction(mock(TransactionStatus.class)))
                .when(transactions).execute(any());
        AtomicLong sequence = new AtomicLong(200L);
        LongSupplier ids = sequence::incrementAndGet;
        service = new ReportDefinitionApplicationService(
                new ReportAccessPolicy(), definitions, versions, dependencies, nativePublications, compiler,
                canonicalJson, digests, cache, transactions,
                Clock.fixed(NOW, ZoneOffset.UTC), ids, () -> routes);
    }

    @Test
    void executionDefinitionResolvesSealedVersionsWithinEachTrustedAppWithoutPublishingTheHead() {
        for (Long appId : List.of(1L, 2L)) {
            SecurityContext caller = context(appId, ACTOR_ID, Set.of(ReportingPermissionCodes.EXECUTION_RUN));
            ReportVersion sealed = ReportVersion.sealed(700L + appId, appId, DEFINITION_ID, 1, payload,
                    DEFINITION_DIGEST, successfulCompilation(), "a".repeat(64), ACTOR_ID, NOW);
            var identity = ReportExecutionApplicationService.identity(caller, "sales");
            var reference = ReportRouteTestFixture.prepared(appId, sealed.id(), 900L + appId);
            var decision = ReportRouteTestFixture.decision(identity, reference, sealed.installedDigest(), 2L);
            when(routes.resolve(caller, identity, RouteModels.Mode.FOLLOW, null)).thenReturn(decision);
            when(routes.managed(caller, identity)).thenReturn(true);
            when(versions.findInstalled(appId, reference.preparation().installationId(), sealed.id()))
                    .thenReturn(Optional.of(sealed));

            assertThat(service.currentPublishedForExecution(caller, "sales")).isEqualTo(sealed);
            verify(routes).resolve(caller, identity, RouteModels.Mode.FOLLOW, null);
            verify(versions).findInstalled(appId, reference.preparation().installationId(), sealed.id());
            verify(versions, never()).findById(appId, sealed.id());
        }
        verify(definitions, never()).updateMetadata(any(), org.mockito.ArgumentMatchers.anyLong());
        verify(versions, never()).publish(any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void pausedOrUnmatchedRuntimeCannotFallBackToLocalPublishedVersion() {
        SecurityContext caller = context(APP_ID, ACTOR_ID, Set.of(ReportingPermissionCodes.EXECUTION_RUN));
        var identity = ReportExecutionApplicationService.identity(caller, "sales");
        when(routes.resolve(caller, identity, RouteModels.Mode.FOLLOW, null))
                .thenThrow(RouteChecks.unavailable("BASELINE_MISSING"));

        assertThatThrownBy(() -> service.currentPublishedForExecution(caller, "sales"))
                .isInstanceOfSatisfying(ReportingRuntimeException.class,
                        failure -> assertThat(failure.getErrorCode()).isEqualTo(ReportingErrorCode.RELEASE_UNAVAILABLE));
        verifyNoInteractions(definitions, versions);
    }

    @Test
    void runtimeReadRequiresExecutionPermissionBeforeSelectingRelease() {
        assertThatThrownBy(() -> service.currentPublishedForExecution(context, "sales"))
                .isInstanceOf(ReportingRuntimeException.class);
        verifyNoInteractions(routes, definitions, versions);
    }

    @Test
    void nativeRuntimeUsesTheRouteAuthorityWithoutManagementPermissions() {
        SecurityContext caller = context(APP_ID, ACTOR_ID, Set.of(ReportingPermissionCodes.EXECUTION_RUN));
        ReportVersion published = published(PUBLISHED_ID, 3);
        var identity = ReportExecutionApplicationService.identity(caller, "sales");
        when(routes.resolve(caller, identity, RouteModels.Mode.FOLLOW, null)).thenReturn(
                ReportRouteTestFixture.decision(identity, RouteModels.VersionReference.nativeVersion(PUBLISHED_ID.toString()),
                        published.currentDefinitionContentDigest(), null));
        when(versions.findById(APP_ID, PUBLISHED_ID)).thenReturn(Optional.of(published));

        assertThat(service.runtimeDefinition(caller, "sales"))
                .isEqualTo(new ReportDefinitionApplicationService.RuntimeDefinition(published, false));
        verify(routes).resolve(caller, identity, RouteModels.Mode.FOLLOW, null);
        verify(routes).managed(caller, identity);
        verifyNoInteractions(definitions);
    }

    @Test
    void routedRuntimeRejectsInstalledVersionsFromAnotherAppOrWithChangedDigest() {
        SecurityContext caller = context(APP_ID, ACTOR_ID, Set.of(ReportingPermissionCodes.EXECUTION_RUN));
        var identity = ReportExecutionApplicationService.identity(caller, "sales");
        var reference = ReportRouteTestFixture.prepared(APP_ID, 701L, 901L);
        when(routes.resolve(caller, identity, RouteModels.Mode.FOLLOW, null)).thenReturn(
                ReportRouteTestFixture.decision(identity, reference, "a".repeat(64), 2L));
        for (ReportVersion invalid : List.of(
                ReportVersion.sealed(701L, 2L, DEFINITION_ID, 1, payload, DEFINITION_DIGEST,
                        successfulCompilation(), "a".repeat(64), ACTOR_ID, NOW),
                ReportVersion.sealed(701L, APP_ID, DEFINITION_ID, 1, payload, DEFINITION_DIGEST,
                        successfulCompilation(), "b".repeat(64), ACTOR_ID, NOW))) {
            when(versions.findInstalled(APP_ID, 901L, 701L)).thenReturn(Optional.of(invalid));
            assertThatThrownBy(() -> service.runtimeDefinition(caller, "sales"))
                    .isInstanceOfSatisfying(ReportingRuntimeException.class, failure ->
                            assertThat(failure.getErrorCode()).isEqualTo(ReportingErrorCode.RELEASE_UNAVAILABLE));
        }
    }

    @Test
    void createPersistsDefinitionAndRevisionOneDraftAtomicallyUsingContextIdentity() {
        when(canonicalJson.write(payload)).thenReturn("{\"title\":\"Sales\"}");
        when(digests.definitionDigest(any())).thenReturn(DEFINITION_DIGEST);

        ReportDefinition created = service.create(context,
                new ReportDefinitionApplicationService.CreateReportCommand(
                        "sales", "Sales", "Monthly sales", payload));

        assertThat(created.appId()).isEqualTo(APP_ID);
        assertThat(created.createdBy()).isEqualTo(ACTOR_ID);
        assertThat(created.currentDraftVersionId()).isNotNull();
        verify(transactions).execute(any());
        verify(definitions).insert(created);
        verify(versions).insert(any(ReportVersion.class));
    }

    @Test
    void appMismatchIsRejectedEvenIfARepositoryReturnsAnotherAppsDefinition() {
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(2L, DRAFT_ID, null, true)));

        assertThatThrownBy(() -> service.get(context, DEFINITION_ID))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.SECURITY_CONTEXT_CHANGE);
    }

    @Test
    void currentPublishedByCodeReadsOnlyTheCurrentAppsPublishedVersion() {
        ReportDefinition definition = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true);
        ReportVersion published = published(PUBLISHED_ID, 3);
        when(definitions.findByCode(APP_ID, "sales")).thenReturn(Optional.of(definition));
        when(versions.findById(APP_ID, PUBLISHED_ID)).thenReturn(Optional.of(published));

        ReportVersion result = service.currentPublishedByCode(context, "sales");

        assertThat(result).isSameAs(published);
        verify(definitions).findByCode(APP_ID, "sales");
        verify(versions).findById(APP_ID, PUBLISHED_ID);
    }

    @Test
    void versionReadsTheRequestedDefinitionVersionEvenAfterItIsArchived() {
        ReportDefinition definition = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true);
        ReportVersion archivedVersion = published(PUBLISHED_ID, 3).archive(ACTOR_ID, NOW.minusSeconds(1));
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition));
        when(versions.findById(APP_ID, PUBLISHED_ID)).thenReturn(Optional.of(archivedVersion));

        ReportVersion result = service.version(context, DEFINITION_ID, PUBLISHED_ID);

        assertThat(result).isSameAs(archivedVersion);
        verify(definitions).findById(APP_ID, DEFINITION_ID);
        verify(versions).findById(APP_ID, PUBLISHED_ID);
    }

    @Test
    void createDraftClonesTheSpecifiedPublishedVersionAndAllowsOnlyOneDraft() {
        ReportDefinition withoutDraft = definition(APP_ID, null, PUBLISHED_ID, true);
        ReportVersion source = published(PUBLISHED_ID, 3);
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(withoutDraft));
        when(versions.findById(APP_ID, PUBLISHED_ID)).thenReturn(Optional.of(source));
        when(versions.pageByDefinition(APP_ID, DEFINITION_ID, 0, 1))
                .thenReturn(new ReportVersionPage(List.of(source), 1, 0, 1));

        ReportVersion draft = service.createDraft(context,
                new ReportDefinitionApplicationService.CreateDraftCommand(DEFINITION_ID, PUBLISHED_ID,
                        withoutDraft.versionNo()));

        assertThat(draft.status()).isEqualTo(ReportVersionStatus.DRAFT);
        assertThat(draft.revisionNo()).isEqualTo(4);
        assertThat(draft.payload()).isSameAs(source.payload());
        verify(versions).insert(draft);
        verify(definitions).updateVersionPointers(any(), eq(withoutDraft.versionNo()));

        ReportDefinition withDraft = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true);
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(withDraft));
        assertThatThrownBy(() -> service.createDraft(context,
                new ReportDefinitionApplicationService.CreateDraftCommand(DEFINITION_ID, PUBLISHED_ID,
                        withDraft.versionNo())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.STATE_CONFLICT);
    }

    @Test
    void createDraftWithoutSourceClonesTheCurrentPublishedVersion() {
        ReportDefinition withoutDraft = definition(APP_ID, null, PUBLISHED_ID, true);
        ReportVersion published = published(PUBLISHED_ID, 3);
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(withoutDraft));
        when(versions.findById(APP_ID, PUBLISHED_ID)).thenReturn(Optional.of(published));
        when(versions.pageByDefinition(APP_ID, DEFINITION_ID, 0, 1))
                .thenReturn(new ReportVersionPage(List.of(published), 1, 0, 1));

        ReportVersion draft = service.createDraft(context,
                new ReportDefinitionApplicationService.CreateDraftCommand(
                        DEFINITION_ID, null, withoutDraft.versionNo()));

        assertThat(draft.status()).isEqualTo(ReportVersionStatus.DRAFT);
        assertThat(draft.payload()).isSameAs(published.payload());
        verify(versions).findById(APP_ID, PUBLISHED_ID);
        verify(versions).insert(draft);
    }

    @Test
    void createDraftWithoutSourceOrPublishedVersionReturnsStableConflict() {
        ReportDefinition withoutSource = definition(APP_ID, null, null, true);
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(withoutSource));

        assertThatThrownBy(() -> service.createDraft(context,
                new ReportDefinitionApplicationService.CreateDraftCommand(
                        DEFINITION_ID, null, withoutSource.versionNo())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.STATE_CONFLICT);

        verify(versions, never()).insert(any());
    }

    @Test
    void saveDraftClearsValidationAndRejectsStaleVersionNumbers() {
        ReportVersion current = validatedDraft(successfulCompilation());
        ReportDefinitionPayload replacement = mock(ReportDefinitionPayload.class);
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID))
                .thenReturn(Optional.of(definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(current));
        when(canonicalJson.write(replacement)).thenReturn("{\"title\":\"Changed\"}");
        when(digests.definitionDigest(any())).thenReturn("changed-definition-digest");

        ReportVersion saved = service.saveDraft(context,
                new ReportDefinitionApplicationService.SaveDraftCommand(
                        DEFINITION_ID, DRAFT_ID, current.versionNo(), replacement));

        assertThat(saved.validation()).isNull();
        assertThat(saved.payload()).isSameAs(replacement);
        assertThat(saved.versionNo()).isEqualTo(current.versionNo() + 1);
        verify(cache).invalidate(APP_ID, DRAFT_ID);

        assertThatThrownBy(() -> service.saveDraft(context,
                new ReportDefinitionApplicationService.SaveDraftCommand(
                        DEFINITION_ID, DRAFT_ID, current.versionNo() - 1, replacement)))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.OPTIMISTIC_LOCK);
    }

    @Test
    void failedValidationIsPersistedWithBoundedIssues() {
        ReportVersion draft = draft();
        ReportCompilationResult invalid = new ReportCompilationResult(null, DEFINITION_DIGEST, null, List.of(),
                List.of(new ReportValidationIssue("REPORT_BAD_CELL", "bad cell", "cell:a", List.of("cell:a"))));
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID))
                .thenReturn(Optional.of(definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(draft));
        when(compiler.validate(context, payload)).thenReturn(invalid);

        ReportVersion validated = service.validate(context,
                new ReportDefinitionApplicationService.ValidateReportCommand(
                        DEFINITION_ID, DRAFT_ID, draft.versionNo()));

        assertThat(validated.validation()).isNotNull();
        assertThat(validated.validation().successful()).isFalse();
        assertThat(validated.issues()).extracting(ReportValidationIssue::code).containsExactly("REPORT_BAD_CELL");
        verify(versions).saveValidation(validated, draft.versionNo());
    }

    @Test
    void validationRecordsTheCurrentValidatingActor() {
        Long validatorId = 33L;
        SecurityContext validatorContext = context(APP_ID, validatorId);
        ReportVersion draft = draft();
        ReportCompilationResult compilation = successfulCompilation();
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID))
                .thenReturn(Optional.of(definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(draft));
        when(compiler.validate(validatorContext, payload)).thenReturn(compilation);

        ReportVersion validated = service.validate(validatorContext,
                new ReportDefinitionApplicationService.ValidateReportCommand(
                        DEFINITION_ID, DRAFT_ID, draft.versionNo()));

        assertThat(validated.audit().updatedBy()).isEqualTo(validatorId);
        verify(versions).saveValidation(validated, draft.versionNo());
    }

    @Test
    void exactPublicationRejectsAnotherCurrentDraftEvenWhenItsRowVersionMatches() {
        ReportVersion current = draft();
        when(definitions.findById(APP_ID, DEFINITION_ID))
                .thenReturn(Optional.of(definition(APP_ID, DRAFT_ID, null, true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(current));

        assertThatThrownBy(() -> service.publishExact(context, DEFINITION_ID, 999L, current.versionNo()))
                .isInstanceOf(ReportingRuntimeException.class);
        verify(versions, never()).publish(any(), org.mockito.ArgumentMatchers.anyLong());
        verifyNoInteractions(compiler);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publishRecompilesInsideTheTransactionPinsDependenciesAndArchivesOldPublishedVersion(boolean exact) {
        ReportCompilationResult compilation = successfulCompilation();
        ReportVersion validated = validatedDraft(compilation);
        ReportVersion oldPublished = published(PUBLISHED_ID, 1);
        ReportDefinition definition = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true);
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition));
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(validated));
        when(versions.findCurrentDraftForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(validated));
        when(versions.findById(APP_ID, PUBLISHED_ID)).thenReturn(Optional.of(oldPublished));
        when(compiler.compileForPublication(context, payload)).thenReturn(compilation);

        ReportVersion published = exact
                ? service.publishExact(context, DEFINITION_ID, DRAFT_ID, validated.versionNo())
                : service.publish(context, new ReportDefinitionApplicationService.PublishReportCommand(
                        DEFINITION_ID, validated.versionNo()));

        assertThat(published.status()).isEqualTo(ReportVersionStatus.PUBLISHED);
        verify(transactions).execute(any());
        verify(versions).findCurrentDraftForUpdate(APP_ID, DEFINITION_ID);
        verify(versions).archive(any(ReportVersion.class), eq(oldPublished.versionNo()));
        verify(versions).publish(published, validated.versionNo());
        var publicationOrder = inOrder(routes, compiler, definitions, versions);
        publicationOrder.verify(routes).lockRoot(ReportExecutionApplicationService.identity(context, "sales"));
        publicationOrder.verify(compiler).lockPublicationDependencies(context, payload);
        publicationOrder.verify(definitions).findByIdForUpdate(APP_ID, DEFINITION_ID);
        publicationOrder.verify(versions).findCurrentDraftForUpdate(APP_ID, DEFINITION_ID);
        publicationOrder.verify(versions).publish(published, validated.versionNo());
        verify(dependencies).insertPublishedDependencies(
                published, published.versionNo(), compilation.dependencies(), NOW);
        verify(cache).invalidate(APP_ID, PUBLISHED_ID);
        verify(cache).put(new ReportPlanCacheKey(APP_ID, published.id(), published.compiledPlanDigest()),
                published.compiledPlan());
    }

    @Test
    void managedReportCannotPublishThroughTheLocalGlobalPointer() {
        ReportDefinition definition = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true);
        var identity = ReportExecutionApplicationService.identity(context, definition.code());
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition));
        when(routes.managed(context, identity)).thenReturn(true);

        assertThatThrownBy(() -> service.publish(context,
                new ReportDefinitionApplicationService.PublishReportCommand(DEFINITION_ID, 0L)))
                .isInstanceOf(ReportingRuntimeException.class)
                .hasMessageContaining("REPORT_MANAGED_RELEASE_REQUIRED");

        verify(routes).lockRoot(identity);
        verify(versions, never()).publish(any(), org.mockito.ArgumentMatchers.anyLong());
        verifyNoInteractions(cache);
    }

    @Test
    void changedDependencyBetweenValidationAndPublishFailsClosedBeforeMutation() {
        ReportCompilationResult validatedCompilation = successfulCompilation();
        ReportVersion validated = validatedDraft(validatedCompilation);
        ReportCompilationResult changed = compilation("changed-dependency-digest");
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true)));
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID))
                .thenReturn(Optional.of(definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(validated));
        when(versions.findCurrentDraftForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(validated));
        when(compiler.compileForPublication(context, payload)).thenReturn(changed);

        assertThatThrownBy(() -> service.publish(context,
                new ReportDefinitionApplicationService.PublishReportCommand(
                        DEFINITION_ID, validated.versionNo())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.DEPENDENCY_CHANGED);

        verify(versions, never()).publish(any(), org.mockito.ArgumentMatchers.anyLong());
        verifyNoInteractions(cache);
    }

    @Test
    void publicationFailureRollsBackBeforeCachePopulation() {
        ReportCompilationResult compilation = successfulCompilation();
        ReportVersion validated = validatedDraft(compilation);
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(definition(APP_ID, DRAFT_ID, null, true)));
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID))
                .thenReturn(Optional.of(definition(APP_ID, DRAFT_ID, null, true)));
        when(versions.findCurrentDraft(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(validated));
        when(versions.findCurrentDraftForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(validated));
        when(compiler.compileForPublication(context, payload)).thenReturn(compilation);
        doThrow(new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT, "publish failed"))
                .when(dependencies).insertPublishedDependencies(any(), org.mockito.ArgumentMatchers.anyLong(), any(), any());

        assertThatThrownBy(() -> service.publish(context,
                new ReportDefinitionApplicationService.PublishReportCommand(
                        DEFINITION_ID, validated.versionNo())))
                .isInstanceOf(ReportingRuntimeException.class);

        verifyNoInteractions(cache);
    }

    @Test
    void publicationFailureRollsBackArchivePublishAndPointerMutations() {
        ReportCompilationResult compilation = successfulCompilation();
        ReportVersion validated = validatedDraft(compilation);
        ReportVersion oldPublished = published(PUBLISHED_ID, 1);
        ReportDefinition originalDefinition = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true);
        TransactionalReportingStore store = new TransactionalReportingStore();
        store.definitions.put(DEFINITION_ID, originalDefinition);
        store.versions.put(DRAFT_ID, validated);
        store.versions.put(PUBLISHED_ID, oldPublished);
        ReportDefinitionApplicationService rollbackService = new ReportDefinitionApplicationService(
                new ReportAccessPolicy(), new StoreDefinitionRepository(store),
                new StoreVersionRepository(store), new FailingDependencyRepository(), nativePublications,
                compiler, canonicalJson, digests, cache, new StoreTransactions(store),
                Clock.fixed(NOW, ZoneOffset.UTC), () -> 500L, () -> routes);
        when(compiler.compileForPublication(context, payload)).thenReturn(compilation);

        assertThatThrownBy(() -> rollbackService.publish(context,
                new ReportDefinitionApplicationService.PublishReportCommand(
                        DEFINITION_ID, validated.versionNo())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.STATE_CONFLICT);

        assertThat(store.definitions.get(DEFINITION_ID)).isSameAs(originalDefinition);
        assertThat(store.versions.get(DRAFT_ID).status()).isEqualTo(ReportVersionStatus.DRAFT);
        assertThat(store.versions.get(PUBLISHED_ID).status()).isEqualTo(ReportVersionStatus.PUBLISHED);
        assertThat(store.dependencies).isEmpty();
        verifyNoInteractions(cache);
    }

    @Test
    void archivedDefinitionRejectsDraftMutationAndArchiveInvalidatesPublishedPlan() {
        ReportDefinition archived = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, false);
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(archived));

        assertThatThrownBy(() -> service.createDraft(context,
                new ReportDefinitionApplicationService.CreateDraftCommand(
                        DEFINITION_ID, PUBLISHED_ID, archived.versionNo())))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.STATE_CONFLICT);

        ReportDefinition active = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true);
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(active));
        ReportDefinition result = service.archive(context,
                new ReportDefinitionApplicationService.ArchiveReportCommand(DEFINITION_ID, active.versionNo()));
        assertThat(result.enabled()).isFalse();
        verify(cache).invalidate(APP_ID, PUBLISHED_ID);
    }

    @Test
    void enableRestoresArchivedDefinitionAndRequiresPublishPermission() {
        ReportDefinition archived = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, false);
        when(definitions.findById(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(archived));
        when(versions.findById(APP_ID, PUBLISHED_ID)).thenReturn(Optional.of(published(PUBLISHED_ID, 1)));
        when(compiler.compileForPublication(context, payload)).thenReturn(successfulCompilation());
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(archived));

        ReportDefinition enabled = service.enable(context,
                new ReportDefinitionApplicationService.EnableReportCommand(
                        DEFINITION_ID, archived.versionNo()));

        assertThat(enabled.enabled()).isTrue();
        assertThat(enabled.archivedAt()).isNull();
        assertThat(enabled.updatedBy()).isEqualTo(ACTOR_ID);
        assertThat(enabled.versionNo()).isEqualTo(archived.versionNo() + 1);
        verify(definitions).updateMetadata(enabled, archived.versionNo());

        SecurityContext writeOnly = context(APP_ID, ACTOR_ID, Set.of(
                ReportingPermissionCodes.DEFINITION_WRITE));
        assertThatThrownBy(() -> service.enable(writeOnly,
                new ReportDefinitionApplicationService.EnableReportCommand(DEFINITION_ID, 0)))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.FORBIDDEN);
    }

    @Test
    void archiveRequiresPublishPermission() {
        SecurityContext writeOnly = context(APP_ID, ACTOR_ID, Set.of(
                ReportingPermissionCodes.DEFINITION_WRITE));

        assertThatThrownBy(() -> service.archive(writeOnly,
                new ReportDefinitionApplicationService.ArchiveReportCommand(DEFINITION_ID, 0)))
                .isInstanceOf(ReportingRuntimeException.class)
                .extracting("errorCode")
                .isEqualTo(ReportingErrorCode.FORBIDDEN);

        ReportDefinition active = definition(APP_ID, DRAFT_ID, PUBLISHED_ID, true);
        when(definitions.findByIdForUpdate(APP_ID, DEFINITION_ID)).thenReturn(Optional.of(active));
        SecurityContext publisher = context(APP_ID, ACTOR_ID, Set.of(
                ReportingPermissionCodes.DEFINITION_PUBLISH));

        ReportDefinition archived = service.archive(publisher,
                new ReportDefinitionApplicationService.ArchiveReportCommand(
                        DEFINITION_ID, active.versionNo()));

        assertThat(archived.enabled()).isFalse();
        verify(definitions).updateMetadata(archived, active.versionNo());
    }

    private ReportVersion draft() {
        return ReportVersion.draft(DRAFT_ID, APP_ID, DEFINITION_ID, 2, payload,
                DEFINITION_DIGEST, ACTOR_ID, NOW.minusSeconds(10));
    }

    private ReportVersion validatedDraft(ReportCompilationResult compilation) {
        return draft().withValidation(compilation, ACTOR_ID, NOW.minusSeconds(5));
    }

    private ReportVersion published(Long id, int revisionNo) {
        ReportVersion draft = ReportVersion.draft(id, APP_ID, DEFINITION_ID, revisionNo, payload,
                DEFINITION_DIGEST, ACTOR_ID, NOW.minusSeconds(30));
        return draft.withValidation(successfulCompilation(), ACTOR_ID, NOW.minusSeconds(20))
                .publish(ACTOR_ID, NOW.minusSeconds(10));
    }

    private ReportDefinition definition(Long appId, Long draftId, Long publishedId, boolean enabled) {
        Instant archivedAt = enabled ? null : NOW.minusSeconds(1);
        return new ReportDefinition(DEFINITION_ID, appId, "sales", "Sales", "Monthly", enabled,
                draftId, publishedId, ACTOR_ID, ACTOR_ID, 0,
                NOW.minusSeconds(60), NOW.minusSeconds(1), archivedAt);
    }

    private ReportCompilationResult successfulCompilation() {
        return compilation("dependency-digest");
    }

    private ReportCompilationResult compilation(String dependencyDigest) {
        ReportDependency dependency = new ReportDependency(ReportDependencyType.BI_DATASET_VERSION,
                "sales", 300L, "7", dependencyDigest);
        CompiledReportPlan plan = new CompiledReportPlan("report-compiler-v1", 1,
                JsonNodeFactory.instance.objectNode(), Map.of(), List.of(), List.of(dependency),
                DEFINITION_DIGEST, "plan-digest");
        return new ReportCompilationResult(plan, DEFINITION_DIGEST, "plan-digest",
                List.of(dependency), List.of());
    }

    private static SecurityContext context(Long appId) {
        return context(appId, ACTOR_ID);
    }

    private static SecurityContext context(Long appId, Long actorId) {
        return context(appId, actorId, Set.of(
                ReportingPermissionCodes.DEFINITION_READ,
                ReportingPermissionCodes.DEFINITION_WRITE,
                ReportingPermissionCodes.DEFINITION_PUBLISH));
    }

    private static SecurityContext context(Long appId, Long actorId, Set<String> permissions) {
        return new SecurityContext(
                new TenantContext(9L, "admin", "ADMIN", "Admin", 0),
                new AppContext(appId, "platform", "Platform Console", 0),
                Set.of(9L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, actorId, "Reporter", "INTERNAL"),
                Set.of(),
                permissions,
                List.of(), null, Set.of(), Set.of(), "trace-reporting",
                AuthenticationMethod.BEARER, 100L);
    }

    private static final class TransactionalReportingStore {
        private Map<Long, ReportDefinition> definitions = new LinkedHashMap<>();
        private Map<Long, ReportVersion> versions = new LinkedHashMap<>();
        private Map<Long, List<ReportDependency>> dependencies = new LinkedHashMap<>();
        private Map<Long, ReportDefinition> transactionDefinitions;
        private Map<Long, ReportVersion> transactionVersions;
        private Map<Long, List<ReportDependency>> transactionDependencies;

        private <T> T execute(TransactionCallbackSupplier<T> callback) {
            transactionDefinitions = new LinkedHashMap<>(definitions);
            transactionVersions = new LinkedHashMap<>(versions);
            transactionDependencies = new LinkedHashMap<>(dependencies);
            try {
                T result = callback.get();
                definitions = transactionDefinitions;
                versions = transactionVersions;
                dependencies = transactionDependencies;
                return result;
            } catch (RuntimeException exception) {
                throw exception;
            } finally {
                transactionDefinitions = null;
                transactionVersions = null;
                transactionDependencies = null;
            }
        }

        private Map<Long, ReportDefinition> currentDefinitions() {
            return transactionDefinitions == null ? definitions : transactionDefinitions;
        }

        private Map<Long, ReportVersion> currentVersions() {
            return transactionVersions == null ? versions : transactionVersions;
        }

        private Map<Long, List<ReportDependency>> currentDependencies() {
            return transactionDependencies == null ? dependencies : transactionDependencies;
        }
    }

    private interface TransactionCallbackSupplier<T> {
        T get();
    }

    private static final class StoreTransactions implements TransactionOperations {
        private final TransactionalReportingStore store;

        private StoreTransactions(TransactionalReportingStore store) {
            this.store = store;
        }

        @Override
        public <T> T execute(org.springframework.transaction.support.TransactionCallback<T> action) {
            return store.execute(() -> action.doInTransaction(mock(TransactionStatus.class)));
        }
    }

    private static final class StoreDefinitionRepository implements ReportDefinitionRepository {
        private final TransactionalReportingStore store;

        private StoreDefinitionRepository(TransactionalReportingStore store) {
            this.store = store;
        }

        @Override
        public void insert(ReportDefinition definition) {
            store.currentDefinitions().put(definition.id(), definition);
        }

        @Override
        public Optional<ReportDefinition> findById(Long appId, Long id) {
            return find(appId, id);
        }

        @Override
        public Optional<ReportDefinition> findByCode(Long appId, String code) {
            return store.currentDefinitions().values().stream()
                    .filter(definition -> definition.appId().equals(appId))
                    .filter(definition -> definition.code().equals(code))
                    .findFirst();
        }

        @Override
        public Optional<ReportDefinition> findByIdForUpdate(Long appId, Long id) {
            return find(appId, id);
        }

        @Override
        public ReportDefinitionPage page(ReportDefinitionPageQuery query) {
            throw new IllegalStateException("page is not used by this rollback test");
        }

        @Override
        public void updateMetadata(ReportDefinition definition, long expectedVersionNo) {
            replace(definition, expectedVersionNo);
        }

        @Override
        public void updateVersionPointers(ReportDefinition definition, long expectedVersionNo) {
            replace(definition, expectedVersionNo);
        }

        private Optional<ReportDefinition> find(Long appId, Long id) {
            ReportDefinition definition = store.currentDefinitions().get(id);
            if (definition == null || !definition.appId().equals(appId)) {
                return Optional.empty();
            }
            return Optional.of(definition);
        }

        private void replace(ReportDefinition definition, long expectedVersionNo) {
            ReportDefinition current = store.currentDefinitions().get(definition.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK,
                        "REPORT_OPTIMISTIC_LOCK");
            }
            store.currentDefinitions().put(definition.id(), definition);
        }

        @Override
        public void updateNativeHead(io.saasforge.reporting.domain.definition.ReportDefinition definition, long expectedVersionNo) {
            throw new AssertionError("Unused repository capability: updateNativeHead");
        }

        @Override
        public java.util.Optional<io.saasforge.reporting.domain.definition.ReportDefinition> findByCodeForUpdate(Long appId, String code) {
            throw new AssertionError("Unused repository capability: findByCodeForUpdate");
        }
}

    private static final class StoreVersionRepository implements ReportVersionRepository {
        @Override
        public void withdrawNative(ReportVersion version, long expectedVersionNo) {
            throw new AssertionError("Unused repository capability: withdrawNative");
        }

        @Override
        public Optional<ReportVersion> findPrepared(Long appId,
                io.saasforge.metadata.installation.NativeInstallationReference installation, Long versionId) {
            throw new AssertionError("Unused repository capability: findPrepared");
        }

        @Override public java.util.Optional<io.saasforge.reporting.domain.definition.ReportVersion> findInstalledByStep(Long appId,io.saasforge.metadata.installation.NativeInstallationReference installation,String stepKey) {
            throw new AssertionError("Unused repository capability: findInstalledByStep");
        }

        private final TransactionalReportingStore store;

        private StoreVersionRepository(TransactionalReportingStore store) {
            this.store = store;
        }

        @Override
        public void insert(ReportVersion version) {
            store.currentVersions().put(version.id(), version);
        }

        @Override
        public Optional<ReportVersion> findById(Long appId, Long id) {
            return find(appId, id);
        }

        @Override
        public Optional<ReportVersion> findCurrentDraft(Long appId, Long reportDefinitionId) {
            return findDraft(appId, reportDefinitionId);
        }

        @Override
        public Optional<ReportVersion> findCurrentDraftForUpdate(Long appId, Long reportDefinitionId) {
            return findDraft(appId, reportDefinitionId);
        }

        @Override
        public ReportVersionPage pageByDefinition(Long appId, Long reportDefinitionId, int offset, int limit) {
            throw new IllegalStateException("pageByDefinition is not used by this rollback test");
        }

        @Override
        public void updateDraft(ReportVersion version, long expectedVersionNo) {
            replace(version, expectedVersionNo);
        }

        @Override
        public void saveValidation(ReportVersion version, long expectedVersionNo) {
            replace(version, expectedVersionNo);
        }

        @Override
        public void publish(ReportVersion version, long expectedVersionNo) {
            replace(version, expectedVersionNo);
        }

        @Override
        public void archive(ReportVersion version, long expectedVersionNo) {
            replace(version, expectedVersionNo);
        }

        @Override
        public void deleteDraft(Long appId, Long id, long expectedVersionNo) {
            ReportVersion current = store.currentVersions().get(id);
            if (current == null || !current.appId().equals(appId)
                    || current.versionNo() != expectedVersionNo) {
                throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK,
                        "REPORT_OPTIMISTIC_LOCK");
            }
            store.currentVersions().remove(id);
        }

        private Optional<ReportVersion> find(Long appId, Long id) {
            ReportVersion version = store.currentVersions().get(id);
            if (version == null || !version.appId().equals(appId)) {
                return Optional.empty();
            }
            return Optional.of(version);
        }

        private Optional<ReportVersion> findDraft(Long appId, Long reportDefinitionId) {
            return store.currentVersions().values().stream()
                    .filter(version -> version.appId().equals(appId))
                    .filter(version -> version.reportDefinitionId().equals(reportDefinitionId))
                    .filter(version -> version.status() == ReportVersionStatus.DRAFT)
                    .findFirst();
        }

        private void replace(ReportVersion version, long expectedVersionNo) {
            ReportVersion current = store.currentVersions().get(version.id());
            if (current == null || current.versionNo() != expectedVersionNo) {
                throw new ReportingRuntimeException(ReportingErrorCode.OPTIMISTIC_LOCK,
                        "REPORT_OPTIMISTIC_LOCK");
            }
            store.currentVersions().put(version.id(), version);
        }

        @Override
        public void restorePublished(io.saasforge.reporting.domain.definition.ReportVersion version, long expectedVersionNo) {
            throw new AssertionError("Unused repository capability: restorePublished");
        }

        @Override
        public void insertSealed(io.saasforge.reporting.domain.definition.ReportVersion version) {
            throw new AssertionError("Unused repository capability: insertSealed");
        }

        @Override
        public Optional<io.saasforge.reporting.application.release.ReportMetadataReleaseService.ParentContent> findInstalledParent(
                Long appId, Long installationId, Long versionId) {
            throw new AssertionError("Unused repository capability: findInstalledParent");
        }

        @Override
        public void recordSeal(io.saasforge.reporting.domain.definition.ReportVersion version, io.saasforge.metadata.installation.NativeInstallationReference installation, String stepKey, io.saasforge.reporting.application.release.ReportMetadataReleaseService.ParentContent parent) {
            throw new AssertionError("Unused repository capability: recordSeal");
        }

        @Override
        public int nextRevisionNo(Long appId, Long reportDefinitionId) {
            throw new AssertionError("Unused repository capability: nextRevisionNo");
        }

        @Override
        public java.util.Optional<io.saasforge.reporting.domain.definition.ReportVersion> findByRevision(Long appId, Long reportDefinitionId, int revisionNo) {
            throw new AssertionError("Unused repository capability: findByRevision");
        }

        @Override
        public java.util.Optional<io.saasforge.reporting.domain.definition.ReportVersion> findInstalled(Long appId, Long installationId, Long versionId) {
            throw new AssertionError("Unused repository capability: findInstalled");
        }
}

    private static final class FailingDependencyRepository implements ReportVersionDependencyRepository {
        @Override
        public void insertPublishedDependencies(
                ReportVersion version,
                long expectedVersionNo,
                List<ReportDependency> dependencies,
                Instant createdAt
        ) {
            throw new ReportingRuntimeException(ReportingErrorCode.STATE_CONFLICT,
                    "REPORT_STATE_CONFLICT");
        }

        @Override
        public List<ReportDependency> findByVersion(Long appId, Long versionId) {
            return List.of();
        }

        @Override
        public java.util.List<io.saasforge.reporting.application.port.ReportVersionDependencyRepository.Consumer> findPublishedConsumers(Long appId, String resourceType, Long versionId, int limit) {
            throw new AssertionError("Unused repository capability: findPublishedConsumers");
        }

        @Override
        public void insertSealedDependencies(
            io.saasforge.reporting.domain.definition.ReportVersion version,
            java.util.List<io.saasforge.reporting.domain.plan.ReportDependency> dependencies,
            java.time.Instant createdAt
    ) {
            throw new AssertionError("Unused repository capability: insertSealedDependencies");
        }
}
}
