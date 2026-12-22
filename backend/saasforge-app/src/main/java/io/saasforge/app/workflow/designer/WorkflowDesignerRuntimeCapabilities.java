package io.saasforge.app.workflow.designer;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.app.workflow.http.WorkflowHttpProfileAccess;
import io.saasforge.app.workflow.sandbox.WorkflowSandboxNodeExecutorResolver;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionExecutionMode;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.runtime.WorkflowWaitConfig;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.sandbox.application.SandboxRouteResolver;
import io.saasforge.sandbox.application.execution.SandboxSystemActorPolicy;
import io.saasforge.app.sandbox.execution.SandboxProcessExecutionConfig;
import io.saasforge.security.SecurityContext;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.runtime.GraphWorkflowEngine;
import io.saasforge.workflow.core.runtime.WorkflowNativeConditionEvaluator;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.core.template.WorkflowTemplateReleaseAuthority;
import io.saasforge.workflow.port.graph.WorkflowGraphCapabilityValidator;
import io.saasforge.workflow.port.graph.WorkflowNodeExecutorResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Projects installed runtime mechanisms and governed resources without executing nodes. */
@Service
public class WorkflowDesignerRuntimeCapabilities implements WorkflowGraphCapabilityValidator {
    public static final String TOOL_APPROVAL_UNAVAILABLE = "WORKFLOW_TOOL_APPROVAL_UNAVAILABLE";
    public static final String EXECUTOR_UNAVAILABLE = "WORKFLOW_EXECUTOR_UNAVAILABLE";
    private final ObjectProvider<GraphWorkflowEngine> engines;
    private final ObjectProvider<WorkflowNativeConditionEvaluator> nativeConditions;
    private final ObjectProvider<ExpressionCompiler> compilers;
    private final ObjectProvider<ExpressionEvaluator> evaluators;
    private final ObjectProvider<ExpressionProviderDescriptorResolver> descriptors;
    private final List<WorkflowNodeExecutorResolver> nodeResolvers;
    private final ObjectProvider<AgentCapabilityRepository> capabilities;
    private final List<CapabilityExecutor> executors;
    private final ObjectProvider<SandboxRouteResolver> sandboxRoutes;
    private final ObjectMapper mapper;
    private final ObjectProvider<SandboxSystemActorPolicy> sandboxPolicies;
    private final MetadataOwnerAuthorizationPort owners;
    private final ObjectProvider<WorkflowHttpProfileAccess> httpProfiles;

    @Autowired
    public WorkflowDesignerRuntimeCapabilities(ObjectProvider<GraphWorkflowEngine> engines,
            ObjectProvider<WorkflowNativeConditionEvaluator> nativeConditions, ObjectProvider<ExpressionCompiler> compilers,
            ObjectProvider<ExpressionEvaluator> evaluators, ObjectProvider<ExpressionProviderDescriptorResolver> descriptors,
            List<WorkflowNodeExecutorResolver> nodeResolvers, ObjectProvider<AgentCapabilityRepository> capabilities,
            List<CapabilityExecutor> executors, ObjectProvider<SandboxRouteResolver> sandboxRoutes,
            ObjectProvider<SandboxSystemActorPolicy> sandboxPolicies, MetadataOwnerAuthorizationPort owners, ObjectMapper mapper,
            ObjectProvider<WorkflowHttpProfileAccess> httpProfiles) {
        this.owners = Objects.requireNonNull(owners, "owners");
        this.sandboxPolicies = sandboxPolicies;
        this.engines = engines;
        this.nativeConditions = nativeConditions;
        this.compilers = compilers;
        this.evaluators = evaluators;
        this.descriptors = descriptors;
        this.nodeResolvers = List.copyOf(nodeResolvers);
        this.capabilities = capabilities;
        this.executors = List.copyOf(executors);
        this.sandboxRoutes = sandboxRoutes;
        this.mapper = mapper;
        this.httpProfiles = httpProfiles;
    }

    public boolean graphRuntimeAvailable() { return engines.getIfAvailable() != null; }

