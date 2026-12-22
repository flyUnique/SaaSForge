package io.saasforge.app.metadatapublication.adapter.platform;

import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataOperation;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

class PlatformMetadataPublicationProviderTest {
    @Test void workflowRechecksExactStorageVersionAfterCompilationAndBeforePublication() {
        var repository = mock(io.saasforge.workflow.port.WorkflowTemplateRepository.class);
        var service = mock(io.saasforge.workflow.port.WorkflowTemplateManagementUseCase.class);
        var finalizer = mock(io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer.class);
        var transactions = mock(org.springframework.transaction.PlatformTransactionManager.class);
        when(transactions.getTransaction(org.mockito.ArgumentMatchers.any())).thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
        var locked = mock(io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision.class);
        when(locked.versionNo()).thenReturn(8L);
        when(repository.findExactByVersionForUpdate(2L, null, "same", 1)).thenReturn(java.util.Optional.of(locked));
        var provider = new WorkflowTemplatePublicationProvider(repository, service, finalizer, transactions);
        assertThatThrownBy(() -> provider.execute(context("workflow:template:publish", "workflow:template"),
                revision("WORKFLOW_TEMPLATE", "same", "DRAFT", false), Action.PUBLISH, "publish"))
                .isInstanceOf(io.saasforge.error.ApplicationException.class)
                .extracting(error -> ((io.saasforge.error.ApplicationException) error).errorCode())
                .isEqualTo("METADATA_PUBLICATION_CONTENT_CHANGED");
        verifyNoInteractions(finalizer);
    }
    @Test void contractDraftCannotBypassPreviewAndValidationThroughUnifiedPublication() {
        var provider = new ContractTemplatePublicationProvider(mock(ContractTemplateApplicationService.class));
        var context = context("contract:template:manage", "contract:template");
        var draft = revision("CONTRACT_TEMPLATE", "99", "DRAFT", false);
        assertThat(provider.actions(context, draft)).noneMatch(action -> action.available());
        assertThatThrownBy(() -> provider.execute(context, draft, Action.PUBLISH, "publish"))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
        assertThat(provider.actions(context, revision("CONTRACT_TEMPLATE", "99", "VALIDATED", false)))
                .anyMatch(action -> action.action() == Action.PUBLISH && action.available());
    }

    @Test void initializationOffersActivationOnlyForInactivePublishedVersion() {
        var provider = new IamInitializationTemplatePublicationProvider(mock(IamTenantAppInitializationService.class));
        var context = context("iam:tenant-initialization:write", "iam:tenant-initialization");
        assertThat(provider.actions(context, revision("IAM_INITIALIZATION_TEMPLATE", "99", "PUBLISHED", false)))
                .singleElement().satisfies(action -> { assertThat(action.action()).isEqualTo(Action.ACTIVATE); assertThat(action.available()).isTrue(); });
        assertThat(provider.actions(context, revision("IAM_INITIALIZATION_TEMPLATE", "99", "PUBLISHED", true)))
                .noneMatch(action -> action.available());
    }

    @Test void missingWritePermissionDisablesPublicationAndRejectsDirectExecution() {
        var provider = new MessageTemplatePublicationProvider(mock(NotificationApplicationService.class));
        var context = context("notification:message:read", "notification:message");
        var draft = revision("MESSAGE_TEMPLATE", "same", "DRAFT", false);
        assertThat(provider.actions(context, draft)).noneMatch(action -> action.available());
        assertThatThrownBy(() -> provider.execute(context, draft, Action.PUBLISH, "publish"))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
    }

    @Test void appIsolationIsCheckedAgainByTheProviderBeforeMutation() {
        var provider = new FileParseProfilePublicationProvider(mock(FileParseProfileManagementApplicationService.class));
        var expected = revision("FILE_PARSE_PROFILE", "same", "DRAFT", false);
        var current = context("file-parsing:profile:publish", "file-parsing:profile");
        var other = new SecurityContext(current.tenantContext(), new AppContext(3L, "other", "Other", 1), current.actor(),
                Set.of(), Set.of("file-parsing:profile:publish"), List.of(new SecurityDataScope("file-parsing:profile", DataScopeType.ALL, null)), "test");
        assertThatThrownBy(() -> provider.execute(other, expected, Action.PUBLISH, "publish"))
                .isInstanceOf(io.saasforge.error.ApplicationException.class);
    }

    @Test void eventRuleProviderPassesExactScopedDraftAndContentToken() {
        var service = mock(NotificationApplicationService.class);
        var provider = new MessageEventRulePublicationProvider(service);
        var current = context("notification:message:manage", "notification:message");
        var draft = revision("MESSAGE_EVENT_RULE", "9007199254740999", "DRAFT", false);
        assertThat(provider.execute(current, draft, Action.PUBLISH, "publish")).isEqualTo(draft.id());
        org.mockito.Mockito.verify(service).publishEventRule(current, 9007199254740999L, null, draft.id(), draft.contentRevision());
        assertThat(provider.actions(current, revision("MESSAGE_EVENT_RULE", "9007199254740999", "PUBLISHED", true))).noneMatch(action -> action.available());
    }

    private MetadataRevision revision(String type, String key, String lifecycle, boolean effective) {
        return new MetadataRevision(101L, new MetadataIdentity(MetadataScope.APP, 2L, type, key), 1, null, MetadataOperation.UPDATE,
                null, null, 42L, 2L, 9L, Instant.EPOCH, lifecycle, effective, "101:7:digest", null);
    }
    private SecurityContext context(String permission, String resource) {
        return new SecurityContext(new TenantContext(9L, "admin", "ADMIN", "Admin", 1), new AppContext(2L, "app", "App", 1),
                new SecurityActor(PrincipalType.SYS_USER, 42L, "Editor", "INTERNAL"), Set.of(), Set.of(permission),
                List.of(new SecurityDataScope(resource, DataScopeType.ALL, null)), "test");
    }
}
