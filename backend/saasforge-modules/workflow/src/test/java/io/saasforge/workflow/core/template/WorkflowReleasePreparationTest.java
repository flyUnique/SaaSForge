package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.workflow.core.WorkflowFlowMode;

import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.port.WorkflowTemplateCompilationGuard;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.compiler;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.context;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.linearGraph;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.service;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class WorkflowReleasePreparationTest {
    @ParameterizedTest
    @ValueSource(strings = {"action", "form", "json", "templateConfig"})
    void rejectsStoredMalformedGraphConsistentlyBeforePublication(String malformed) {
        var repository = new InMemoryWorkflowTemplateRepository();
        var release = spy(compiler());
        var finalizer = mock(WorkflowTemplateReleaseFinalizer.class);
        var service = service(repository, release, () -> { }, finalizer);
        var form = WorkflowValidationFixtures.node("form", 0, WorkflowNodeType.FORM,
                malformed.equals("form") ? Map.of("form", Map.of("formCode", "broken")) : Map.of());
        form = new WorkflowNodeTemplate(form.nodeKey(), form.nodeName(), form.nodeType(), form.ownerType(), form.viewCode(), 0, true,
                Map.of(), malformed.equals("action") ? Map.of("actions", "bad") : Map.of(), form.config(),
                malformed.equals("json") ? Map.of("unsafe", Double.NaN) : Map.of());
        var base = WorkflowValidationFixtures.graph(22L, 31L, 501L, List.of(form), Map.of());
        var draft = new WorkflowTemplate(base.id(), base.appId(), base.tenantId(), base.flowCode(), base.flowName(), base.flowMode(),
                base.version(), base.status(), base.serviceScope(), base.nodes(),
                malformed.equals("templateConfig") ? Map.of("unsafe", Double.NaN) : base.templateConfig(),
                base.graphDefinition(), base.compiledPayload(), base.contentHash(), base.description(), base.publishedAt(), base.audit());
        repository.insert(draft);
        assertThat(service.validateDraft(WorkflowTemplateSnapshotTest.context(), draft).errors()).containsExactly(
                new WorkflowTemplateValidationResult.Error("WORKFLOW_TEMPLATE_INVALID", "Workflow draft structure is invalid", null, null, "template"));
        assertThatThrownBy(() -> service.publish(WorkflowTemplateSnapshotTest.context(), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, new WorkflowTemplateContentHasher().authoringDigest(linearGraph(22L, 31L, 501L)), new WorkflowTemplateContentHasher().revisionDigest(linearGraph(22L, 31L, 501L))))
                .isInstanceOfSatisfying(WorkflowTemplateValidationException.class, failure -> assertThat(failure.errors()).containsExactly(
                        new WorkflowTemplateValidationResult.Error("WORKFLOW_TEMPLATE_INVALID", "Workflow draft structure is invalid", null, null, "template")));
        assertThatThrownBy(() -> service.preparePublish(context(), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT))
                .isInstanceOf(WorkflowTemplateValidationException.class);
        verifyNoInteractions(release, finalizer);
    }

    @Test
    void preparesExactGraphWithoutLockThenCallsFinalizerWithCompleteRelease() {
        var repository = spy(new InMemoryWorkflowTemplateRepository());
        var graph = WorkflowValidationFixtures.graph(22L, 31L, 501L, List.of(), Map.of());
        repository.insert(graph);
        var release = spy(compiler());
        var finalizer = mock(WorkflowTemplateReleaseFinalizer.class);
        when(finalizer.publish(any(), any())).thenReturn(graph);
        var service = service(repository, release, () -> { }, finalizer);
        assertThat(service.publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new WorkflowTemplateContentHasher().authoringDigest(linearGraph(22L, 31L, 501L)), new WorkflowTemplateContentHasher().revisionDigest(linearGraph(22L, 31L, 501L)))).isSameAs(graph);
        var ordered = inOrder(repository, release, finalizer);
        ordered.verify(repository).findExactByVersion(22L, 31L, "actual-flow", 7);
        ordered.verify(release).compileForPublish(graph);
        var capture = org.mockito.ArgumentCaptor.forClass(WorkflowTemplateReleasePreparation.class);
        ordered.verify(finalizer).publish(org.mockito.ArgumentMatchers.eq(context()), capture.capture());
        assertThat(capture.getValue()).isInstanceOfSatisfying(PreparedWorkflowTemplateRelease.class, prepared -> {
            assertThat(prepared.templateId()).isEqualTo(501L);
            assertThat(prepared.compiledRelease().compiledPayload()).containsKeys("graph", "conditions", "edgeInputMappings", "release");
            assertThat(prepared.authoringDigest()).isEqualTo(new WorkflowTemplateContentHasher().authoringDigest(graph));
        });
        verify(repository, never()).findExactByVersionForUpdate(any(), any(), any(), anyInt());
        verify(repository, never()).save(any());
    }

    @Test
    void graphPreparationCompilesExactScopeAndNeverFallsBack() {
        var repository = new InMemoryWorkflowTemplateRepository();
        var release = compiler();
        var finalizer = mock(WorkflowTemplateReleaseFinalizer.class);
        var service = service(repository, release, () -> { }, finalizer);
        for (Long app : List.of(11L, 22L)) {
            repository.insert(linearGraph(app, null, app * 100));
            for (Long tenant : List.of(31L, 32L)) {
                repository.insert(linearGraph(app, tenant, app * 100 + tenant));
                var context = context(app, tenant, PrincipalType.SYS_USER, 77L);
                var prepared = service.preparePublish(context, "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT);
                assertThat(prepared).isInstanceOf(PreparedWorkflowTemplateRelease.class);
                assertThat(prepared.templateId()).isEqualTo(app * 100 + tenant);
                assertThat(prepared.appId()).isEqualTo(app);
                assertThat(prepared.tenantId()).isEqualTo(tenant);
                assertThat(service.preparePublish(context, "actual-flow", 7, MetadataScope.APP).templateId()).isEqualTo(app * 100);
            }
        }
        assertThatThrownBy(() -> service.preparePublish(context(22L, 33L, PrincipalType.SYS_USER, 77L), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_NOT_FOUND"));
        verifyNoInteractions(finalizer);
    }

    @Test
    void rejectsUntrustedActorAndWrongExactReadBeforeCompilation() {
        var repository = mock(WorkflowTemplateRepository.class);
        var release = mock(io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler.class);
        var finalizer = mock(WorkflowTemplateReleaseFinalizer.class);
        var service = service(repository, release, () -> { }, finalizer);
        for (Long actor : List.of(0L, -1L)) {
            assertThatThrownBy(() -> new io.saasforge.security.SecurityActor(PrincipalType.SYSTEM, actor, "Actor", null))
                    .isExactlyInstanceOf(IllegalArgumentException.class)
                    .hasMessage("registered actor id must be positive");
        }
        assertThatThrownBy(() -> service.preparePublish(context(22L, 31L, PrincipalType.CUSTOMER, 1L), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT))
                .isInstanceOf(ApplicationException.class);
        verifyNoInteractions(repository, release, finalizer);
        when(repository.findExactByVersion(22L, 31L, "actual-flow", 7)).thenReturn(Optional.of(linearGraph(11L, 31L, 501L)));
        assertThatThrownBy(() -> service.preparePublish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT)).isInstanceOf(ApplicationException.class);
        verifyNoInteractions(release, finalizer);
    }

    @Test
    void compilationGuardRunsBeforeReadOrCompilerAndIsNotConvertedToAuthorError() {
        var repository = mock(WorkflowTemplateRepository.class);
        var release = mock(io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler.class);
        var finalizer = mock(WorkflowTemplateReleaseFinalizer.class);
        WorkflowTemplateCompilationGuard guard = () -> { throw new ApplicationException(io.saasforge.error.ErrorType.CONFLICT, "BOUNDARY", "Boundary"); };
        var service = service(repository, release, guard, finalizer);
        var snapshot = linearGraph(22L, 31L, 501L);
        var command = new CreateWorkflowTemplateDraftCommand(context(), io.saasforge.metadata.MetadataScope.TENANT, "actual-flow", "Flow", WorkflowFlowMode.GRAPH, snapshot.nodes(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty());
        for (Runnable action : List.<Runnable>of(() -> service.publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new WorkflowTemplateContentHasher().authoringDigest(linearGraph(22L, 31L, 501L)), new WorkflowTemplateContentHasher().revisionDigest(linearGraph(22L, 31L, 501L))),
                () -> service.preparePublish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT), () -> service.validateDraft(context(), snapshot), () -> service.validateDraft(command))) {
            assertThatThrownBy(action::run).isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("BOUNDARY"));
        }
        verifyNoInteractions(repository, release, finalizer);
    }

    @Test
    void unavailablePortsFailClosedForCompilationAndPublication() {
        var repository = mock(WorkflowTemplateRepository.class);
        var service = new WorkflowTemplateManagementService(repository,
                new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(),
                new DefaultWorkflowFormHandlerRegistry(List.of()),
                new WorkflowFormSchemaValidator(),
                new io.saasforge.workflow.core.graph.WorkflowGraphCompiler(),
                io.saasforge.workflow.core.template.WorkflowReleaseFixtures.compiler(),
                new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher(),
                Clock.systemUTC(),
                io.saasforge.workflow.port.WorkflowTemplateCompilationGuard.unavailable(),
                io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer.unavailable(),
                java.util.List.of());
        assertThatThrownBy(() -> service.validateDraft(context(), linearGraph(22L, 31L, 501L)))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_COMPILATION_UNAVAILABLE"));
        assertThatThrownBy(() -> service.archive(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT))
                .isInstanceOfSatisfying(ApplicationException.class, e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_RELEASE_UNAVAILABLE"));
        verifyNoInteractions(repository);
    }


    @Test
    void graphPreparationPreservesDuplicateZeroOrderAndNonSequentialNextRules() {
        var original = WorkflowValidationFixtures.graph(22L, 31L, 501L, List.of(), Map.of());
        var nodes = original.nodes().stream().map(node -> new WorkflowNodeTemplate(node.nodeKey(), node.nodeName(), node.nodeType(), node.ownerType(),
                node.viewCode(), 0, true, Map.of("nextNodeKey", "not-an-edge"), node.actionSchema(), node.config(), node.extension())).toList();
        var draft = new WorkflowTemplate(original.id(), original.appId(), original.tenantId(), original.flowCode(), original.flowName(), original.flowMode(),
                original.version(), original.status(), original.serviceScope(), nodes, original.templateConfig(), original.graphDefinition(),
                original.compiledPayload(), original.contentHash(), original.description(), original.publishedAt(), original.audit());
        var repository = new InMemoryWorkflowTemplateRepository();
        repository.insert(draft);
        assertThat(service(repository, compiler(), () -> { }, WorkflowTemplateReleaseFinalizer.unavailable()).preparePublish(context(), "actual-flow", 7, MetadataScope.TENANT))
                .isInstanceOf(PreparedWorkflowTemplateRelease.class);
    }

    @Test
    void nullPersistedIdAndPublishedReadFailBeforeProviderOrFinalizer() {
        var repository = mock(WorkflowTemplateRepository.class);
        var release = mock(io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler.class);
        var finalizer = mock(WorkflowTemplateReleaseFinalizer.class);
        var service = service(repository, release, () -> { }, finalizer);
        when(repository.findExactByVersion(22L, 31L, "actual-flow", 7)).thenReturn(Optional.of(linearGraph(22L, 31L, null)));
        assertThatThrownBy(() -> service.preparePublish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT)).isInstanceOf(ApplicationException.class);
        var draft = linearGraph(22L, 31L, 501L);
        var published = new WorkflowTemplate(draft.id(), draft.appId(), draft.tenantId(), draft.flowCode(), draft.flowName(), draft.flowMode(), draft.version(),
                io.saasforge.workflow.core.WorkflowTemplateStatus.PUBLISHED, draft.serviceScope(), draft.nodes(), draft.templateConfig(), draft.graphDefinition(),
                draft.compiledPayload(), draft.contentHash(), draft.description(), WorkflowReleaseFixtures.CLOCK.instant(), draft.audit());
        when(repository.findExactByVersion(22L, 31L, "actual-flow", 7)).thenReturn(Optional.of(published));
        assertThatThrownBy(() -> service.publish(context(), "actual-flow", 7, io.saasforge.metadata.MetadataScope.TENANT, new WorkflowTemplateContentHasher().authoringDigest(linearGraph(22L, 31L, 501L)), new WorkflowTemplateContentHasher().revisionDigest(linearGraph(22L, 31L, 501L)))).isInstanceOfSatisfying(ApplicationException.class,
                e -> assertThat(e.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_STATE_CONFLICT"));
        verifyNoInteractions(release, finalizer);
    }
}