    public boolean nativeConditionAvailable() {
        if (engines.getIfAvailable() == null || nativeConditions.getIfAvailable() == null || compilers.getIfAvailable() == null
                || evaluators.getIfAvailable() == null || descriptors.getIfAvailable() == null) { return false; }
        try {
            var coordinates = new ExpressionProviderCoordinates("AVIATOR", "1", "SAFE_V1");
            var descriptor = descriptors.getIfAvailable().requireDescriptor(coordinates);
            return descriptor != null && descriptor.coordinates().equals(coordinates) && descriptor.authoringProfile()
                    .filter(profile -> profile.policy().trustLevel() == ExpressionTrustLevel.UNTRUSTED_AUTHOR
                            && profile.executionMode() == ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS).isPresent();
        } catch (RuntimeException unavailable) { return false; }
    }

    public List<NodeCapability> nodeCapabilities() {
        return nodeCapabilities(null);
    }

    public List<NodeCapability> nodeCapabilities(SecurityContext context) {
        List<NodeCapability> values = new ArrayList<>();
        for (WorkflowNodeType type : WorkflowNodeType.values()) {
            if (type == WorkflowNodeType.WAIT) {
                for (WorkflowWaitConfig.Mode mode : WorkflowWaitConfig.Mode.values()) {
                    String reason = mechanismUnavailable(probe(type, mode));
                    values.add(new NodeCapability(type, mode.name(), reason == null, reason));
                }
            } else {
                String reason = type == WorkflowNodeType.HTTP && context != null && !WorkflowHttpProfileAccess.canSelect(context)
                        ? "WORKFLOW_HTTP_PROFILE_UNAVAILABLE" : mechanismUnavailable(probe(type, null));
                values.add(new NodeCapability(type, null, reason == null, reason));
            }
        }
        return List.copyOf(values);
    }

