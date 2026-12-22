package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.PrincipalType;
import io.saasforge.workflow.adapter.memory.InMemoryWorkflowTemplateRepository;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.error.ApplicationException;
import java.util.List;
import org.junit.jupiter.api.Test;

import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.CLOCK;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.context;
import static io.saasforge.workflow.core.template.WorkflowReleaseFixtures.linearGraph;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowTemplateTransitionValidatorTest {
    @Test
    void validatesExactAuthorizedInstallationOwnersAcrossTwoApps() {
        for (Long app : List.of(11L, 22L)) {
            var original = context(app, 31L, PrincipalType.SYS_USER, 77L).withSessionId(app * 100L);
            for (Long ownerTenant : new Long[] {201L, null}) {
                var templates = new InMemoryWorkflowTemplateRepository();
                var before = status(linearGraph(app, ownerTenant, app * 1000L + (ownerTenant == null ? 1 : 2)), WorkflowTemplateStatus.SEALED);
                var template = changed(before, WorkflowTemplateStatus.PUBLISHED);
                templates.insert(template);
                var owner = new NativeMetadataOwner(ownerTenant == null ? MetadataScope.APP : MetadataScope.TENANT, app, ownerTenant);
                var authorization = new MetadataOwnerAuthorizationPort.Authorization(owner, ownerTenant == null ? null : "target", false);
                var validator = new WorkflowTemplateTransitionValidator(templates);
                assertThatNoException().isThrownBy(() -> validator.verifyInstallation(original, authorization, before, template, WorkflowTemplateChangeAction.PUBLISHED));
            }
        }
    }

    @Test
    void rejectsUnpersistedOrFabricatedNativeState() {
        var templates = new InMemoryWorkflowTemplateRepository();
        var validator = new WorkflowTemplateTransitionValidator(templates);
        var draft = linearGraph(22L, 31L, 501L);
        assertThatThrownBy(() -> validator.verify(context(), null, draft, WorkflowTemplateChangeAction.DRAFT_CREATED))
                .isInstanceOf(ApplicationException.class);
        templates.insert(draft);
        var fabricated = changed(draft, WorkflowTemplateStatus.PUBLISHED);
        assertThatThrownBy(() -> validator.verify(context(), draft, fabricated, WorkflowTemplateChangeAction.PUBLISHED))
                .isInstanceOf(ApplicationException.class);
    }

    @Test
    void rejectsWrongActorScopeOwnerVersionAndActionState() {
        var templates = new InMemoryWorkflowTemplateRepository();
        var validator = new WorkflowTemplateTransitionValidator(templates);
        var draft = linearGraph(22L, 31L, 501L);
        templates.insert(draft);
        for (var ctx : List.of(context(11L, 31L, PrincipalType.SYS_USER, 77L),
                context(22L, 32L, PrincipalType.SYS_USER, 77L), context(22L, 31L, PrincipalType.CUSTOMER, 77L),
                context(22L, 31L, PrincipalType.SYSTEM, 77L))) {
            assertThatThrownBy(() -> validator.verify(ctx, draft, draft, WorkflowTemplateChangeAction.DRAFT_UPDATED))
                    .isInstanceOf(ApplicationException.class);
        }
        assertThatThrownBy(() -> validator.verify(context(), draft, draft, WorkflowTemplateChangeAction.PUBLISHED))
                .isInstanceOf(ApplicationException.class);
        for (var owner : List.of(new NativeMetadataOwner(MetadataScope.TENANT, 11L, 31L), new NativeMetadataOwner(MetadataScope.TENANT, 22L, 32L))) {
            assertThatThrownBy(() -> validator.verifyInstallation(context(), new MetadataOwnerAuthorizationPort.Authorization(owner, "target", false),
                    draft, draft, WorkflowTemplateChangeAction.PUBLISHED)).isInstanceOf(ApplicationException.class);
        }
    }

    @Test
    void everyTransitionRequiresActualPriorStatusAndExactlyOneMaintenanceIncrement() {
        for (var action : WorkflowTemplateChangeAction.values()) {
            var state = switch (action) {
                case DRAFT_CREATED, DRAFT_UPDATED -> WorkflowTemplateStatus.DRAFT;
                case PUBLISHED -> WorkflowTemplateStatus.PUBLISHED;
                case ARCHIVED -> WorkflowTemplateStatus.ARCHIVED;
            };
            var priorStatus = action == WorkflowTemplateChangeAction.ARCHIVED ? WorkflowTemplateStatus.PUBLISHED : WorkflowTemplateStatus.DRAFT;
            var before = action == WorkflowTemplateChangeAction.DRAFT_CREATED ? null
                    : status(linearGraph(22L, null, 501L + action.ordinal()), priorStatus);
            var template = before == null ? linearGraph(22L, null, 501L + action.ordinal()) : changed(before, state);
            var templates = new InMemoryWorkflowTemplateRepository();
            templates.insert(template);
            var validator = new WorkflowTemplateTransitionValidator(templates);
            assertThatNoException().isThrownBy(() -> validator.verify(context(), before, template, action));
            if (before != null) {
                assertThatThrownBy(() -> validator.verify(context(), template, template, action)).isInstanceOf(ApplicationException.class);
                assertThatThrownBy(() -> validator.verify(context(), null, template, action)).isInstanceOf(ApplicationException.class);
            }
        }
    }

    private static WorkflowTemplate changed(WorkflowTemplate template, WorkflowTemplateStatus status) {
        var changed = status(template, status);
        return new WorkflowTemplate(changed.id(), changed.appId(), changed.tenantId(), changed.flowCode(), changed.flowName(),
                changed.flowMode(), changed.version(), changed.status(), changed.serviceScope(), changed.nodes(), changed.templateConfig(),
                changed.graphDefinition(), changed.compiledPayload(), changed.contentHash(), changed.description(), changed.publishedAt(),
                changed.audit().changed(MetadataMaintenanceActor.from(context()), CLOCK.instant()));
    }

    private static WorkflowTemplate status(WorkflowTemplate template, WorkflowTemplateStatus status) {
        return new WorkflowTemplate(template.id(), template.appId(), template.tenantId(), template.flowCode(), template.flowName(),
                template.flowMode(), template.version(), status, template.serviceScope(), template.nodes(), template.templateConfig(),
                template.graphDefinition(), template.compiledPayload(), template.contentHash(), template.description(), template.publishedAt(), template.audit());
    }

}
