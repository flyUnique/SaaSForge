package io.saasforge.workflow.core.template;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.common.json.JsonValues;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.form.WorkflowFormActionPolicy;
import io.saasforge.workflow.core.form.WorkflowFormSchemaCodec;
import io.saasforge.workflow.core.form.WorkflowFormSchemaValidator;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphReleaseCompiler;
import io.saasforge.workflow.core.graph.WorkflowGraphValidationException;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import io.saasforge.workflow.port.WorkflowInstanceRepository;
import io.saasforge.workflow.port.WorkflowTemplateCompilationGuard;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import io.saasforge.workflow.port.form.WorkflowFormHandler;
import io.saasforge.workflow.port.form.WorkflowFormHandlerRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class WorkflowTemplateManagementService {

    private static final Logger log = LoggerFactory.getLogger(WorkflowTemplateManagementService.class);

    private final WorkflowTemplateRepository repository;
    private final WorkflowFormHandlerRegistry registry;
    private final WorkflowFormSchemaValidator schemaValidator;
    private final WorkflowGraphReleaseCompiler releaseCompiler;
    private final WorkflowTemplateContentHasher hasher;
    private final Clock clock;
    private final WorkflowTemplateCompilationGuard compilationGuard;
    private final WorkflowTemplateReleaseFinalizer releaseFinalizer;
    private final List<io.saasforge.workflow.port.graph.WorkflowGraphCapabilityValidator> capabilityValidators;

    public WorkflowTemplateManagementService(
            WorkflowTemplateRepository repository, WorkflowInstanceRepository instanceRepository,
            WorkflowFormHandlerRegistry registry, WorkflowFormSchemaValidator schemaValidator,
            WorkflowGraphCompiler graphCompiler, WorkflowGraphReleaseCompiler releaseCompiler,
            WorkflowTemplateContentHasher hasher, Clock clock, WorkflowTemplateCompilationGuard compilationGuard,
            WorkflowTemplateReleaseFinalizer releaseFinalizer,
            List<io.saasforge.workflow.port.graph.WorkflowGraphCapabilityValidator> capabilityValidators
    ) {
        this.capabilityValidators = List.copyOf(capabilityValidators);
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
        this.schemaValidator = Objects.requireNonNull(schemaValidator, "schemaValidator must not be null");
        Objects.requireNonNull(graphCompiler, "graphCompiler must not be null");
        this.releaseCompiler = Objects.requireNonNull(releaseCompiler, "releaseCompiler");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.compilationGuard = Objects.requireNonNull(compilationGuard, "compilationGuard must not be null");
        this.releaseFinalizer = Objects.requireNonNull(releaseFinalizer, "releaseFinalizer must not be null");
    }

    public WorkflowTemplate createDraft(CreateWorkflowTemplateDraftCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowTemplateReleaseAuthority.requireActor(command.context());
        validateGraphDraft(command.context(), command.nodes(), command.graphDefinition());
        Long ownerTenantId = WorkflowTemplateReleaseAuthority.owner(command.context(), command.scope());
        int version = repository.findExactLatest(command.context().appId(), ownerTenantId, command.flowCode(), false)
                .map(template -> template.version() + 1)
                .orElse(1);
        WorkflowTemplate draft = new WorkflowTemplate(null, command.context().appId(), ownerTenantId, command.flowCode(), command.flowName(), command.flowMode(), version, WorkflowTemplateStatus.DRAFT, null, command.nodes(), Map.of(), command.graphDefinition(), Map.of(), null, null, null,
                WorkflowTemplateAudit.created(MetadataMaintenanceActor.from(command.context()), clock.instant()));
        repository.insert(draft);
        WorkflowTemplate persisted = repository.findExactByVersion(draft.appId(), draft.tenantId(), draft.flowCode(), draft.version())
                .orElseThrow(() -> new ApplicationException(ErrorType.INTERNAL, "WORKFLOW_TEMPLATE_IDENTITY_INVALID",
                        "Workflow template requires a persisted identity"));
        WorkflowTemplateReleaseAuthority.requireExact(persisted, draft.appId(), draft.tenantId(), draft.flowCode(), draft.version());
        WorkflowTemplateReleaseAuthority.requirePersistedTarget(command.context(), persisted);
        log.info(
                "workflowTemplateDraftCreated tenantId={} flowCode={} version={} nodeCount={} status={} traceId={}",
                draft.tenantId(),
                draft.flowCode(),
                draft.version(),
                draft.nodes().size(),
                draft.status(),
                command.context().traceId()
        );
        return persisted;
    }

    public WorkflowTemplate updateDraft(UpdateWorkflowTemplateDraftCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        WorkflowTemplateReleaseAuthority.requireActor(command.context());
        WorkflowTemplate current = requireTemplateForUpdate(
                command.context(),
                command.flowCode(),
                command.version(),
                command.scope()
        );
        requireStatus(current, WorkflowTemplateStatus.DRAFT, "Only a draft workflow template can be edited");
        requireExpectedDigest(command.expectedAuthoringDigest(), hasher.authoringDigest(current));
        requireExpectedDigest(command.expectedRevisionDigest(), hasher.revisionDigest(current));
        validateGraphDraft(command.context(), command.nodes(), command.graphDefinition());
        if (current.flowName().equals(command.flowName()) && current.nodes().equals(command.nodes())
                && current.graphDefinition().equals(command.graphDefinition())) {
            return current;
        }
        WorkflowTemplate updated = new WorkflowTemplate(
                current.id(),
                current.appId(),
                current.tenantId(),
                current.flowCode(),
                command.flowName(),
                current.flowMode(),
                current.version(),
                WorkflowTemplateStatus.DRAFT,
                current.serviceScope(),
                command.nodes(),
                current.templateConfig(),
                command.graphDefinition(),
                Map.of(),
                null,
                current.description(),
                null,
                current.audit().changed(MetadataMaintenanceActor.from(command.context()), clock.instant())
        );
        repository.save(updated);
        log.info(
                "workflowTemplateDraftUpdated tenantId={} flowCode={} version={} nodeCount={} status={} traceId={}",
                updated.tenantId(),
                updated.flowCode(),
                updated.version(),
                updated.nodes().size(),
                updated.status(),
                command.context().traceId()
        );
        return updated;
    }

    public WorkflowTemplate publish(SecurityContext context, String flowCode, int version,
            MetadataScope scope, String expectedAuthoringDigest, String expectedRevisionDigest) {
        if (expectedAuthoringDigest == null || expectedRevisionDigest == null
                || expectedAuthoringDigest.isBlank() || expectedRevisionDigest.isBlank()) {
            throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
        WorkflowTemplateReleasePreparation prepared = preparePublish(context, flowCode, version, scope);
        requireExpectedDigest(expectedAuthoringDigest, prepared.authoringDigest());
        requireExpectedDigest(expectedRevisionDigest, prepared.revisionDigest());
        return releaseFinalizer.publish(context, prepared);
    }

    private static void requireExpectedDigest(String expected, String actual) {
        if (expected == null || expected.isBlank() || !expected.equals(actual)) {
            throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
    }

    public WorkflowTemplateReleasePreparation preparePublish(SecurityContext context, String flowCode, int version, MetadataScope scope) {
        compilationGuard.requireNoActiveTransaction();
        Long owner = WorkflowTemplateReleaseAuthority.owner(context, scope);
        WorkflowTemplate current = repository.findExactByVersion(context.appId(), owner, flowCode, version)
                .orElseThrow(this::templateNotFound);
        WorkflowTemplateReleaseAuthority.requireExact(current, context.appId(), owner, flowCode, version);
        WorkflowTemplateReleaseAuthority.requirePersistedTarget(context, current);
        requireStatus(current, WorkflowTemplateStatus.DRAFT, "Only a draft workflow template can be published");
        validateGraphSnapshot(context, current);
        validateFormContracts(current.nodes());
            var unavailable = validateCapabilities(context, current);
            if (!unavailable.isEmpty()) { throw new WorkflowTemplateValidationException(unavailable); }
            String digest = hasher.authoringDigest(current);
            return new PreparedWorkflowTemplateRelease(current.id(), current.appId(), current.tenantId(), current.flowCode(),
                    current.version(), digest, hasher.revisionDigest(current), releaseCompiler.compileForPublish(current));

    }

    /** Complete target content, independent from ordinary draft selection and source compiled payloads. */
    public io.saasforge.workflow.core.graph.CompiledWorkflowRelease compileInstallationContent(SecurityContext original,
            io.saasforge.metadata.installation.NativeMetadataOwner owner, WorkflowTemplate target) {
        compilationGuard.requireNoActiveTransaction();
        Objects.requireNonNull(original); Objects.requireNonNull(owner); Objects.requireNonNull(target);
        if (owner.scope().equals(MetadataScope.GLOBAL) || !original.appId().equals(owner.appId()) || !target.appId().equals(owner.appId())
                || !Objects.equals(target.tenantId(), owner.tenantId()) || target.status() != WorkflowTemplateStatus.SEALED
                || !target.compiledPayload().isEmpty() || target.contentHash() != null || target.publishedAt() != null) {
            throw WorkflowTemplateReleaseAuthority.versionConflict();
        }
        repository.findExactByVersion(owner.appId(), owner.tenantId(), target.flowCode(), target.version())
                .filter(target::equals).orElseThrow(WorkflowTemplateReleaseAuthority::versionConflict);
        validateGraphSnapshot(original, target);
        validateFormContracts(target.nodes());
        var unavailable = capabilityValidators.stream()
                .flatMap(validator -> validator.validateInstallation(original, owner, target).stream()).toList();
        if (!unavailable.isEmpty()) throw new WorkflowTemplateValidationException(unavailable);
        return releaseCompiler.compileForPublish(target);
    }

    public WorkflowTemplate archive(SecurityContext context, String flowCode, int version, MetadataScope scope) {
        return releaseFinalizer.archive(context, flowCode, version, scope);
    }

    public WorkflowTemplate get(SecurityContext context, String flowCode, int version, MetadataScope scope) {
        return requireTemplate(context, flowCode, version, scope);
    }

    public WorkflowTemplateCatalogPage page(SecurityContext context, WorkflowTemplateCatalogQuery query) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        return repository.page(
                requiredContext.appId(),
                WorkflowTemplateReleaseAuthority.owner(requiredContext, Objects.requireNonNull(query, "query must not be null").scope()),
                query
        );
    }

    public List<WorkflowTemplateVersionItem> listVersions(SecurityContext context, String flowCode, MetadataScope scope) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        return repository.listVersions(
                requiredContext.appId(),
                WorkflowTemplateReleaseAuthority.owner(requiredContext, scope),
                Objects.requireNonNull(flowCode, "flowCode must not be null")
        );
    }

    public WorkflowTemplateValidationResult validateDraft(CreateWorkflowTemplateDraftCommand command) {
        compilationGuard.requireNoActiveTransaction();
        Objects.requireNonNull(command, "command must not be null");
        if (command.flowMode() == WorkflowFlowMode.GRAPH
                && command.nodes().stream().anyMatch(WorkflowConditionConfigCodec::hasSchemaVersion)) {
            return new WorkflowTemplateValidationResult(false, List.of(WorkflowTemplateDiagnosticMapper.identityRequired()));
        }
        Long ownerTenantId = WorkflowTemplateReleaseAuthority.owner(command.context(), command.scope());
        try {
            WorkflowTemplate probe = new WorkflowTemplate(null, command.context().appId(), ownerTenantId, command.flowCode(), command.flowName(), command.flowMode(), 1, WorkflowTemplateStatus.DRAFT, null, command.nodes(), Map.of(), command.graphDefinition(), Map.of(), null, null, null,
                    WorkflowTemplateAudit.created(MetadataMaintenanceActor.from(command.context()), clock.instant()));
            return validateSnapshot(command.context(), probe);
        } catch (RuntimeException exception) {
            return WorkflowTemplateValidationResult.invalid("WORKFLOW_TEMPLATE_INVALID", "Workflow template is invalid");
        }
    }

    public WorkflowTemplateValidationResult validateDraft(SecurityContext context, WorkflowTemplate snapshot) {
        compilationGuard.requireNoActiveTransaction();
        return validateSnapshot(context, snapshot);
    }

    private WorkflowTemplateValidationResult validateSnapshot(SecurityContext context, WorkflowTemplate snapshot) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(snapshot, "snapshot");
        if (!snapshot.appId().equals(context.appId())
                || snapshot.tenantId() != null && !snapshot.tenantId().equals(context.tenantId())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "WORKFLOW_TEMPLATE_SCOPE_MISMATCH", "Workflow template scope does not match trusted context");
        }
            try {
                validateGraphSnapshot(context, snapshot);
            } catch (WorkflowTemplateValidationException failure) {
                return failure.result();
            }
            try {
                var errors = new java.util.ArrayList<>(releaseCompiler.validateDraft(snapshot, hasher.authoringDigest(snapshot)));
                errors.addAll(validateCapabilities(context, snapshot));
                return new WorkflowTemplateValidationResult(errors.isEmpty(), errors);
            } catch (WorkflowGraphValidationException failure) {
                return new WorkflowTemplateValidationResult(false, List.of(WorkflowTemplateDiagnosticMapper.topology(failure)));
            } catch (RuntimeException failure) {
                return new WorkflowTemplateValidationResult(false, List.of(WorkflowTemplateDiagnosticMapper.internal(null, null, "template", null)));
            }
    }

    private List<WorkflowTemplateValidationResult.Error> validateCapabilities(SecurityContext context, WorkflowTemplate template) {
        return capabilityValidators.stream().flatMap(validator -> validator.validate(context, template).stream()).toList();
    }

    private WorkflowTemplate requireTemplate(SecurityContext context, String flowCode, int version, MetadataScope scope) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        return repository.findExactByVersion(requiredContext.appId(), WorkflowTemplateReleaseAuthority.owner(requiredContext, scope), flowCode, version)
                .orElseThrow(this::templateNotFound);
    }

    private WorkflowTemplate requireTemplateForUpdate(SecurityContext context, String flowCode, int version, MetadataScope scope) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        return repository.findExactByVersionForUpdate(requiredContext.appId(), WorkflowTemplateReleaseAuthority.owner(requiredContext, scope), flowCode, version)
                .map(io.saasforge.workflow.core.template.LockedWorkflowTemplateRevision::template).orElseThrow(this::templateNotFound);
    }

    private ApplicationException templateNotFound() {
        return new ApplicationException(
                ErrorType.NOT_FOUND,
                "WORKFLOW_TEMPLATE_NOT_FOUND",
                "Workflow template was not found"
        );
    }

    private void requireStatus(
            WorkflowTemplate template,
            WorkflowTemplateStatus expected,
            String message
    ) {
        if (template.status() != expected) {
            throw new ApplicationException(
                    ErrorType.CONFLICT,
                    "WORKFLOW_TEMPLATE_STATE_CONFLICT",
                    message + "; current state is " + template.status().name().toLowerCase()
            );
        }
    }

    private void validateGraphDraft(SecurityContext context, List<WorkflowNodeTemplate> nodes, WorkflowGraphDefinition graph) {
        try {
            for (WorkflowNodeTemplate node : nodes) {
                JsonValues.immutableJsonMap(node.nextRules(), "nextRules");
                JsonValues.immutableJsonMap(node.actionSchema(), "actionSchema");
                JsonValues.immutableJsonMap(node.config(), "config");
                JsonValues.immutableJsonMap(node.extension(), "extension");
            }
            for (var edge : graph.edges()) { JsonValues.immutableJsonMap(edge.inputMapping(), "inputMapping"); }
            JsonValues.immutableJsonMap(graph.limits(), "limits");
            JsonValues.immutableJsonMap(graph.designerPayload(), "designerPayload");
        } catch (RuntimeException failure) {
            invalid("Workflow draft JSON is invalid");
        }
        var unsafe = nodes.stream().flatMap(node -> capabilityValidators.stream()
                .flatMap(validator -> validator.validateDraftSafety(context, node).stream())).toList();
        if (!unsafe.isEmpty()) { throw new WorkflowTemplateValidationException(unsafe); }
        try {
            for (WorkflowNodeTemplate node : nodes) {
                validateFormActionPolicy(node);
                WorkflowFormSchemaCodec.decodeFromNodeConfig(node.config()).ifPresent(schemaValidator::validateStructure);
            }
        } catch (RuntimeException failure) {
            invalid("Workflow draft form configuration is invalid");
        }
    }

    private void validateGraphSnapshot(SecurityContext context, WorkflowTemplate snapshot) {
        try {
            validateGraphDraft(context, snapshot.nodes(), snapshot.graphDefinition());
            JsonValues.immutableJsonMap(snapshot.templateConfig(), "templateConfig");
        } catch (WorkflowTemplateValidationException unsafe) {
            throw unsafe;
        } catch (RuntimeException failure) {
            throw new WorkflowTemplateValidationException(List.of(new WorkflowTemplateValidationResult.Error(
                    "WORKFLOW_TEMPLATE_INVALID", "Workflow draft structure is invalid", null, null, "template")));
        }
    }

    private void validateFormActionPolicy(WorkflowNodeTemplate node) {
        try {
            WorkflowFormActionPolicy.configuredActions(node.actionSchema());
        } catch (IllegalStateException exception) {
            invalid("Workflow template form action policy is invalid: " + exception.getMessage());
        }
    }


    private void validateFormContracts(List<WorkflowNodeTemplate> nodes) {
        for (WorkflowNodeTemplate node : nodes) {
            WorkflowFormSchemaCodec.decodeFromNodeConfig(node.config()).ifPresent(schema -> {
                WorkflowFormHandler handler = registry.require(schema.formCode());
                schemaValidator.validate(schema, handler.contract());
            });
        }
    }

    private void invalid(String message) {
        throw new ApplicationException(
                ErrorType.BUSINESS,
                "WORKFLOW_TEMPLATE_INVALID",
                message
        );
    }
}
