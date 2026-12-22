package io.saasforge.workflow.core.runtime;

import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowInstance;
import io.saasforge.workflow.core.WorkflowInstanceStatus;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.CompiledWorkflowGraph;
import io.saasforge.workflow.core.graph.CompiledWorkflowRelease;
import io.saasforge.workflow.core.graph.WorkflowCompiledExecutionSnapshot;
import io.saasforge.workflow.core.graph.WorkflowCompiledPayloadCodec;
import io.saasforge.workflow.core.graph.WorkflowCompiledWire;
import io.saasforge.workflow.core.template.StoredTemplateDataException;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.port.WorkflowTemplateRepository;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/** Read-only, provider-free release validation used by Graph runtime activation. */
public final class WorkflowPublishedReleaseLoader {
    private static final Pattern HASH = Pattern.compile("sha256:[0-9a-f]{64}");
    private final WorkflowTemplateRepository templates;
    private final WorkflowCompiledPayloadCodec codec;
    private final WorkflowTemplateContentHasher hasher;
    private final WorkflowCompiledWire wire;
    private final WorkflowPublishedGraphRestorer restorer = new WorkflowPublishedGraphRestorer();

    public WorkflowPublishedReleaseLoader(WorkflowTemplateRepository templates, WorkflowCompiledPayloadCodec codec,
            WorkflowTemplateContentHasher hasher) {
        this.templates = Objects.requireNonNull(templates, "templates");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.wire = new WorkflowCompiledWire(hasher);
    }

    public ValidatedRelease loadSelectedForStart(WorkflowTemplate selected, Long sourceAppId,
            Long runtimeTenantId, String expectedFlowCode) {
        requireContext(sourceAppId, runtimeTenantId, expectedFlowCode);
        requireIdentity(selected, sourceAppId, runtimeTenantId, expectedFlowCode, null, null, false);
        return validate(selected, null);
    }

    public ValidatedRelease loadForInstance(WorkflowInstance instance) {
        return loadForInstance(instance, false);
    }

    /** Historical display validates the same binding and release, allowing archived templates only after termination. */
    public ValidatedRelease loadForInstanceForRead(WorkflowInstance instance) {
        return loadForInstance(instance, true);
    }

    private ValidatedRelease loadForInstance(WorkflowInstance instance, boolean readOnly) {
        if (instance == null) { throw WorkflowRuntimeException.templateBindingInvalid(); }
        requireContext(instance.sourceAppId(), instance.tenantId(), instance.flowCode());
        if (!positive(instance.instanceId()) || instance.flowVersion() < 1
                || instance.flowMode() != WorkflowFlowMode.GRAPH || !positive(instance.templateId())
                || !validHash(instance.expectedContentHash())) {
            throw WorkflowRuntimeException.templateBindingInvalid();
        }
        WorkflowTemplate template = resolve(instance).orElseThrow(WorkflowRuntimeException::templateNotFound);
        boolean archivedReadable = readOnly && (instance.status() == WorkflowInstanceStatus.COMPLETED
                || instance.status() == WorkflowInstanceStatus.CANCELLED);
        requireIdentity(template, instance.sourceAppId(), instance.tenantId(), instance.flowCode(),
                instance.flowVersion(), instance.templateId(), archivedReadable);
        return validate(template, instance.expectedContentHash());
    }

    private Optional<WorkflowTemplate> resolve(WorkflowInstance instance) {
        try {
            return templates.findByIdForRuntime(instance.sourceAppId(), instance.tenantId(), instance.templateId());
        } catch (StoredTemplateDataException invalidStoredRow) {
            throw WorkflowRuntimeException.templateReleaseInvalid();
        }
    }

    private ValidatedRelease validate(WorkflowTemplate template, String expectedHash) {
        if (template.compiledPayload().isEmpty() || !validHash(template.contentHash())
                || expectedHash != null && !template.contentHash().equals(expectedHash)) {
            throw WorkflowRuntimeException.templateReleaseInvalid();
        }
        CompiledWorkflowRelease release;
        WorkflowCompiledExecutionSnapshot snapshot;
        String authoringDigest;
        try {
            release = codec.decodePublished(template.compiledPayload());
            snapshot = wire.read(release.compiledPayload());
            authoringDigest = hasher.authoringDigest(template);
        } catch (IllegalArgumentException invalidPublishedData) {
            throw WorkflowRuntimeException.templateReleaseInvalid();
        }
        if (!template.contentHash().equals(release.contentHash()) || !authoringDigest.equals(snapshot.authoringDigest())) {
            throw WorkflowRuntimeException.templateReleaseInvalid();
        }
        CompiledWorkflowGraph graph = restorer.restore(template, snapshot);
        return new ValidatedRelease(template, graph, Format.COMPILED_V1, snapshot, release.contentHash());
    }

    private static void requireContext(Long app, Long tenant, String flow) {
        if (!positive(app) || !positive(tenant) || flow == null || flow.isBlank()) {
            throw WorkflowRuntimeException.templateBindingInvalid();
        }
    }

    private static void requireIdentity(WorkflowTemplate template, Long app, Long tenant, String flow,
            Integer version, Long templateId, boolean archivedReadable) {
        if (template == null || !app.equals(template.appId())
                || template.tenantId() != null && !tenant.equals(template.tenantId())
                || !flow.equals(template.flowCode()) || template.version() < 1
                || version != null && version != template.version()
                || template.flowMode() != WorkflowFlowMode.GRAPH
                || template.status() != WorkflowTemplateStatus.PUBLISHED
                && !(archivedReadable && template.status() == WorkflowTemplateStatus.ARCHIVED)
                || !positive(template.id())
                || templateId != null && !templateId.equals(template.id())) {
            throw WorkflowRuntimeException.templateBindingInvalid();
        }
    }

    private static boolean positive(Long value) { return value != null && value > 0; }
    private static boolean validHash(String hash) { return hash != null && HASH.matcher(hash).matches(); }

    public enum Format { COMPILED_V1 }

    /** Only this loader can construct an admitted view; all component values are immutable. */
    public static final class ValidatedRelease {
        private final WorkflowTemplate template;
        private final CompiledWorkflowGraph graph;
        private final Format format;
        private final WorkflowCompiledExecutionSnapshot snapshot;
        private final String contentHash;

        private ValidatedRelease(WorkflowTemplate template, CompiledWorkflowGraph graph, Format format,
                WorkflowCompiledExecutionSnapshot snapshot, String contentHash) {
            this.template = template;
            this.graph = graph;
            this.format = format;
            this.snapshot = snapshot;
            this.contentHash = contentHash;
        }

        public WorkflowTemplate template() { return template; }
        public CompiledWorkflowGraph graph() { return graph; }
        public Format format() { return format; }
        public WorkflowCompiledExecutionSnapshot snapshot() { return snapshot; }
        public String contentHash() { return contentHash; }
    }
}
