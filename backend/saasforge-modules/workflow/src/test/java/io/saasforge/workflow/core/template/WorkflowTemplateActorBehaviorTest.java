package io.saasforge.workflow.core.template;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.adapter.registry.DefaultWorkflowFormHandlerRegistry;
import io.saasforge.workflow.adapter.transaction.SpringTransactionalWorkflowTemplateManagementUseCase;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowTemplateActorBehaviorTest {
    @Test
    void registeredMaintenanceIdentityCannotBeMixedWithAnUnregisteredExecutionSource() {
        assertThatThrownBy(() -> new MetadataMaintenanceActor(PrincipalType.SYS_USER, 71L,
                "job:72"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private final InMemoryWorkflowTemplateRepository repository = new InMemoryWorkflowTemplateRepository();
    private final WorkflowTemplateTransitionValidator recorder = new WorkflowTemplateTransitionValidator(repository);
    private final WorkflowTemplateManagementService service = WorkflowReleaseFixtures.configured(repository,
            new io.saasforge.workflow.adapter.memory.InMemoryWorkflowInstanceRepository(),
            new DefaultWorkflowFormHandlerRegistry(List.of()), new WorkflowFormSchemaValidator(),
            new io.saasforge.workflow.core.graph.WorkflowGraphCompiler(), WorkflowReleaseFixtures.compiler(),
            new WorkflowTemplateContentHasher(), WorkflowReleaseFixtures.CLOCK, recorder);
    private final SpringTransactionalWorkflowTemplateManagementUseCase useCase =
            new SpringTransactionalWorkflowTemplateManagementUseCase(service, recorder);

    @Test
    void ordinaryDraftCreationStoresTheTrustedAuthorAndInitialAudit() {
        var draft = useCase.createDraft(command(context(11L, 71L), "trusted_actor"));
        Object audit = audit(draft);
        assertActor(property(audit, "createdBy"), "SYS_USER", 71L);
        assertActor(property(audit, "updatedBy"), "SYS_USER", 71L);
        assertThat(property(audit, "createdAt")).isEqualTo(Instant.parse("2026-08-31T01:00:00Z"));
        assertThat(property(audit, "updatedAt")).isEqualTo(property(audit, "createdAt"));
        assertThat(property(audit, "versionNo")).isEqualTo(0L);
        assertThat(audit(repository.findExactByVersion(11L, 31L, "trusted_actor", 1).orElseThrow())).isEqualTo(audit);
    }

    @Test
    void actualDraftEditsPreserveCreationAndStoreTheCurrentEditor() {
        var original = useCase.createDraft(command(context(11L, 71L), "edited_actor"));
        var changed = useCase.updateDraft(update(context(11L, 72L), original, "Changed name"));
        assertThat(property(audit(changed), "createdBy")).isEqualTo(property(audit(original), "createdBy"));
        assertThat(property(audit(changed), "createdAt")).isEqualTo(property(audit(original), "createdAt"));
        assertActor(property(audit(changed), "updatedBy"), "SYS_USER", 72L);
        assertThat(property(audit(changed), "versionNo")).isEqualTo(1L);
        assertThat(audit(repository.findExactByVersion(11L, 31L, "edited_actor", 1).orElseThrow())).isEqualTo(audit(changed));
    }

    @Test
    void unchangedDraftDoesNotAdvanceTheMaintenanceCounter() {
        var original = useCase.createDraft(command(context(11L, 71L), "unchanged_actor"));
        var unchanged = useCase.updateDraft(update(context(11L, 72L), original, original.flowName()));
        assertThat(repository.findExactByVersionForUpdate(11L, 31L, "unchanged_actor", 1).orElseThrow().versionNo()).isZero();
        assertThat(unchanged).isSameAs(original);
        assertThat(unchanged.audit().versionNo()).isZero();
    }

    @Test
    void sameCodeAcrossTwoAppsHasIndependentCreationAndMaintenanceActors() {
        var appOne = useCase.createDraft(command(context(11L, 71L), "same_actor"));
        var appTwo = useCase.createDraft(command(context(12L, 81L), "same_actor"));
        useCase.updateDraft(update(context(12L, 82L), appTwo, "App two changed"));
        var untouched = repository.findExactByVersion(11L, 31L, "same_actor", 1).orElseThrow();
        var changed = repository.findExactByVersion(12L, 31L, "same_actor", 1).orElseThrow();
        assertThat(untouched).isEqualTo(appOne);
        assertActor(property(audit(untouched), "updatedBy"), "SYS_USER", 71L);
        assertActor(property(audit(changed), "createdBy"), "SYS_USER", 81L);
        assertActor(property(audit(changed), "updatedBy"), "SYS_USER", 82L);
        assertThat(property(audit(changed), "versionNo")).isEqualTo(1L);
    }

    @Test
    void ordinaryAuthoringRejectsFictitiousRegisteredSystemIdentities() {
        var fictitious = WorkflowReleaseFixtures.context(11L, 31L, PrincipalType.SYSTEM, 99L);
        assertThatThrownBy(() -> useCase.createDraft(command(fictitious, "false_system")))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(repository.findExactByVersion(11L, 31L, "false_system", 1)).isEmpty();
    }

    @Test
    void unregisteredSystemActorKeepsAnEmptyIdAndIndependentExecutionSource() {
        var system = SecurityContext.systemExecution(new TenantContext(31L, "tenant", "BUSINESS", "Tenant", 1),
                new AppContext(11L, "app", "App", 1), "system-audit", "migration:fixture:workflow-installation");
        var actor = MetadataMaintenanceActor.fromSystemExecution(system);
        assertActor(actor, "SYSTEM", null);
        assertThat(property(actor, "executionReference")).isEqualTo("migration:fixture:workflow-installation");
    }

    private static SecurityContext context(Long app, Long actor) {
        return WorkflowReleaseFixtures.context(app, 31L, PrincipalType.SYS_USER, actor);
    }

    private static CreateWorkflowTemplateDraftCommand command(SecurityContext context, String code) {
        var definition = WorkflowReleaseFixtures.linearGraph(context.appId(), context.tenantId(), null);
        return new CreateWorkflowTemplateDraftCommand(context, io.saasforge.metadata.MetadataScope.TENANT, code, "Workflow", definition.flowMode(),
                definition.nodes(), definition.graphDefinition());
    }

    private static UpdateWorkflowTemplateDraftCommand update(SecurityContext context, WorkflowTemplate original, String name) {
        var hasher = new WorkflowTemplateContentHasher();
        return new UpdateWorkflowTemplateDraftCommand(context, io.saasforge.metadata.MetadataScope.TENANT, original.flowCode(), original.version(), name,
                original.nodes(), original.graphDefinition(), hasher.authoringDigest(original), hasher.revisionDigest(original));
    }

    private static Object audit(WorkflowTemplate template) {
        return property(template, "audit");
    }

    private static Object property(Object value, String name) {
        assertThat(value).as("Audit object for %s", name).isNotNull();
        try {
            return value.getClass().getMethod(name).invoke(value);
        } catch (ReflectiveOperationException exception) {
            throw new AssertionError("Workflow template must preserve row audit property " + name, exception);
        }
    }

    private static void assertActor(Object actor, String type, Long id) {
        assertThat(property(actor, "type").toString()).isEqualTo(type);
        assertThat(property(actor, "id")).isEqualTo(id);
    }
}
