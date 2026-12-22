package io.saasforge.app.metadatapublication.adapter.platform;

import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Capability;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.template.WorkflowTemplateReleaseAuthority;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.List;
import java.util.Set;

public final class WorkflowTemplatePublicationProvider implements MetadataPublicationProvider {
    private final WorkflowTemplateRepository repository;
    private final WorkflowTemplateManagementUseCase service;
    private final WorkflowTemplateReleaseFinalizer finalizer;
    private final TransactionTemplate transaction;
    public WorkflowTemplatePublicationProvider(WorkflowTemplateRepository repository, WorkflowTemplateManagementUseCase service,
            WorkflowTemplateReleaseFinalizer finalizer, PlatformTransactionManager transactions) {
        this.repository = repository; this.service = service; this.finalizer = finalizer;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }
    @Override public String resourceType() { return "WORKFLOW_TEMPLATE"; }
    @Override public List<Capability> actions(SecurityContext context, MetadataRevision revision) {
        PlatformPublicationSupport.identity(context, revision, resourceType(), Set.of(MetadataScope.APP, MetadataScope.TENANT));
        boolean permitted = PlatformPublicationSupport.permission(context, "workflow:template:publish");
        return List.of(PlatformPublicationSupport.capability(Action.PUBLISH, "发布", permitted, "DRAFT".equals(revision.lifecycle()), "仅草稿可发布"),
                PlatformPublicationSupport.capability(Action.RETIRE, "归档", permitted, "PUBLISHED".equals(revision.lifecycle()), "仅已发布版本可归档"));
    }
    @Override public Long execute(SecurityContext context, MetadataRevision expected, Action action, String reason) {
        PlatformPublicationSupport.requireAction(actions(context, expected), action);
        long expectedRowVersion = PlatformPublicationSupport.rowVersion(expected);
        var identity = expected.identity();
        var scope = identity.scope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT;
        int version = Math.toIntExact(expected.versionNo());
        // Compilation may probe capabilities and must finish before opening a write transaction.
        var prepared = action == Action.PUBLISH ? service.preparePublish(context, identity.resourceKey(), version, scope) : null;
        return transaction.execute(status -> {
            var locked = repository.findExactByVersionForUpdate(identity.appId(), identity.tenantId(), identity.resourceKey(), version)
                    .orElseThrow(PlatformPublicationSupport::changed);
            if (locked.versionNo() != expectedRowVersion) throw PlatformPublicationSupport.changed();
            var current = locked.template();
            WorkflowTemplateReleaseAuthority.requireExact(current, identity.appId(), identity.tenantId(), identity.resourceKey(), version);
            if (!expected.id().equals(current.id())) throw PlatformPublicationSupport.changed();
            return action == Action.PUBLISH ? finalizer.publish(context, prepared).id()
                    : finalizer.archive(context, identity.resourceKey(), version, scope).id();
        });
    }
}
