package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.adapter.transaction.SpringTransactionalWorkflowTemplateManagementUseCase;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.form.WorkflowFormContract;
import io.saasforge.workflow.core.form.WorkflowFormException;
import io.saasforge.workflow.core.form.WorkflowFormField;
import io.saasforge.workflow.core.form.WorkflowFormFieldType;
import io.saasforge.workflow.core.form.WorkflowFormSchema;
import io.saasforge.workflow.core.form.WorkflowFormSchemaCodec;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.form.WorkflowFormSensitivity;
import io.saasforge.workflow.core.form.WorkflowFormStorage;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.graph.WorkflowGraphValidationException;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.form.WorkflowFormHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkflowTemplateManagementServiceTest {

    private static final Instant NOW = Instant.parse("2026-07-15T08:00:00Z");

    private WorkflowTemplateRepository repository;
    private WorkflowTemplateManagementService service;
    private WorkflowTemplateTransitionValidator changeRecorder;

    @BeforeEach
    void setUp() {
        repository = new InMemoryWorkflowTemplateRepository();
        changeRecorder = mock(WorkflowTemplateTransitionValidator.class);
        service = service(List.of(handler("company_registration")));
    }

    @Test
    void ordinaryAuthorsKeepBothAppAndTenantOwnersSeparateAcrossAllOperations() {
        for (Long app : List.of(11L, 22L)) {
            SecurityContext caller = context(31L, app);
            for (MetadataScope scope : java.util.List.of(MetadataScope.APP, MetadataScope.TENANT)) {
                var definition = createDraft(caller, "scoped-author", plainNode("first", 10));
                var draft = service.createDraft(new CreateWorkflowTemplateDraftCommand(caller, scope, definition.flowCode(),
                        definition.flowName(), definition.flowMode(), definition.nodes(), definition.graphDefinition()));
                Long owner = scope == MetadataScope.APP ? null : caller.tenantId();
                assertThat(draft.tenantId()).isEqualTo(owner);
                assertThat(draft.version()).isEqualTo(1);
                assertThat(service.get(caller, draft.flowCode(), 1, scope).id()).isEqualTo(draft.id());
                var hasher = new WorkflowTemplateContentHasher();
                var unchanged = service.updateDraft(new UpdateWorkflowTemplateDraftCommand(caller, scope, draft.flowCode(), 1,
                        draft.flowName(), draft.nodes(), draft.graphDefinition(), hasher.authoringDigest(draft), hasher.revisionDigest(draft)));
                assertThat(unchanged.audit()).isEqualTo(draft.audit());
                var edited = service.updateDraft(new UpdateWorkflowTemplateDraftCommand(caller, scope, draft.flowCode(), 1,
                        "Edited " + scope, draft.nodes(), draft.graphDefinition(), hasher.authoringDigest(draft), hasher.revisionDigest(draft)));
                assertThat(edited.audit().createdBy()).isEqualTo(draft.audit().createdBy());
                var prepared = service.preparePublish(caller, draft.flowCode(), 1, scope);
                var published = service.publish(caller, draft.flowCode(), 1, scope, prepared.authoringDigest(), prepared.revisionDigest());
                assertThat(published.tenantId()).isEqualTo(owner);
                assertThat(service.listVersions(caller, draft.flowCode(), scope)).singleElement()
                        .satisfies(item -> assertThat(item.scope()).isEqualTo(scope));
                assertThat(service.page(caller, new WorkflowTemplateCatalogQuery(scope, 1, 20, "scoped-author", null, null)).items())
                        .singleElement().satisfies(item -> { assertThat(item.scope()).isEqualTo(scope); assertThat(item.flowName()).isEqualTo("Edited " + scope); });
                service.archive(caller, draft.flowCode(), 1, scope);
                assertThat(service.get(caller, draft.flowCode(), 1, scope).status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
            }
        }
        assertThatThrownBy(() -> service.get(context(32L, 11L), "scoped-author", 1, MetadataScope.TENANT))
                .isInstanceOf(ApplicationException.class);
        assertThat(service.get(context(32L, 11L), "scoped-author", 1, MetadataScope.APP).tenantId()).isNull();
    }

    @Test
    void missingDigestsCannotBypassUpdateOrPublishConcurrencyChecks() {
        WorkflowTemplate draft = service.createDraft(createDraft(context(1L), "missing_digest", plainNode("first", 10)));
        var hasher = new WorkflowTemplateContentHasher();
        assertThatThrownBy(() -> service.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(1L), io.saasforge.metadata.MetadataScope.TENANT, draft.flowCode(),
                draft.version(), "Changed", draft.nodes(), draft.graphDefinition(), null, null)))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.publish(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, null, hasher.revisionDigest(draft)))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.publish(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, hasher.authoringDigest(draft), null))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void staleDraftRevisionCannotOverwriteAnotherEditorsNameChange() {
        WorkflowTemplate draft = service.createDraft(createDraft(context(1L), "revision_flow", plainNode("first", 10)));
        var hasher = new WorkflowTemplateContentHasher();
        String revision = hasher.revisionDigest(draft);
        service.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(1L), io.saasforge.metadata.MetadataScope.TENANT, draft.flowCode(), draft.version(),
                "Changed by editor A", draft.nodes(), draft.graphDefinition(), hasher.authoringDigest(draft), revision));

        assertThatThrownBy(() -> service.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(1L), io.saasforge.metadata.MetadataScope.TENANT, draft.flowCode(),
                draft.version(), "Stale editor B", draft.nodes(), draft.graphDefinition(), hasher.authoringDigest(draft), revision)))
                .isInstanceOfSatisfying(ApplicationException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_VERSION_CONFLICT"));
        assertThat(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT).flowName()).isEqualTo("Changed by editor A");
    }

    @Test
    void publishRejectsSavedRevisionDifferentFromTheOneConfirmedByEditor() {
        WorkflowTemplate draft = service.createDraft(createDraft(context(1L), "revision_flow", plainNode("first", 10)));
        var hasher = new WorkflowTemplateContentHasher();
        String revision = hasher.revisionDigest(draft);
        service.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(1L), io.saasforge.metadata.MetadataScope.TENANT, draft.flowCode(), draft.version(), "Changed after validation", draft.nodes(), draft.graphDefinition(), new WorkflowTemplateContentHasher().authoringDigest(draft), new WorkflowTemplateContentHasher().revisionDigest(draft)));

        assertThatThrownBy(() -> service.publish(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, hasher.authoringDigest(draft), revision))
                .isInstanceOfSatisfying(ApplicationException.class,
                        failure -> assertThat(failure.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_VERSION_CONFLICT"));
        assertThat(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT).status()).isEqualTo(WorkflowTemplateStatus.DRAFT);
    }

    @Test
    void publishesTheExactSavedRevisionAndKeepsAnotherAppUntouched() {
        WorkflowTemplate first = service.createDraft(createDraft(context(1L, 1L), "revision_flow", plainNode("first", 10)));
        WorkflowTemplate second = service.createDraft(createDraft(context(1L, 2L), "revision_flow", plainNode("first", 10)));
        var hasher = new WorkflowTemplateContentHasher();
        WorkflowTemplate published = service.publish(context(1L, 2L), second.flowCode(), second.version(), io.saasforge.metadata.MetadataScope.TENANT, hasher.authoringDigest(second), hasher.revisionDigest(second));
        assertThat(published.status()).isEqualTo(WorkflowTemplateStatus.PUBLISHED);
        assertThat(published.appId()).isEqualTo(2L);
        assertThat(service.get(context(1L, 1L), first.flowCode(), first.version(), io.saasforge.metadata.MetadataScope.TENANT).status()).isEqualTo(WorkflowTemplateStatus.DRAFT);
    }

    @Test
    void allocatesMonotonicTenantLocalVersionsAndKeepsTenantLookupsExact() {
        WorkflowTemplate tenantOneV1 = service.createDraft(createDraft(context(1L), "onboarding", plainNode("first", 10)));
        WorkflowTemplate tenantOneV2 = service.createDraft(createDraft(context(1L), "onboarding", plainNode("first", 10)));
        WorkflowTemplate tenantTwoV1 = service.createDraft(createDraft(context(2L), "onboarding", plainNode("first", 10)));

        assertThat(tenantOneV1.version()).isEqualTo(1);
        assertThat(tenantOneV2.version()).isEqualTo(2);
        assertThat(tenantTwoV1.version()).isEqualTo(1);
        WorkflowTemplate reloadedTenantOneV2 = service.get(context(1L), "onboarding", 2, io.saasforge.metadata.MetadataScope.TENANT);
        assertPersistedTemplateMatches(tenantOneV2, reloadedTenantOneV2);
        assertThat(service.get(context(1L), "onboarding", 2, io.saasforge.metadata.MetadataScope.TENANT).id()).isEqualTo(reloadedTenantOneV2.id());
        assertThatThrownBy(() -> service.get(context(2L), "onboarding", 2, io.saasforge.metadata.MetadataScope.TENANT))
                .isInstanceOf(ApplicationException.class)
                .extracting(error -> ((ApplicationException) error).errorCode())
                .isEqualTo("WORKFLOW_TEMPLATE_NOT_FOUND");
    }

    @Test
    void allocatesAndReadsTemplateVersionsWithinCurrentApp() {
        WorkflowTemplate appOne = service.createDraft(createDraft(
                context(1L, 1L),
                "onboarding",
                plainNode("first", 10)
        ));
        WorkflowTemplate appTwoV1 = service.createDraft(createDraft(
                context(1L, 2L),
                "onboarding",
                plainNode("first", 10)
        ));
        WorkflowTemplate appTwoV2 = service.createDraft(createDraft(
                context(1L, 2L),
                "onboarding",
                plainNode("first", 10)
        ));

        assertThat(appOne.appId()).isEqualTo(1L);
        assertThat(appOne.version()).isEqualTo(1);
        assertThat(appTwoV1.appId()).isEqualTo(2L);
        assertThat(appTwoV1.version()).isEqualTo(1);
        assertThat(appTwoV2.version()).isEqualTo(2);
        WorkflowTemplate reloadedAppOne = service.get(context(1L, 1L), "onboarding", 1, io.saasforge.metadata.MetadataScope.TENANT);
        WorkflowTemplate reloadedAppTwoV2 = service.get(context(1L, 2L), "onboarding", 2, io.saasforge.metadata.MetadataScope.TENANT);
        assertPersistedTemplateMatches(appOne, reloadedAppOne);
        assertPersistedTemplateMatches(appTwoV2, reloadedAppTwoV2);
        assertThat(service.get(context(1L, 1L), "onboarding", 1, io.saasforge.metadata.MetadataScope.TENANT).id()).isEqualTo(reloadedAppOne.id());
        assertThat(service.get(context(1L, 2L), "onboarding", 2, io.saasforge.metadata.MetadataScope.TENANT).id()).isEqualTo(reloadedAppTwoV2.id());
        assertThatThrownBy(() -> service.get(context(1L, 1L), "onboarding", 2, io.saasforge.metadata.MetadataScope.TENANT))
                .isInstanceOf(ApplicationException.class)
                .extracting(error -> ((ApplicationException) error).errorCode())
                .isEqualTo("WORKFLOW_TEMPLATE_NOT_FOUND");
    }

    @Test
    void createsGraphDraftWithExplicitFlowModeAndGraphDefinition() {
        WorkflowGraphDefinition graphDefinition = new WorkflowGraphDefinition(
                List.of(new WorkflowGraphEdge("first_to_second", "first", "ok", "second", Map.of())),
                Map.of("maxNodes", 20),
                Map.of("first", Map.of("x", 10))
        );
        CreateWorkflowTemplateDraftCommand command = new CreateWorkflowTemplateDraftCommand(
                context(1L),io.saasforge.metadata.MetadataScope.TENANT,
                "agent_onboarding",
                "Agent Onboarding",
                WorkflowFlowMode.GRAPH,
                List.of(plainNode("first", 10), plainNode("second", 20)),
                graphDefinition
        );

        WorkflowTemplate draft = service.createDraft(command);

        assertThat(draft.flowMode()).isEqualTo(WorkflowFlowMode.GRAPH);
        assertThat(draft.graphDefinition().edges()).containsExactlyElementsOf(graphDefinition.edges());
    }

    @Test
    void validatesGraphDraftWithoutPersistingTemplate() {
        CreateWorkflowTemplateDraftCommand command = new CreateWorkflowTemplateDraftCommand(
                context(1L),io.saasforge.metadata.MetadataScope.TENANT,
                "agent_onboarding",
                "Agent Onboarding",
                WorkflowFlowMode.GRAPH,
                List.of(
                        graphNode("start", WorkflowNodeType.START, 10),
                        graphNode("done", WorkflowNodeType.END, 20)
                ),
                new WorkflowGraphDefinition(
                        List.of(new WorkflowGraphEdge("start_done", "start", "success", "done", Map.of())),
                        Map.of("maxNodeExecutions", 20),
                        Map.of()
                )
        );

        WorkflowTemplateValidationResult result = service.validateDraft(command);

        assertThat(result.valid()).isTrue();
        assertThat(result.errors()).isEmpty();
        assertThat(repository.findLatestTenantVersion(1L, 1L, "agent_onboarding")).isEmpty();
    }

    @Test
    void returnsValidationErrorsForInvalidGraphDraft() {
        CreateWorkflowTemplateDraftCommand command = new CreateWorkflowTemplateDraftCommand(
                context(1L),io.saasforge.metadata.MetadataScope.TENANT,
                "agent_onboarding",
                "Agent Onboarding",
                WorkflowFlowMode.GRAPH,
                List.of(graphNode("done", WorkflowNodeType.END, 10)),
                WorkflowGraphDefinition.empty()
        );

        WorkflowTemplateValidationResult result = service.validateDraft(command);

        assertThat(result.valid()).isFalse();
        assertThat(result.errors()).singleElement()
                .satisfies(error -> {
                    assertThat(error.code()).isEqualTo("WORKFLOW_TEMPLATE_INVALID");
                    assertThat(error.message()).contains("START");
                });
    }

    @Test
    void pagesTemplateCatalogAndListsVersionsWithinCurrentScope() {
        WorkflowTemplate appOneDraft = service.createDraft(new CreateWorkflowTemplateDraftCommand(
                context(1L, 1L),io.saasforge.metadata.MetadataScope.TENANT,
                "agent_onboarding",
                "Agent Onboarding",
                WorkflowFlowMode.GRAPH,
                List.of(
                        graphNode("start", WorkflowNodeType.START, 10),
                        graphNode("done", WorkflowNodeType.END, 20)
                ),
                new WorkflowGraphDefinition(
                        List.of(new WorkflowGraphEdge("start_done", "start", "success", "done", Map.of())),
                        Map.of("maxNodeExecutions", 20),
                        Map.of()
                )
        ));
        WorkflowTemplate appOnePublished = service.publish(context(1L, 1L), appOneDraft.flowCode(), appOneDraft.version(), io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(service.get(context(1L, 1L), appOneDraft.flowCode(), appOneDraft.version(), io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(service.get(context(1L, 1L), appOneDraft.flowCode(), appOneDraft.version(), io.saasforge.metadata.MetadataScope.TENANT)));
        service.createDraft(new CreateWorkflowTemplateDraftCommand(
                context(1L, 1L),io.saasforge.metadata.MetadataScope.TENANT,
                "agent_onboarding",
                "Agent Onboarding Draft",
                WorkflowFlowMode.GRAPH,
                appOneDraft.nodes(),
                appOneDraft.graphDefinition()
        ));
        service.createDraft(createDraft(context(1L, 2L), "agent_onboarding", plainNode("other", 10)));

        WorkflowTemplateCatalogPage page = service.page(context(1L, 1L), new WorkflowTemplateCatalogQuery(io.saasforge.metadata.MetadataScope.TENANT,
                1,
                20,
                "agent",
                WorkflowFlowMode.GRAPH,
                null
        ));
        List<WorkflowTemplateVersionItem> versions = service.listVersions(context(1L, 1L), "agent_onboarding", io.saasforge.metadata.MetadataScope.TENANT);

        assertThat(page.total()).isEqualTo(1);
        assertThat(page.items()).singleElement()
                .satisfies(item -> {
                    assertThat(item.flowCode()).isEqualTo("agent_onboarding");
                    assertThat(item.latestVersion()).isEqualTo(2);
                    assertThat(item.latestStatus()).isEqualTo(WorkflowTemplateStatus.DRAFT);
                    assertThat(item.publishedVersion()).isEqualTo(appOnePublished.version());
                });
        assertThat(versions).extracting(WorkflowTemplateVersionItem::version).containsExactly(2, 1);
        assertThat(versions).extracting(WorkflowTemplateVersionItem::flowMode).containsOnly(WorkflowFlowMode.GRAPH);
    }

    @Test
    void rejectsPublishingInvalidGraphTemplate() {
        WorkflowTemplate draft = service.createDraft(new CreateWorkflowTemplateDraftCommand(
                context(1L),io.saasforge.metadata.MetadataScope.TENANT,
                "agent_onboarding",
                "Agent Onboarding",
                WorkflowFlowMode.GRAPH,
                List.of(graphNode("profile", WorkflowNodeType.FORM, 10), graphNode("done", WorkflowNodeType.END, 20)),
                new WorkflowGraphDefinition(
                        List.of(new WorkflowGraphEdge("profile_done", "profile", "ok", "done", Map.of())),
                        Map.of("maxNodes", 20),
                        Map.of()
                )
        ));

        assertThatThrownBy(() -> service.publish(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT))))
                .isInstanceOf(WorkflowGraphValidationException.class)
                .hasMessageContaining("exactly one START");
    }


    @Test
    void rejectsInvalidFormSchemaStructureWhenSavingDraft() {
        WorkflowFormField field = textField("duplicate");
        WorkflowNodeTemplate node = nodeWithSchema(new WorkflowFormSchema(
                "unregistered_draft_form",
                1,
                List.of(field, field)
        ));

        assertThatThrownBy(() -> service.createDraft(createDraft(
                context(1L), "onboarding", node
        ))).isInstanceOfSatisfying(ApplicationException.class,
                exception -> assertThat(exception.errorCode())
                        .isEqualTo("WORKFLOW_TEMPLATE_INVALID"));
    }

    @Test
    void rejectsPublishingSchemaWithoutRegisteredHandler() {
        WorkflowTemplateManagementService noHandlers = service(List.of());
        WorkflowTemplate draft = noHandlers.createDraft(createDraft(
                context(1L), "onboarding", nodeWithForm("unknown_form")
        ));

        assertThatThrownBy(() -> noHandlers.publish(context(1L), draft.flowCode(), draft.version(), MetadataScope.TENANT, new WorkflowTemplateContentHasher().authoringDigest(draft), new WorkflowTemplateContentHasher().revisionDigest(draft)))
                .isInstanceOfSatisfying(WorkflowFormException.class,
                        exception -> assertThat(exception.errorCode())
                                .isEqualTo("WORKFLOW_FORM_HANDLER_NOT_FOUND"));
    }

    @Test
    void publishedTemplateCannotBeEditedInPlace() {
        WorkflowTemplate draft = service.createDraft(createDraft(
                context(1L), "onboarding", nodeWithForm("company_registration")
        ));
        WorkflowTemplate published = service.publish(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)));

        assertThat(published.status()).isEqualTo(WorkflowTemplateStatus.PUBLISHED);
        assertThat(published.publishedAt()).isEqualTo(NOW);
        assertThatThrownBy(() -> service.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(1L), io.saasforge.metadata.MetadataScope.TENANT, draft.flowCode(), draft.version(), "Changed", draft.nodes(), draft.graphDefinition(), new WorkflowTemplateContentHasher().authoringDigest(draft), new WorkflowTemplateContentHasher().revisionDigest(draft)))).isInstanceOf(ApplicationException.class)
                .hasMessageContaining("published");
    }

    @Test
    void archiveOnlyAcceptsPublishedTemplateAndLeavesContentImmutable() {
        WorkflowTemplate draft = service.createDraft(createDraft(
                context(1L), "onboarding", nodeWithForm("company_registration")
        ));

        assertThatThrownBy(() -> service.archive(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT))
                .isInstanceOf(ApplicationException.class);

        WorkflowTemplate published = service.publish(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)));
        WorkflowTemplate archived = service.archive(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT);

        assertThat(archived.status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
        assertThat(archived.nodes()).isEqualTo(published.nodes());
        assertThat(archived.publishedAt()).isEqualTo(published.publishedAt());
    }

    @Test
    void rejectsArchivingPublishedTemplateReferencedByActiveRunInCurrentScope() {
        InMemoryWorkflowInstanceRepository instanceRepository = new InMemoryWorkflowInstanceRepository();
        service = service(List.of(handler("company_registration")), instanceRepository);
        WorkflowTemplate draft = service.createDraft(createDraft(
                context(1L, 1L), "onboarding", nodeWithForm("company_registration")
        ));
        WorkflowTemplate published = service.publish(context(1L, 1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(service.get(context(1L, 1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(service.get(context(1L, 1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)));
        instanceRepository.save(activeRun(
                1L,
                1L,
                9001L,
                published.flowCode(),
                published.flowMode(),
                published.version()
        ));

        assertThatThrownBy(() -> service.archive(context(1L, 1L), published.flowCode(), published.version(), io.saasforge.metadata.MetadataScope.TENANT))
                .isInstanceOfSatisfying(ApplicationException.class, exception -> {
                    assertThat(exception.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_IN_USE");
                    assertThat(exception.getMessage()).contains("active workflow runs");
                });
    }

    @Test
    void concurrentPublishSerializesTemplateStateTransition() throws Exception {
        LockingWorkflowTemplateRepository lockingRepository = new LockingWorkflowTemplateRepository();
        repository = lockingRepository;
        service = service(List.of(handler("company_registration")));
        WorkflowTemplate draft = service.createDraft(createDraft(
                context(1L), "onboarding", nodeWithForm("company_registration")
        ));
        lockingRepository.coordinateUnlockedReads();
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);
            Future<?> first = executor.submit(() -> publishConcurrently(draft, ready, start, successes, conflicts));
            Future<?> second = executor.submit(() -> publishConcurrently(draft, ready, start, successes, conflicts));
            ready.await();
            start.countDown();
            first.get();
            second.get();
        }

        assertThat(successes).hasValue(1);
        assertThat(conflicts).hasValue(1);
        lockingRepository.stopCoordinatingUnlockedReads();
        assertThat(repository.findByVersion(1L, 1L, draft.flowCode(), draft.version()))
                .get()
                .extracting(WorkflowTemplate::status)
                .isEqualTo(WorkflowTemplateStatus.PUBLISHED);
    }

    @Test
    void editAndFinalizationUseLocksWhilePublicationPreparationUsesOneUnlockedRead() {
        WorkflowTemplate draft = service.createDraft(createDraft(
                context(1L), "onboarding", nodeWithForm("company_registration")
        ));
        LockTrackingWorkflowTemplateRepository trackingRepository =
                new LockTrackingWorkflowTemplateRepository(draft);
        repository = trackingRepository;
        service = service(List.of(handler("company_registration")));

        var edited = service.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(1L), io.saasforge.metadata.MetadataScope.TENANT, draft.flowCode(), draft.version(), "Updated", draft.nodes(), draft.graphDefinition(), new WorkflowTemplateContentHasher().authoringDigest(draft), new WorkflowTemplateContentHasher().revisionDigest(draft)));
        service.publish(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(edited), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(edited));
        service.archive(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT);

        assertThat(trackingRepository.lockingReads).hasValue(3);
        assertThat(trackingRepository.unlockedReads).hasValue(1);
    }

    @Test
    void lockingTestAdaptersKeepTenantTransitionsExact() {
        WorkflowTemplate appShared = new WorkflowTemplate(null, 1L, null, "shared_onboarding", "Shared onboarding", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 1, WorkflowTemplateStatus.DRAFT, null, List.of(plainNode("first", 10)), Map.of(), io.saasforge.workflow.core.graph.WorkflowGraphDefinition.empty(), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowTemplateManagementServiceTest"), java.time.Instant.EPOCH));
        LockingWorkflowTemplateRepository lockingRepository = new LockingWorkflowTemplateRepository();
        lockingRepository.insert(appShared);
        try {
            assertThat(lockingRepository.findByVersionForUpdate(1L, 1L, "shared_onboarding", 1)).isEmpty();
        } finally {
            lockingRepository.releaseCurrentThreadLock();
        }
        LockTrackingWorkflowTemplateRepository trackingRepository =
                new LockTrackingWorkflowTemplateRepository(appShared);

        assertThat(trackingRepository.findByVersionForUpdate(1L, 1L, "shared_onboarding", 1)).isEmpty();
        assertThat(trackingRepository.lockingReads).hasValue(1);
        assertThat(trackingRepository.unlockedReads).hasValue(0);
    }

    @Test
    void validatesCurrentHandlerContractAgainWhenPublishing() {
        WorkflowTemplate draft = service.createDraft(createDraft(
                context(1L), "onboarding", nodeWithForm("company_registration")
        ));
        service = service(List.of(handlerWithRequiredCoreField("company_registration", "missing")));

        assertThatThrownBy(() -> service.publish(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT))))
                .isInstanceOfSatisfying(WorkflowFormException.class,
                        exception -> assertThat(exception.errorCode())
                                .isEqualTo("WORKFLOW_FORM_VALIDATION_FAILED"));
    }

    @Test
    void rejectsMalformedFormActionPolicyWhenSavingDraft() {
        WorkflowNodeTemplate valid = nodeWithForm("company_registration");
        WorkflowNodeTemplate malformed = new WorkflowNodeTemplate(valid.nodeKey(), valid.nodeName(), io.saasforge.workflow.core.graph.WorkflowNodeType.FORM, valid.ownerType(), valid.viewCode(), valid.sortNo(), valid.required(), valid.nextRules(), Map.of("actions", "submit"), valid.config(), valid.extension());

        assertThatThrownBy(() -> service.createDraft(createDraft(
                context(1L), "onboarding", malformed
        ))).isInstanceOf(ApplicationException.class)
                .extracting(error -> ((ApplicationException) error).errorCode())
                .isEqualTo("WORKFLOW_TEMPLATE_INVALID");
    }

    @Test
    void transactionalUseCaseVerifiesEveryPersistedStateTransition() {
        WorkflowTemplateTransitionValidator recorder = new WorkflowTemplateTransitionValidator(repository);
        changeRecorder = recorder;
        service = service(List.of(handler("company_registration")));
        WorkflowTemplateManagementUseCase useCase = new SpringTransactionalWorkflowTemplateManagementUseCase(
                service,
                recorder
        );

        WorkflowTemplate created = useCase.createDraft(createDraft(
                context(1L), "onboarding", nodeWithForm("company_registration")
        ));
        useCase.updateDraft(new UpdateWorkflowTemplateDraftCommand(context(1L), io.saasforge.metadata.MetadataScope.TENANT, "onboarding", created.version(), "Updated", created.nodes(), created.graphDefinition(), new WorkflowTemplateContentHasher().authoringDigest(created), new WorkflowTemplateContentHasher().revisionDigest(created)));
        useCase.publish(context(1L), "onboarding", created.version(), io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(useCase.get(context(1L), "onboarding", created.version(), io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(useCase.get(context(1L), "onboarding", created.version(), io.saasforge.metadata.MetadataScope.TENANT)));
        useCase.archive(context(1L), "onboarding", created.version(), io.saasforge.metadata.MetadataScope.TENANT);

        var archived = repository.findExactByVersion(created.appId(), created.tenantId(), created.flowCode(), created.version()).orElseThrow();
        assertThat(archived.status()).isEqualTo(WorkflowTemplateStatus.ARCHIVED);
        assertThat(archived.audit().versionNo()).isEqualTo(3);

    }

    private WorkflowTemplateManagementService service(List<WorkflowFormHandler> handlers) {
        return service(handlers, new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository());
    }

    private WorkflowTemplateManagementService service(
            List<WorkflowFormHandler> handlers,
            WorkflowInstanceRepository instanceRepository
    ) {
        return WorkflowReleaseFixtures.configured(
                repository,
                instanceRepository,
                new DefaultWorkflowFormHandlerRegistry(handlers),
                new WorkflowFormSchemaValidator(),
                new io.saasforge.workflow.core.graph.WorkflowGraphCompiler(),
                WorkflowReleaseFixtures.compiler(),
                new WorkflowTemplateContentHasher(),
                Clock.fixed(NOW, ZoneOffset.UTC),
                changeRecorder
        );
    }

    private WorkflowInstance activeRun(
            Long tenantId,
            Long sourceAppId,
            Long instanceId,
            String flowCode,
            WorkflowFlowMode flowMode,
            int flowVersion
    ) {
        return new WorkflowInstance(tenantId, sourceAppId, instanceId, flowCode, flowMode, flowVersion, WorkflowInstanceStatus.ACTIVE, NOW, null, null, NOW, NOW, 0, flowMode == WorkflowFlowMode.GRAPH ? 1L : null, flowMode == WorkflowFlowMode.GRAPH ? "sha256:" + "a".repeat(64) : null);
    }

    private void publishConcurrently(
            WorkflowTemplate draft,
            CountDownLatch ready,
            CountDownLatch start,
            AtomicInteger successes,
            AtomicInteger conflicts
    ) {
        ready.countDown();
        try {
            start.await();
            service.publish(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT, new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().authoringDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)), new io.saasforge.workflow.core.template.WorkflowTemplateContentHasher().revisionDigest(service.get(context(1L), draft.flowCode(), draft.version(), io.saasforge.metadata.MetadataScope.TENANT)));
            successes.incrementAndGet();
        } catch (ApplicationException exception) {
            assertThat(exception.errorCode()).isEqualTo("WORKFLOW_TEMPLATE_STATE_CONFLICT");
            conflicts.incrementAndGet();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        } finally {
            if (repository instanceof LockingWorkflowTemplateRepository lockingRepository) {
                lockingRepository.releaseCurrentThreadLock();
            }
        }
    }

    private static final class LockingWorkflowTemplateRepository implements WorkflowTemplateRepository {
        @Override public java.util.List<HistoryRevision> pageExactHistory(Long appId, Long tenant, String code, int offset, int limit) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public long countExactHistory(Long appId, Long tenant, String code) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public java.util.Optional<HistoryRevision> findExactHistory(Long appId, Long tenant, String code, Long id) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public java.util.Optional<io.saasforge.workflow.core.WorkflowTemplate> findExactLatest(Long appId, Long tenant, String code, boolean published) { return delegate.findExactLatest(appId, tenant, code, published); }

        @Override
        public java.util.Optional<io.saasforge.workflow.core.WorkflowTemplate> findByIdForRuntime(Long appId, Long tenantId, Long templateId) {
            return delegate.findByIdForRuntime(appId, tenantId, templateId);
        }
        @Override
        public java.util.Optional<io.saasforge.workflow.core.WorkflowTemplate> findCurrentPublishedForStart(Long appId, Long tenantId, String flowCode) {
            return delegate.findCurrentPublishedForStart(appId, tenantId, flowCode);
        }
        @Override
        public io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage page(Long appId, Long tenantId, io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery query) {
            return delegate.page(appId, tenantId, query);
        }
        @Override
        public java.util.List<io.saasforge.workflow.core.template.WorkflowTemplateVersionItem> listVersions(Long appId, Long tenantId, String flowCode) {
            return delegate.listVersions(appId, tenantId, flowCode);
        }


        private final InMemoryWorkflowTemplateRepository delegate = new InMemoryWorkflowTemplateRepository();
        private final ReentrantLock transitionLock = new ReentrantLock();
        private volatile CountDownLatch unlockedReads;

        void coordinateUnlockedReads() {
            unlockedReads = new CountDownLatch(2);
        }

        void stopCoordinatingUnlockedReads() {
            unlockedReads = null;
        }

        void releaseCurrentThreadLock() {
            if (transitionLock.isHeldByCurrentThread()) {
                transitionLock.unlock();
            }
        }

        @Override
        public Optional<WorkflowTemplate> findByVersion(Long appId, Long tenantId, String flowCode, int version) {
            Optional<WorkflowTemplate> template = delegate.findByVersion(appId, tenantId, flowCode, version);
            CountDownLatch reads = unlockedReads;
            if (reads != null) {
                reads.countDown();
                try {
                    reads.await();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(exception);
                }
            }
            return template;
        }

        @Override
        public Optional<WorkflowTemplate> findByVersionForUpdate(Long appId, Long tenantId, String flowCode, int version) {
            transitionLock.lock();
            return delegate.findByVersionForUpdate(appId, tenantId, flowCode, version);
        }

        @Override
        public void save(WorkflowTemplate template) {
            try {
                delegate.save(template);
            } finally {
                releaseCurrentThreadLock();
            }
        }

        @Override
        public void insert(WorkflowTemplate template) {
            delegate.insert(template);
        }

        @Override
        public Optional<WorkflowTemplate> findExactByVersion(Long app, Long owner, String flow, int version) {
            Optional<WorkflowTemplate> result = delegate.findExactByVersion(app, owner, flow, version);
            CountDownLatch reads = unlockedReads;
            if (reads != null) {
                reads.countDown();
                try { reads.await(); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); throw new AssertionError(exception); }
            }
            return result;
        }

        @Override
        public Optional<LockedWorkflowTemplateRevision> findExactByVersionForUpdate(Long app, Long owner, String flow, int version) {
            transitionLock.lock();
            return delegate.findExactByVersionForUpdate(app, owner, flow, version);
        }

        @Override
        public boolean publishExact(LockedWorkflowTemplateRevision revision, WorkflowTemplatePublicationFields fields) {
            try { return delegate.publishExact(revision, fields); } finally { releaseCurrentThreadLock(); }
        }

        @Override public boolean publishSealedExact(LockedWorkflowTemplateRevision revision, WorkflowTemplatePublicationFields fields) {
            try { return delegate.publishSealedExact(revision, fields); } finally { releaseCurrentThreadLock(); }
        }
        @Override public boolean compileSealedExact(LockedWorkflowTemplateRevision revision, WorkflowTemplateCompilationFields fields) {
            try { return delegate.compileSealedExact(revision, fields); } finally { releaseCurrentThreadLock(); }
        }

        @Override
        public boolean archiveExact(LockedWorkflowTemplateRevision revision, io.saasforge.workflow.core.template.WorkflowTemplateModification modification) {
            try { return delegate.archiveExact(revision, modification); } finally { releaseCurrentThreadLock(); }
        }

        @Override
        public Optional<WorkflowTemplate> findCurrentPublished(Long appId, Long tenantId, String flowCode) {
            return delegate.findCurrentPublished(appId, tenantId, flowCode);
        }

        @Override
        public Optional<WorkflowTemplate> findLatestTenantVersion(Long appId, Long tenantId, String flowCode) {
            return delegate.findLatestTenantVersion(appId, tenantId, flowCode);
        }
    }

    private static final class LockTrackingWorkflowTemplateRepository implements WorkflowTemplateRepository {
        @Override public java.util.List<HistoryRevision> pageExactHistory(Long appId, Long tenant, String code, int offset, int limit) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public long countExactHistory(Long appId, Long tenant, String code) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public java.util.Optional<HistoryRevision> findExactHistory(Long appId, Long tenant, String code, Long id) { throw new UnsupportedOperationException("History tested in PostgreSQL"); }
        @Override public java.util.Optional<io.saasforge.workflow.core.WorkflowTemplate> findExactLatest(Long appId, Long tenant, String code, boolean published) { return delegate.findExactLatest(appId, tenant, code, published); }

        @Override
        public java.util.Optional<io.saasforge.workflow.core.WorkflowTemplate> findByIdForRuntime(Long appId, Long tenantId, Long templateId) {
            return delegate.findByIdForRuntime(appId, tenantId, templateId);
        }
        @Override
        public java.util.Optional<io.saasforge.workflow.core.WorkflowTemplate> findCurrentPublishedForStart(Long appId, Long tenantId, String flowCode) {
            return delegate.findCurrentPublishedForStart(appId, tenantId, flowCode);
        }
        @Override
        public io.saasforge.workflow.core.template.WorkflowTemplateCatalogPage page(Long appId, Long tenantId, io.saasforge.workflow.core.template.WorkflowTemplateCatalogQuery query) {
            return delegate.page(appId, tenantId, query);
        }
        @Override
        public java.util.List<io.saasforge.workflow.core.template.WorkflowTemplateVersionItem> listVersions(Long appId, Long tenantId, String flowCode) {
            return delegate.listVersions(appId, tenantId, flowCode);
        }


        private final InMemoryWorkflowTemplateRepository delegate = new InMemoryWorkflowTemplateRepository();
        private final AtomicInteger lockingReads = new AtomicInteger();
        private final AtomicInteger unlockedReads = new AtomicInteger();

        private LockTrackingWorkflowTemplateRepository(WorkflowTemplate initial) {
            delegate.insert(initial);
        }

        @Override
        public void save(WorkflowTemplate template) {
            delegate.save(template);
        }

        @Override
        public void insert(WorkflowTemplate template) {
            delegate.insert(template);
        }

        @Override
        public Optional<WorkflowTemplate> findExactByVersion(Long app, Long owner, String flow, int version) {
            unlockedReads.incrementAndGet();
            return delegate.findExactByVersion(app, owner, flow, version);
        }

        @Override
        public Optional<LockedWorkflowTemplateRevision> findExactByVersionForUpdate(Long app, Long owner, String flow, int version) {
            lockingReads.incrementAndGet();
            return delegate.findExactByVersionForUpdate(app, owner, flow, version);
        }

        @Override
        public boolean publishExact(LockedWorkflowTemplateRevision revision, WorkflowTemplatePublicationFields fields) {
            return delegate.publishExact(revision, fields);
        }

        @Override public boolean publishSealedExact(LockedWorkflowTemplateRevision revision, WorkflowTemplatePublicationFields fields) {
            return delegate.publishSealedExact(revision, fields);
        }
        @Override public boolean compileSealedExact(LockedWorkflowTemplateRevision revision, WorkflowTemplateCompilationFields fields) {
            return delegate.compileSealedExact(revision, fields);
        }

        @Override
        public boolean archiveExact(LockedWorkflowTemplateRevision revision, io.saasforge.workflow.core.template.WorkflowTemplateModification modification) {
            return delegate.archiveExact(revision, modification);
        }

        @Override
        public Optional<WorkflowTemplate> findCurrentPublished(Long appId, Long tenantId, String flowCode) {
            return delegate.findCurrentPublished(appId, tenantId, flowCode);
        }

        @Override
        public Optional<WorkflowTemplate> findByVersion(Long appId, Long tenantId, String flowCode, int version) {
            unlockedReads.incrementAndGet();
            return delegate.findByVersion(appId, tenantId, flowCode, version);
        }

        @Override
        public Optional<WorkflowTemplate> findByVersionForUpdate(Long appId, Long tenantId, String flowCode, int version) {
            lockingReads.incrementAndGet();
            return delegate.findByVersionForUpdate(appId, tenantId, flowCode, version);
        }

        @Override
        public Optional<WorkflowTemplate> findLatestTenantVersion(Long appId, Long tenantId, String flowCode) {
            return delegate.findLatestTenantVersion(appId, tenantId, flowCode);
        }
    }

    private CreateWorkflowTemplateDraftCommand createDraft(
            SecurityContext context,
            String flowCode,
            WorkflowNodeTemplate node
    ) {
        return new CreateWorkflowTemplateDraftCommand(context, io.saasforge.metadata.MetadataScope.TENANT, flowCode, "Onboarding", WorkflowFlowMode.GRAPH,
                List.of(graphNode("start", WorkflowNodeType.START, 0), node, graphNode("end", WorkflowNodeType.END, 99)),
                new WorkflowGraphDefinition(List.of(new WorkflowGraphEdge("open", "start", "success", node.nodeKey(), Map.of()),
                        new WorkflowGraphEdge("done", node.nodeKey(), "ok", "end", Map.of())), Map.of(), Map.of()));
    }

    private void assertPersistedTemplateMatches(WorkflowTemplate returned, WorkflowTemplate reloaded) {
        assertThat(returned.id()).isPositive().isEqualTo(reloaded.id());
        assertThat(reloaded.id()).isNotNull().isPositive();
        assertThat(reloaded)
                .usingRecursiveComparison()
                .ignoringFields("id")
                .isEqualTo(returned);
    }

    private WorkflowNodeTemplate plainNode(String nodeKey, int sortNo) {
        return new WorkflowNodeTemplate(nodeKey, "Node " + nodeKey, io.saasforge.workflow.core.graph.WorkflowNodeType.FORM, WorkflowOwnerType.CUSTOMER, "workflow.form", sortNo, true, Map.of("mode", "sequence"), Map.of(), Map.of(), Map.of());
    }

    private WorkflowNodeTemplate graphNode(String nodeKey, WorkflowNodeType nodeType, int sortNo) {
        return new WorkflowNodeTemplate(
                nodeKey,
                "Node " + nodeKey,
                nodeType,
                WorkflowOwnerType.PLATFORM,
                "workflow." + nodeKey,
                sortNo,
                true,
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of()
        );
    }

    private WorkflowNodeTemplate nodeWithForm(String formCode) {
        return nodeWithSchema(new WorkflowFormSchema(formCode, 1, List.of(textField("companyNameEn"))));
    }

    private WorkflowFormField textField(String key) {
        return new WorkflowFormField(
                key,
                WorkflowFormFieldType.TEXT,
                WorkflowFormStorage.CORE,
                "Company name",
                true,
                WorkflowFormSensitivity.NORMAL,
                null,
                120,
                null,
                null,
                null,
                null,
                null,
                List.of(),
                null,
                List.of(),
                List.of()
        );
    }

    private WorkflowNodeTemplate nodeWithSchema(WorkflowFormSchema schema) {
        return new WorkflowNodeTemplate("company", "Company", io.saasforge.workflow.core.graph.WorkflowNodeType.FORM, WorkflowOwnerType.CUSTOMER, "workflow.form", 10, true, Map.of("mode", "sequence"), Map.of(), Map.of("form", WorkflowFormSchemaCodec.encode(schema)), Map.of());
    }

    private WorkflowFormHandler handler(String formCode) {
        return handlerWithRequiredCoreField(formCode, "companyNameEn");
    }

    private WorkflowFormHandler handlerWithRequiredCoreField(String formCode, String field) {
        WorkflowFormHandler handler = mock(WorkflowFormHandler.class);
        WorkflowFormContract contract = new WorkflowFormContract(
                formCode,
                1,
                1,
                Map.of(field, WorkflowFormFieldType.TEXT),
                Set.of(field),
                Map.of(field, Set.of(WorkflowFormSensitivity.NORMAL)),
                false,
                Set.of(),
                Set.of(),
                Set.of(),
                Set.of()
        );
        when(handler.formCode()).thenReturn(formCode);
        when(handler.contract()).thenReturn(contract);
        return handler;
    }

    private SecurityContext context(Long tenantId) {
        return context(tenantId, 1L);
    }

    private SecurityContext context(Long tenantId, Long appId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "PLATFORM", "Tenant", 1),
                new io.saasforge.security.AppContext(
                        appId,
                        "app-" + appId,
                        "App " + appId,
                        0L
                ),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 1001L, "Admin", "INTERNAL"),
                Set.of(),
                Set.of(),
                List.of(),
                "trace-template"
        );
    }
}
