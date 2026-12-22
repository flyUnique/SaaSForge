package io.saasforge.workflow.adapter.transaction;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowCompiledPayloadCodec;
import io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision;
import io.saasforge.workflow.core.template.PreparedWorkflowTemplateRelease;
import io.saasforge.workflow.core.template.WorkflowTemplateChangeAction;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.template.WorkflowTemplatePublicationFields;
import io.saasforge.workflow.core.template.WorkflowTemplateReleaseAuthority;
import io.saasforge.workflow.core.template.WorkflowTemplateReleasePreparation;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.template.WorkflowTemplateModification;
import io.saasforge.workflow.core.template.WorkflowTemplateAudit;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.core.template.WorkflowTemplateTransitionValidator;
import io.saasforge.workflow.port.WorkflowTemplateLifecycleTransactionGuard;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/** Short REQUIRED transactions: exact lock, semantic recheck, CAS and exact persisted transition validation. */
public class SpringTransactionalWorkflowTemplateReleaseFinalizer implements WorkflowTemplateReleaseFinalizer {
    private final WorkflowTemplateRepository repository;
    private final WorkflowTemplateContentHasher hasher;
    private final WorkflowCompiledPayloadCodec codec;
    private final Clock clock;
    private final WorkflowTemplateTransitionValidator recorder;
    private final WorkflowInstanceRepository instances;
    private final WorkflowTemplateLifecycleTransactionGuard lifecycleGuard;

    public SpringTransactionalWorkflowTemplateReleaseFinalizer(WorkflowTemplateRepository repository,
            WorkflowTemplateContentHasher hasher, WorkflowCompiledPayloadCodec codec, Clock clock,
            WorkflowTemplateTransitionValidator recorder, WorkflowInstanceRepository instances,
            WorkflowTemplateLifecycleTransactionGuard lifecycleGuard) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.instances = Objects.requireNonNull(instances, "instances");
        this.lifecycleGuard = Objects.requireNonNull(lifecycleGuard, "lifecycleGuard");
    }

    @Override
    @Transactional
    public WorkflowTemplate publish(SecurityContext context, WorkflowTemplateReleasePreparation prepared) {
        requireTransaction();
        Objects.requireNonNull(prepared, "prepared");
        WorkflowTemplateReleaseAuthority.requireScope(context, prepared.appId(), prepared.tenantId());
        LockedWorkflowTemplateRevision locked = lock(prepared.appId(), prepared.tenantId(), prepared.flowCode(), prepared.version());
        WorkflowTemplate current = locked.template();
        WorkflowTemplateReleaseAuthority.requireExact(current, prepared.appId(), prepared.tenantId(), prepared.flowCode(), prepared.version());
        if (!prepared.templateId().equals(current.id()) || prepared.flowMode() != current.flowMode()) {
            throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
        requireStatus(current, WorkflowTemplateStatus.DRAFT, "Only a draft workflow template can be published");
        if (!prepared.authoringDigest().equals(hasher.authoringDigest(current))) {
            throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
        if (!prepared.revisionDigest().equals(hasher.revisionDigest(current))) {
            throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
        PreparedWorkflowTemplateRelease graph = (PreparedWorkflowTemplateRelease) prepared;
        Map<String, Object> payload = codec.encode(graph.compiledRelease());
        String hash = graph.compiledRelease().contentHash();
        var fields = new WorkflowTemplatePublicationFields(payload, hash, clock.instant(), MetadataMaintenanceActor.from(context));
        if (!repository.publishExact(locked, fields)) { throw WorkflowTemplateReleaseAuthority.versionConflict(); }
        WorkflowTemplate published = snapshot(current, WorkflowTemplateStatus.PUBLISHED, payload, hash, fields.publishedAt(),
                current.audit().changed(fields.actor(), fields.publishedAt()));
        recorder.verify(context, current, published, WorkflowTemplateChangeAction.PUBLISHED);
        return published;
    }


    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public WorkflowTemplate archive(SecurityContext context, String flowCode, int version, MetadataScope scope) {
        requireTransaction();
        lifecycleGuard.requireReadCommittedTransaction();
        Long owner = WorkflowTemplateReleaseAuthority.owner(context, scope);
        LockedWorkflowTemplateRevision locked = lock(context.appId(), owner, flowCode, version);
        WorkflowTemplate current = locked.template();
        WorkflowTemplateReleaseAuthority.requireExact(current, context.appId(), owner, flowCode, version);
        requireStatus(current, WorkflowTemplateStatus.PUBLISHED, "Only a published workflow template can be archived");
        // A separate statement after the row lock requires a fresh READ_COMMITTED snapshot.
        boolean active = owner == null ? instances.existsActiveByAppTemplate(context.appId(), flowCode, version)
                : instances.existsActiveByTemplate(context.appId(), owner, flowCode, version);
        if (active) {
            throw new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_TEMPLATE_IN_USE",
                    "Workflow template has active workflow runs and cannot be archived");
        }
        var modification = new WorkflowTemplateModification(MetadataMaintenanceActor.from(context), clock.instant());
        if (!repository.archiveExact(locked, modification)) { throw WorkflowTemplateReleaseAuthority.versionConflict(); }
        WorkflowTemplate archived = snapshot(current, WorkflowTemplateStatus.ARCHIVED, current.compiledPayload(), current.contentHash(), current.publishedAt(),
                current.audit().changed(modification.actor(), modification.updatedAt()));
        recorder.verify(context, current, archived, WorkflowTemplateChangeAction.ARCHIVED);
        return archived;
    }

    private LockedWorkflowTemplateRevision lock(Long app, Long owner, String flow, int version) {
        return repository.findExactByVersionForUpdate(app, owner, flow, version).orElseThrow(() ->
                new ApplicationException(ErrorType.NOT_FOUND, "WORKFLOW_TEMPLATE_NOT_FOUND", "Workflow template was not found"));
    }

    private static WorkflowTemplate snapshot(WorkflowTemplate current, WorkflowTemplateStatus status,
            Map<String, Object> payload, String hash, Instant publishedAt, WorkflowTemplateAudit audit) {
        return new WorkflowTemplate(current.id(), current.appId(), current.tenantId(), current.flowCode(), current.flowName(), current.flowMode(),
                current.version(), status, current.serviceScope(), current.nodes(), current.templateConfig(), current.graphDefinition(),
                payload, hash, current.description(), publishedAt, audit);
    }

    private static void requireStatus(WorkflowTemplate template, WorkflowTemplateStatus expected, String message) {
        if (template.status() != expected) {
            throw new ApplicationException(ErrorType.CONFLICT, "WORKFLOW_TEMPLATE_STATE_CONFLICT",
                    message + "; current state is " + template.status().name().toLowerCase(java.util.Locale.ROOT));
        }
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new ApplicationException(ErrorType.INTERNAL, "WORKFLOW_TEMPLATE_RELEASE_TRANSACTION_REQUIRED",
                    "Workflow template release requires an active transaction");
        }
    }
}
