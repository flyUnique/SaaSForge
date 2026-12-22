package io.saasforge.workflow.adapter.transaction;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision;
import io.saasforge.workflow.core.template.PreparedWorkflowTemplateRelease;
import io.saasforge.workflow.core.template.WorkflowTemplateChangeAction;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.template.WorkflowTemplateReleasePreparation;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.workflow.core.template.WorkflowValidationFixtures;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.CLOCK;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.compiler;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.context;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.linearGraph;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorkflowReleaseFinalizerTest {
    private final InMemoryWorkflowTemplateRepository repository = spy(new InMemoryWorkflowTemplateRepository());
    private final WorkflowInstanceRepository instances = mock(WorkflowInstanceRepository.class);
    private final WorkflowTemplateTransitionValidator recorder = mock(WorkflowTemplateTransitionValidator.class);
    private final WorkflowReleaseTransactionFixtures.RecordingTransactionManager transactions = new WorkflowReleaseTransactionFixtures.RecordingTransactionManager();
    private final SpringTransactionalWorkflowTemplateReleaseFinalizer adapter = WorkflowReleaseTransactionFixtures.adapter(repository, instances, recorder, CLOCK);
    private final WorkflowTemplateReleaseFinalizer finalizer = WorkflowReleaseTransactionFixtures.proxy(WorkflowTemplateReleaseFinalizer.class, adapter, transactions);
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();

    @Test
    void guardedPublishRejectsLayoutChangeAfterPreparationWithoutWritingReleaseOrAudit() {
        var original = linearGraph(22L, 31L, 501L);
        repository.insert(original);
        var prepared = prepared(original);
        String revision = hasher.revisionDigest(original);
        var changed = new WorkflowTemplate(original.id(), original.appId(), original.tenantId(), original.flowCode(), original.flowName(),
                original.flowMode(), original.version(), original.status(), original.serviceScope(), original.nodes(), original.templateConfig(),
                new WorkflowGraphDefinition(original.graphDefinition().edges(), original.graphDefinition().limits(), Map.of("position", List.of(80, 90))),
                original.compiledPayload(), original.contentHash(), original.description(), original.publishedAt(), original.audit().changed(MetadataMaintenanceActor.from(context()), CLOCK.instant()));
        repository.save(changed);
        assertThatThrownBy(() -> finalizer.publish(context(), prepared))
                .isInstanceOfSatisfying(ApplicationException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_VERSION_CONFLICT"));
        assertThat(repository.findExactByVersion(22L, 31L, "actual-flow", 7).orElseThrow().status())
                .isEqualTo(WorkflowTemplateStatus.DRAFT);
        verifyNoInteractions(recorder);
    }

    @Test
    void finalizesFullReleaseUsingLatestMetadataAndActualStorageVersion() {
        var original = linearGraph(22L, 31L, 501L);
        repository.insert(original);
        var latest = new WorkflowTemplate(original.id(), original.appId(), original.tenantId(), original.flowCode(), "New name",
                original.flowMode(), original.version(), original.status(), original.serviceScope(), original.nodes(), original.templateConfig(),
                new WorkflowGraphDefinition(original.graphDefinition().edges(), original.graphDefinition().limits(), Map.of("latest-layout", List.of(5, 6))),
                original.compiledPayload(), original.contentHash(), "New description", original.publishedAt(), original.audit().changed(MetadataMaintenanceActor.from(context()), CLOCK.instant()));
        repository.save(latest);
        var prepared = prepared(latest);
        var txIdentities = new ArrayList<Object>();
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
            txIdentities.add(transactions.current());
            return invocation.callRealMethod();
        }).when(repository).findExactByVersionForUpdate(22L, 31L, "actual-flow", 7);
        doAnswer(invocation -> {
            var locked = invocation.getArgument(0, LockedWorkflowTemplateRevision.class);
            assertThat(locked.versionNo()).isEqualTo(1);
            assertThat(invocation.getArgument(1, io.saasforge.workflow.core.template.WorkflowTemplatePublicationFields.class).publishedBy()).isEqualTo("77");
            txIdentities.add(transactions.current());
            return invocation.callRealMethod();
        }).when(repository).publishExact(any(), any());
        doAnswer(invocation -> { txIdentities.add(transactions.current()); return null; }).when(recorder).verify(any(), any(), any(), any());
        var result = finalizer.publish(context(), prepared);
        assertThat(result).usingRecursiveComparison().ignoringFields("status", "publishedAt", "compiledPayload", "contentHash", "audit.updatedBy", "audit.updatedAt", "audit.versionNo").isEqualTo(latest);
        assertThat(result.status()).isEqualTo(WorkflowTemplateStatus.PUBLISHED);
        assertThat(result.publishedAt()).isEqualTo(CLOCK.instant());
        assertThat(result.compiledPayload()).containsEntry("schemaVersion", 1).containsKeys("conditions", "graph", "release", "edgeInputMappings");
        assertThat(result.contentHash()).isEqualTo(((PreparedWorkflowTemplateRelease) prepared).compiledRelease().contentHash());
        assertThat(txIdentities).hasSize(3).doesNotContainNull().allMatch(tx -> tx == txIdentities.getFirst());
        verify(recorder).verify(context(), latest, result, WorkflowTemplateChangeAction.PUBLISHED);
        assertThat(repository.findExactByVersion(22L, 31L, "actual-flow", 7)).contains(result);
        assertThat(transactions.commits).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"semantic", "app", "owner", "id", "version", "flow", "status"})
    void rejectsChangedOrWrongLockedTargetBeforeCasAndAudit(String changed) {
        var original = linearGraph(22L, 31L, 501L);
        var prepared = prepared(original);
        var locked = new WorkflowTemplate(changed.equals("id") ? 502L : original.id(), changed.equals("app") ? 11L : 22L,
                changed.equals("owner") ? null : 31L, changed.equals("flow") ? "other" : original.flowCode(), original.flowName(),
                original.flowMode(), changed.equals("version") ? 8 : 7,
                changed.equals("status") ? WorkflowTemplateStatus.PUBLISHED : WorkflowTemplateStatus.DRAFT,
                changed.equals("semantic") ? "changed-scope" : original.serviceScope(), original.nodes(), original.templateConfig(),
                original.graphDefinition(), original.compiledPayload(), original.contentHash(), original.description(), original.publishedAt(), original.audit());
        doReturn(Optional.of(new LockedWorkflowTemplateRevision(locked, 19))).when(repository).findExactByVersionForUpdate(22L, 31L, "actual-flow", 7);
        assertThatThrownBy(() -> finalizer.publish(context(), prepared)).isInstanceOfSatisfying(ApplicationException.class,
                e -> assertThat(e.errorCode()).isEqualTo(changed.equals("status") ? "WORKFLOW_TEMPLATE_STATE_CONFLICT" : "WORKFLOW_TEMPLATE_VERSION_CONFLICT"));
        verify(repository, never()).publishExact(any(), any());
        verifyNoInteractions(recorder, instances);
    }

    @Test
    void refusesCrossContextAndBadActorBeforeLock() {
        var prepared = prepared(linearGraph(22L, 31L, 501L));
        assertThatThrownBy(() -> context(22L, 31L, PrincipalType.SYSTEM, 0L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> context(22L, 31L, PrincipalType.SYSTEM, -1L)).isInstanceOf(IllegalArgumentException.class);
        for (var ctx : List.of(context(11L, 31L, PrincipalType.SYS_USER, 77L), context(22L, 32L, PrincipalType.SYS_USER, 77L),
                context(22L, 31L, PrincipalType.CUSTOMER, 77L), context(22L, 0L, PrincipalType.SYS_USER, 77L))) {
            assertThatThrownBy(() -> finalizer.publish(ctx, prepared)).isInstanceOf(ApplicationException.class);
        }
        verifyNoInteractions(repository, instances, recorder);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void casConflictNeverRecordsOrFallsBackToInsert(boolean archive) {
        var original = linearGraph(22L, 31L, 501L);
        repository.insert(original);
        org.mockito.Mockito.clearInvocations(repository);
        if (archive) {
            finalizer.publish(context(), prepared(original));
            org.mockito.Mockito.clearInvocations(recorder, repository);
            doReturn(false).when(repository).archiveExact(any(), any());
        } else { doReturn(false).when(repository).publishExact(any(), any()); }
        assertThatThrownBy(() -> {
            if (archive) { finalizer.archive(context(), "actual-flow", 7, MetadataScope.TENANT); }
            else { finalizer.publish(context(), prepared(original)); }
        }).isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_VERSION_CONFLICT"));
        verifyNoInteractions(recorder);
        verify(repository, never()).insert(any());
        verify(repository, never()).save(any());
    }

    @Test
    void appArchiveConservativelyChecksAllTenantsWhileTenantArchiveIsExactAndPreservesRelease() {
        for (Long app : List.of(11L, 22L)) {
            for (Long owner : new Long[]{null, 31L, 32L}) {
                var original = linearGraph(app, owner, app * 100 + (owner == null ? 0 : owner));
                repository.insert(original);
                var ctx = context(app, owner == null ? 31L : owner, PrincipalType.SYS_USER, 99L);
                var published = finalizer.publish(ctx, prepared(original));
                when(instances.existsActiveByAppTemplate(app, "actual-flow", 7)).thenReturn(true);
                if (owner == null) {
                    assertThatThrownBy(() -> finalizer.archive(ctx, "actual-flow", 7, MetadataScope.APP))
                            .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_IN_USE"));
                    when(instances.existsActiveByAppTemplate(app, "actual-flow", 7)).thenReturn(false);
                }
                var result = finalizer.archive(ctx, "actual-flow", 7, owner == null ? MetadataScope.APP : MetadataScope.TENANT);
                assertThat(result).usingRecursiveComparison().ignoringFields("status", "audit.versionNo").isEqualTo(published);
                assertThat(result.status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
                verify(recorder).verify(ctx, published, result, WorkflowTemplateChangeAction.ARCHIVED);
                if (owner != null) { verify(instances).existsActiveByTemplate(app, owner, "actual-flow", 7); }
            }
        }
    }

    @Test
    void unproxiedFinalizerFailsBeforeLookup() {
        assertThatThrownBy(() -> adapter.publish(context(), prepared(linearGraph(22L, 31L, 501L))))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_RELEASE_TRANSACTION_REQUIRED"));
        assertThatThrownBy(() -> adapter.archive(context(), "actual-flow", 7, MetadataScope.TENANT))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_RELEASE_TRANSACTION_REQUIRED"));
        verifyNoInteractions(repository, instances, recorder);
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 1, 4, 8})
    void archiveRejectsUnsupportedAmbientIsolationBeforeLifecycleSql(int isolation) {
        var outer = new TransactionTemplate(transactions);
        outer.setIsolationLevel(isolation);
        assertThatThrownBy(() -> outer.execute(status -> finalizer.archive(context(), "actual-flow", 7, MetadataScope.TENANT)))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_LIFECYCLE_TRANSACTION_UNSUPPORTED"));
        verifyNoInteractions(repository, instances, recorder);
    }

    @Test
    void explicitReadOnlyRcIsRejectedButReadWriteRcJoinsCallerWithoutNewTransaction() {
        var original = linearGraph(22L, 31L, 501L);
        repository.insert(original);
        finalizer.publish(context(), prepared(original));
        org.mockito.Mockito.clearInvocations(repository, instances, recorder);
        var outer = new TransactionTemplate(transactions);
        outer.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        outer.setReadOnly(true);
        assertThatThrownBy(() -> outer.execute(status -> finalizer.archive(context(), "actual-flow", 7, MetadataScope.TENANT)))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_LIFECYCLE_TRANSACTION_UNSUPPORTED"));
        verifyNoInteractions(repository, instances, recorder);
        outer.setReadOnly(false);
        int before = transactions.begins;
        outer.execute(status -> finalizer.archive(context(), "actual-flow", 7, MetadataScope.TENANT));
        assertThat(transactions.begins).isEqualTo(before + 1);
        verify(instances).existsActiveByTemplate(22L, 31L, "actual-flow", 7);
    }

    @Test
    void recorderFailurePropagatesAndSignalsCallerRollbackWithoutClaimingDatabaseRollback() {
        var original = linearGraph(22L, 31L, 501L);
        repository.insert(original);
        doAnswer(invocation -> { throw new IllegalStateException("transition invalid"); }).when(recorder).verify(any(), any(), any(), any());
        var outer = new TransactionTemplate(transactions);
        outer.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThatThrownBy(() -> outer.execute(status -> {
            assertThatThrownBy(() -> finalizer.publish(context(), prepared(original))).hasMessage("transition invalid");
            return null;
        })).isInstanceOf(UnexpectedRollbackException.class);
        assertThat(transactions.begins).isEqualTo(1);
        assertThat(transactions.rollbackOnlySignals).isEqualTo(1);
        assertThat(transactions.rollbacks).isEqualTo(1);
        assertThat(transactions.commits).isZero();
    }

    private WorkflowTemplateReleasePreparation prepared(WorkflowTemplate template) {
        String digest = hasher.authoringDigest(template);
        return new PreparedWorkflowTemplateRelease(template.id(), template.appId(), template.tenantId(),
                template.flowCode(), template.version(), digest, hasher.revisionDigest(template), compiler().compileForPublish(template));
    }

    @Test
    void lifecycleGuardWithoutTransactionRefusesEvenWithNoTransactionManager() {
        assertThatThrownBy(() -> new SpringWorkflowTemplateLifecycleTransactionGuard().requireReadCommittedTransaction())
                .isInstanceOfSatisfying(ApplicationException.class, failure -> {
                    assertThat(failure.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_LIFECYCLE_TRANSACTION_UNSUPPORTED");
                    assertThat(failure.getMessage()).isEqualTo("Workflow template lifecycle requires a read-committed transaction");
                    assertThat(failure.getCause()).isNull();
                });
    }

    @Test
    void publicationUsesItsNativeValidatorAndCommitsWithoutAnAuditWriter() {
        var validator = new io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator(repository);
        var verified = WorkflowReleaseTransactionFixtures.proxy(WorkflowTemplateReleaseFinalizer.class,
                WorkflowReleaseTransactionFixtures.adapter(repository, instances, validator, CLOCK), transactions);
        var original = linearGraph(22L, 31L, 501L);
        repository.insert(original);
        var published = verified.publish(context(), prepared(original));
        assertThat(published.status()).isEqualTo(WorkflowTemplateStatus.PUBLISHED);
        assertThat(transactions.rollbacks).isZero();
        assertThat(transactions.commits).isEqualTo(1);
    }

    @Test
    void archiveValidationFailureRollsBackTransactionAndChecksActiveAfterLock() {
        var original = linearGraph(22L, 31L, 501L);
        repository.insert(original);
        finalizer.publish(context(), prepared(original));
        org.mockito.Mockito.clearInvocations(repository, recorder, instances);
        doAnswer(invocation -> { throw new IllegalStateException("transition invalid"); }).when(recorder).verify(any(), any(), any(), any());
        assertThatThrownBy(() -> finalizer.archive(context(), "actual-flow", 7, MetadataScope.TENANT)).hasMessage("transition invalid");
        var order = org.mockito.Mockito.inOrder(repository, instances, recorder);
        order.verify(repository).findExactByVersionForUpdate(22L, 31L, "actual-flow", 7);
        order.verify(instances).existsActiveByTemplate(22L, 31L, "actual-flow", 7);
        order.verify(repository).archiveExact(any(), org.mockito.ArgumentMatchers.eq(new io.saasforge.workflow.core.template.WorkflowTemplateModification(MetadataMaintenanceActor.from(context()), CLOCK.instant())));
        order.verify(recorder).verify(any(), any(), any(), org.mockito.ArgumentMatchers.eq(WorkflowTemplateChangeAction.ARCHIVED));
        assertThat(transactions.rollbacks).isEqualTo(1);
        assertThat(transactions.commits).isEqualTo(1);
    }

    @Test
    void appArchiveSeesOtherTenantActiveRunButNotOtherAppAndNeverTargetsOverride() {
        var runtime = new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository();
        var scoped = WorkflowReleaseTransactionFixtures.finalizer(repository, runtime, recorder, CLOCK);
        var shared = linearGraph(22L, null, 501L);
        repository.insert(shared);
        var published = scoped.publish(context(), prepared(shared));
        runtime.save(new io.saasforge.workflow.core.WorkflowInstance(32L, 22L, 901L, "actual-flow", WorkflowFlowMode.GRAPH, 7, io.saasforge.workflow.core.WorkflowInstanceStatus.ACTIVE, CLOCK.instant(), null, null, CLOCK.instant(), CLOCK.instant(), 0, 31L, "sha256:" + "a".repeat(64)));
        assertThatThrownBy(() -> scoped.archive(context(), "actual-flow", 7, MetadataScope.APP))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_IN_USE"));
        assertThat(repository.findExactByVersion(22L, null, "actual-flow", 7)).contains(published);
        assertThatThrownBy(() -> scoped.archive(context(), "actual-flow", 7, MetadataScope.TENANT))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_NOT_FOUND"));
        var otherApp = linearGraph(11L, null, 502L);
        repository.insert(otherApp);
        var otherContext = context(11L, 31L, PrincipalType.SYS_USER, 77L);
        scoped.publish(otherContext, prepared(otherApp));
        assertThat(scoped.archive(otherContext, "actual-flow", 7, MetadataScope.APP).status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
    }
}