    public List<ToolCapability> toolCapabilities(SecurityContext context, MetadataScope ownerScope) {
        AgentCapabilityRepository repository = capabilities.getIfAvailable();
        if (repository == null) { return List.of(); }
        MetadataOwner scope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(context.appId(), WorkflowTemplateReleaseAuthority.owner(context, ownerScope));
        Map<AgentCapabilityRef, ToolCapability> values = new LinkedHashMap<>();
        long after = 0;
        while (true) {
            List<AgentCapabilityVersion> page = repository.listVisiblePublishedVersions(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), after, 200);
            for (AgentCapabilityVersion candidate : page) {
                if (!visible(candidate, scope) || candidate.status() != AgentCapabilityVersionStatus.ACTIVE) { continue; }
                // Runtime lookup may select a tenant override; list rows never override that exact resolution.
                AgentCapabilityVersion version = repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), candidate.ref())
                        .filter(value -> visible(value, scope) && value.ref().equals(candidate.ref())).orElse(null);
                if (version == null) { continue; }
                String reason = toolUnavailableReason(version);
                if (reason == null) { reason = mechanismUnavailable(probe(WorkflowNodeType.TOOL, null)); }
                values.put(version.ref(), new ToolCapability(version.ref().capabilityCode(), version.ref().capabilityVersion(), reason == null, reason));
            }
            if (page.size() < 200) { break; }
            long next = page.stream().mapToLong(AgentCapabilityVersion::id).max().orElse(after);
            if (next <= after) { throw new IllegalStateException("Capability catalog pagination did not advance"); }
            after = next;
        }
        return values.values().stream().sorted(java.util.Comparator.comparing(ToolCapability::capabilityCode)
                .thenComparingInt(ToolCapability::capabilityVersion)).toList();
    }

    public String unavailableReason(SecurityContext context, MetadataScope ownerScope, WorkflowNodeTemplate node) {
        Long ownerTenantId = WorkflowTemplateReleaseAuthority.owner(context, ownerScope);
        return unavailableReason(context, io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(context.appId(), ownerTenantId),
                new SandboxRuntimeScope(context.tenantId(), context.appId()), node);
    }

    private String unavailableReason(SecurityContext context, MetadataOwner metadataScope,
            SandboxRuntimeScope runtimeScope, WorkflowNodeTemplate node) {
        if (node.nodeType() == WorkflowNodeType.HTTP) {
            var access = httpProfiles.getIfAvailable();
            if (access == null) { return EXECUTOR_UNAVAILABLE; }
            String reason = access.unavailableReason(context, runtimeScope.tenantId(), node);
            if (reason != null) { return reason; }
        }
        if (node.nodeType() == WorkflowNodeType.TOOL) {
            AgentCapabilityVersion version = toolVersion(metadataScope, node);
            String reason = toolUnavailableReason(version);
            if (reason != null) { return reason; }
        }
        if (node.nodeType() == WorkflowNodeType.SANDBOX) {
            SandboxProcessExecutionConfig config;
            try { config = WorkflowSandboxNodeExecutorResolver.parseConfig(node.config(), mapper); }
            catch (IllegalArgumentException invalid) { return WorkflowSandboxNodeExecutorResolver.CONFIG_INVALID; }
            try {
                SandboxRouteResolver resolver = sandboxRoutes.getIfAvailable();
                if (resolver == null) { return "WORKFLOW_SANDBOX_RESOURCE_UNAVAILABLE"; }
                resolver.resolveScoped(runtimeScope, config.templateCode(), config.templateVersion(), config.profileCode(), config.profileVersion(),
                        config.providerRouteCode(), config.providerRouteVersion(), config.resourceScopes());
            } catch (RuntimeException unavailable) { return "WORKFLOW_SANDBOX_RESOURCE_UNAVAILABLE"; }
            try {
                SandboxSystemActorPolicy policy = sandboxPolicies == null ? null : sandboxPolicies.getIfAvailable();
                if (policy == null) { return "WORKFLOW_SANDBOX_POLICY_UNAVAILABLE"; }
                policy.validateBinding(new SandboxSystemActorPolicy.PreflightRequest(runtimeScope, "WORKFLOW", config.templateCode(), config.templateVersion(),
                        config.profileCode(), config.profileVersion(), config.providerRouteCode(), config.providerRouteVersion(),
                        config.waitTimeout(), config.resourceScopes()));
            } catch (RuntimeException unavailable) { return "WORKFLOW_SANDBOX_POLICY_UNAVAILABLE"; }
        }
        return mechanismUnavailable(node);
    }

    public String toolUnavailableReason(AgentCapabilityVersion version) {
        if (version == null || version.status() != AgentCapabilityVersionStatus.ACTIVE) { return "WORKFLOW_TOOL_CAPABILITY_UNAVAILABLE"; }
        String approval = approvalUnavailableReason(version);
        if (approval != null) { return approval; }
        long matches = executors.stream().filter(executor -> executor.executionTarget() == version.executionTarget() && executor.supports(version)).count();
        return matches == 1 ? null : matches == 0 ? EXECUTOR_UNAVAILABLE : "WORKFLOW_TOOL_EXECUTOR_AMBIGUOUS";
    }

    static String approvalUnavailableReason(AgentCapabilityVersion version) {
        return version != null && version.minimumApprovalMode() != AgentApprovalMode.NONE ? TOOL_APPROVAL_UNAVAILABLE : null;
    }

    @Override
    public List<WorkflowTemplateValidationResult.Error> validate(SecurityContext context, WorkflowTemplate template) {
        Objects.requireNonNull(context, "context");
        if (!context.appId().equals(template.appId()) || template.tenantId() != null && !context.tenantId().equals(template.tenantId())) {
            throw new IllegalArgumentException("Workflow capability scope does not match trusted context");
        }
        return validateOwned(context, template);
    }

    @Override
    public List<WorkflowTemplateValidationResult.Error> validateDraftSafety(SecurityContext context, WorkflowNodeTemplate node) {
        var access = httpProfiles == null ? null : httpProfiles.getIfAvailable();
        return WorkflowHttpProfileAccess.validateDraftSafety(context, node, access);
    }

    @Override
    public List<WorkflowTemplateValidationResult.Error> validateInstallation(SecurityContext original, NativeMetadataOwner owner,
            WorkflowTemplate template) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(template, "template");
        if (owner.scope().equals(MetadataScope.GLOBAL) || !original.appId().equals(owner.appId()) || !template.appId().equals(owner.appId())
                || !Objects.equals(template.tenantId(), owner.tenantId())) {
            throw new IllegalArgumentException("Workflow installation capability owner does not match template and trusted App");
        }
        var allowed = owners.requireAllowed(original, owner, "workflow:template:publish");
        if (allowed == null || !allowed.owner().equals(owner)) {
            throw new IllegalArgumentException("Workflow installation capability owner authorization changed");
        }
        return validateOwned(original, template);
    }

    private List<WorkflowTemplateValidationResult.Error> validateOwned(SecurityContext original, WorkflowTemplate template) {
        var metadataScope = io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(template.appId(), template.tenantId());
        // Sandbox metadata selects explicit APP/GLOBAL resources. Its runtime policy also needs the operation tenant for APP ownership.
        var runtimeScope = new SandboxRuntimeScope(template.tenantId() == null ? original.tenantId() : template.tenantId(), template.appId());
        return validationErrors(template, node -> unavailableReason(original, metadataScope, runtimeScope, node));
    }

    private List<WorkflowTemplateValidationResult.Error> validationErrors(WorkflowTemplate template,
            java.util.function.Function<WorkflowNodeTemplate, String> unavailable) {
        return template.nodes().stream().map(node -> {
            String reason = unavailable.apply(node);
            return reason == null ? null : new WorkflowTemplateValidationResult.Error(reason,
                    "The selected workflow execution capability is unavailable", node.nodeKey(), null,
                    switch (node.nodeType()) {
                        case TOOL -> "capabilityCode";
                        case SANDBOX -> "sandbox";
                        case HTTP -> "http.profileId";
                        default -> "config";
                    });
        }).filter(Objects::nonNull).toList();
    }

    private String mechanismUnavailable(WorkflowNodeTemplate node) {
        if (node.nodeType() == WorkflowNodeType.SUB_WORKFLOW) { return "WORKFLOW_SUB_WORKFLOW_UNAVAILABLE"; }
        if (engines.getIfAvailable() == null) { return EXECUTOR_UNAVAILABLE; }
        if (node.nodeType() == WorkflowNodeType.CONDITION || node.nodeType() == WorkflowNodeType.LOOP) {
            return nativeConditionAvailable() ? null : WorkflowDesignerAnalysisService.NATIVE_UNAVAILABLE;
        }
        if (List.of(WorkflowNodeType.START, WorkflowNodeType.END, WorkflowNodeType.FORM, WorkflowNodeType.FORK, WorkflowNodeType.JOIN)
                .contains(node.nodeType())) { return null; }
        try {
            return WorkflowNodeExecutorResolver.composite(nodeResolvers).resolve(node).isPresent() ? null : EXECUTOR_UNAVAILABLE;
        } catch (RuntimeException invalid) { return "WORKFLOW_NODE_CONFIG_INVALID"; }
    }

    private AgentCapabilityVersion toolVersion(MetadataOwner scope, WorkflowNodeTemplate node) {
        AgentCapabilityRepository repository = capabilities.getIfAvailable();
        if (repository == null) { return null; }
        try {
            Object code = node.config().get("capabilityCode");
            Object version = node.config().get("capabilityVersion");
            if (!(code instanceof String text) || !(version instanceof Number number)) { return null; }
            AgentCapabilityRef ref = AgentCapabilityRef.of(text, new java.math.BigDecimal(number.toString()).intValueExact());
            return repository.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), ref).filter(value -> visible(value, scope) && value.ref().equals(ref)).orElse(null);
        } catch (IllegalArgumentException | ArithmeticException invalid) { return null; }
    }

    private static boolean visible(AgentCapabilityVersion version, MetadataOwner scope) {
        return version.scope().appId().equals(scope.appId())
                && (version.scope().tenantId() == null || version.scope().tenantId().equals(scope.tenantId()));
    }

    private static WorkflowNodeTemplate probe(WorkflowNodeType type, WorkflowWaitConfig.Mode mode) {
        Map<String, Object> config = Map.of();
        if (type == WorkflowNodeType.HTTP) {
            config = WorkflowHttpProfileAccess.catalogProbe();
        }
        if (type == WorkflowNodeType.WAIT) {
            config = Map.of("wait", switch (mode) {
                case SIGNAL -> Map.of("mode", "SIGNAL", "signalType", "catalog", "inputSchema", Map.of("type", "object", "properties", Map.of(), "additionalProperties", false));
                case DELAY -> Map.of("mode", "DELAY", "delaySeconds", 1);
                case UNTIL -> Map.of("mode", "UNTIL", "until", "2099-01-01T00:00:00Z");
            });
        }
        return new WorkflowNodeTemplate("catalog", "Catalog", type, WorkflowOwnerType.PLATFORM, "catalog", 0, true,
                Map.of(), Map.of(), config, Map.of());
    }

    public record NodeCapability(WorkflowNodeType nodeType, String mode, boolean available, String unavailableReason) { }
    public record ToolCapability(String capabilityCode, int capabilityVersion, boolean available, String unavailableReason) { }
}
