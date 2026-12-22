package io.saasforge.app.workflow.designer;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowDataSchema;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractIndex;
import io.saasforge.workflow.core.graph.WorkflowGraphDataContractResolver;
import io.saasforge.workflow.core.graph.WorkflowGraphCompiler;
import io.saasforge.workflow.core.graph.WorkflowNodeType;
import io.saasforge.workflow.core.graph.WorkflowStartInputContractAttestor;
import io.saasforge.workflow.core.runtime.WorkflowLoopReducerRegistry;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.graph.WorkflowNodeOutputContractProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisResponse.EdgeContract;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisResponse.Field;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisResponse.InputCandidate;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisResponse.NodeContract;
import static io.saasforge.app.workflow.designer.WorkflowDesignerAnalysisResponse.PortContract;

@Service
public class WorkflowDesignerAnalysisService {
    static final String UNAVAILABLE = "WORKFLOW_DATA_SCHEMA_UNAVAILABLE";
    static final String NATIVE_UNAVAILABLE = "WORKFLOW_NATIVE_CONDITION_UNAVAILABLE";
    private final WorkflowTemplateManagementUseCase templates;
    private final ObjectProvider<AgentCapabilityRepository> capabilities;
    private final List<WorkflowNodeOutputContractProvider> outputProviders;
    private final ObjectMapper mapper;
    private final WorkflowDesignerToolTestService toolTests;
    private final WorkflowDesignerRuntimeCapabilities runtime;
    private final WorkflowLoopReducerRegistry reducers;
    private final WorkflowTemplateContentHasher hasher = new WorkflowTemplateContentHasher();

    public WorkflowDesignerAnalysisService(WorkflowTemplateManagementUseCase templates,
            ObjectProvider<AgentCapabilityRepository> capabilities, List<WorkflowNodeOutputContractProvider> outputProviders,
            ObjectMapper mapper) {
        this(templates, capabilities, outputProviders, mapper, null);
    }

    public WorkflowDesignerAnalysisService(WorkflowTemplateManagementUseCase templates,
            ObjectProvider<AgentCapabilityRepository> capabilities, List<WorkflowNodeOutputContractProvider> outputProviders,
            ObjectMapper mapper, WorkflowDesignerToolTestService toolTests) {
        this(templates, capabilities, outputProviders, mapper, toolTests, null);
    }

    public WorkflowDesignerAnalysisService(WorkflowTemplateManagementUseCase templates,
            ObjectProvider<AgentCapabilityRepository> capabilities, List<WorkflowNodeOutputContractProvider> outputProviders,
            ObjectMapper mapper, WorkflowDesignerToolTestService toolTests, ObjectProvider<WorkflowDesignerRuntimeCapabilities> runtime) {
        this(templates, capabilities, outputProviders, mapper, toolTests, runtime, null);
    }

    @Autowired
    public WorkflowDesignerAnalysisService(WorkflowTemplateManagementUseCase templates,
            ObjectProvider<AgentCapabilityRepository> capabilities, List<WorkflowNodeOutputContractProvider> outputProviders,
            ObjectMapper mapper, WorkflowDesignerToolTestService toolTests, ObjectProvider<WorkflowDesignerRuntimeCapabilities> runtime,
            ObjectProvider<WorkflowLoopReducerRegistry> reducers) {
        this.reducers = reducers == null ? WorkflowLoopReducerRegistry.empty() : reducers.getIfAvailable(WorkflowLoopReducerRegistry::empty);
        this.runtime = runtime == null ? null : runtime.getIfAvailable();
        this.templates = Objects.requireNonNull(templates);
        this.capabilities = Objects.requireNonNull(capabilities);
        this.outputProviders = List.copyOf(outputProviders);
        this.mapper = Objects.requireNonNull(mapper);
        this.toolTests = toolTests;
    }

    public WorkflowDesignerAnalysisResponse analyze(SecurityContext context, WorkflowDesignerAnalysisRequest request) {
        return inspect(context, request).response();
    }

    Analysis inspect(SecurityContext context, WorkflowDesignerAnalysisRequest request) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        WorkflowTemplate stored = templates.get(context, request.flowCode(), request.version(), request.draft().scope());
        if (!stored.appId().equals(context.appId()) || stored.tenantId() != null && !stored.tenantId().equals(context.tenantId())
                || stored.id() == null || !stored.flowCode().equals(request.flowCode()) || stored.version() != request.version()) {
            throw new IllegalArgumentException("Workflow template scope or identity does not match trusted context");
        }
        if (stored.flowMode() != WorkflowFlowMode.GRAPH || request.draft().flowMode() != WorkflowFlowMode.GRAPH) {
            throw new IllegalArgumentException("Designer analysis requires GRAPH mode");
        }
        if (request.draft().nodes().size() > 256 || request.draft().graphDefinition().edges().size() > 512) {
            throw new IllegalArgumentException("Workflow designer graph limit exceeded");
        }
        WorkflowTemplate snapshot = new WorkflowTemplate(stored.id(), stored.appId(), stored.tenantId(), stored.flowCode(),
                request.draft().flowName(), stored.flowMode(), stored.version(), stored.status(), stored.serviceScope(),
                request.draft().toNodeTemplates(), stored.templateConfig(), request.draft().graphDefinition(),
                Map.of(), null, stored.description(), stored.publishedAt(), stored.audit());
        String digest = hasher.authoringDigest(snapshot);
        List<WorkflowTemplateValidationResult.Error> diagnostics = new ArrayList<>(templates.validateDraft(context, snapshot).errors());
        WorkflowDesignerToolContracts tools = new WorkflowDesignerToolContracts(snapshot, context, capabilities.getIfAvailable(), mapper);
        List<WorkflowNodeOutputContractProvider> providers = new ArrayList<>(outputProviders);
        if (providers.stream().noneMatch(WorkflowToolOutputContractProvider.class::isInstance)) {
            providers.add(new WorkflowToolOutputContractProvider(capabilities));
        }
        WorkflowGraphDataContractIndex index = null;
        try {
            index = new WorkflowGraphDataContractResolver(new WorkflowGraphCompiler(reducers),
                    new WorkflowStartInputContractAttestor(hasher), providers, reducers, hasher).analyze(snapshot);
        } catch (RuntimeException unavailable) {
            // Partial or unsupported graphs retain their author payload and independent node metadata.
        }
        List<NodeContract> nodes = new ArrayList<>();
        for (WorkflowNodeTemplate node : snapshot.nodes()) {
            WorkflowDataSchema input = input(index, node.nodeKey());
            if (input == null && node.nodeType() == WorkflowNodeType.START) {
                try {
                    var attestation = new WorkflowStartInputContractAttestor(hasher).attest(snapshot);
                    input = new WorkflowDataSchema("designer-start:" + node.nodeKey(), attestation.sourceFactId(),
                            io.saasforge.workflow.core.graph.WorkflowDataClassification.NORMAL, true, attestation.projection());
                } catch (RuntimeException unavailable) { /* A missing declaration remains unavailable. */ }
            }
            List<Field> inputFields = fields(input);
            List<PortContract> ports = new ArrayList<>();
            for (String port : snapshot.graphDefinition().edges().stream().filter(edge -> edge.sourceNodeKey().equals(node.nodeKey()))
                    .map(edge -> edge.sourcePort()).distinct().toList()) {
                WorkflowDataSchema output = output(index, node.nodeKey(), port);
                if (output == null && node.nodeType() == WorkflowNodeType.START) { output = input; }
                ports.add(new PortContract(port, fields(output), output != null, output == null ? tools.outputUnavailableReason(node.nodeKey()) : null));
            }
            var incoming = snapshot.graphDefinition().edges().stream().filter(edge -> edge.targetNodeKey().equals(node.nodeKey())).toList();
            boolean runtimeInputs = runtime == null || runtime.graphRuntimeAvailable();
            List<InputCandidate> candidates = new ArrayList<>();
            for (Field field : inputFields) {
                boolean direct = runtimeInputs && !field.path().contains(".");
                candidates.add(new InputCandidate(field.path(), direct ? field.path() : null,
                        incoming.size() == 1 ? incoming.getFirst().sourceNodeKey() : node.nodeKey(),
                        incoming.size() == 1 ? incoming.getFirst().sourcePort() : null,
                        field.type(), field.elementType(), field.required(), field.nullable(), runtimeInputs,
                        runtimeInputs ? null : WorkflowDesignerRuntimeCapabilities.EXECUTOR_UNAVAILABLE, direct));
            }
            String runtimeReason = runtime == null ? WorkflowDesignerRuntimeCapabilities.approvalUnavailableReason(tools.version(node.nodeKey()))
                    : runtime.unavailableReason(context, request.draft().scope(), node);
            if (runtimeReason != null && diagnostics.stream().noneMatch(error -> runtimeReason.equals(error.code()) && node.nodeKey().equals(error.nodeKey()))) {
                diagnostics.add(new WorkflowTemplateValidationResult.Error(runtimeReason, "The selected workflow execution capability is unavailable",
                        node.nodeKey(), null, node.nodeType() == WorkflowNodeType.TOOL ? "capabilityCode" : "config"));
            }
            nodes.add(new NodeContract(node.nodeKey(), inputFields, ports, tools.arguments(node.nodeKey()), tools.argumentsSchema(node.nodeKey()), candidates,
                    input != null, input == null ? UNAVAILABLE : null,
                    node.nodeType() == WorkflowNodeType.TOOL ? toolTests != null && toolTests.supported(context, tools.version(node.nodeKey()))
                            ? List.of("ARGUMENTS", "TOOL") : List.of("ARGUMENTS")
                            : node.nodeType() == WorkflowNodeType.FORM || node.nodeType() == WorkflowNodeType.APPROVAL || node.nodeType() == WorkflowNodeType.END
                            ? List.of("SAMPLE_OUTPUT") : (node.nodeType() == WorkflowNodeType.CONDITION || node.nodeType() == WorkflowNodeType.LOOP)
                            && runtime != null && runtime.nativeConditionAvailable() ? List.of("CONDITION") : List.of(),
                    runtime != null && runtimeReason == null, runtimeReason == null && runtime == null ? WorkflowDesignerRuntimeCapabilities.EXECUTOR_UNAVAILABLE : runtimeReason));
        }
        List<EdgeContract> edges = new ArrayList<>();
        for (var edge : snapshot.graphDefinition().edges()) {
            WorkflowDataSchema source = output(index, edge.sourceNodeKey(), edge.sourcePort());
            WorkflowDataSchema target = null;
            if (index != null) {
                try { target = index.requireEdge(index.owner(), digest, edge).target().schema(); }
                catch (RuntimeException unavailable) { /* Keep the unavailable edge visible. */ }
            }
            boolean available = source != null && target != null;
            edges.add(new EdgeContract(edge.edgeKey(), edge.sourceNodeKey(), edge.sourcePort(), edge.targetNodeKey(),
                    fields(source), fields(target), available, available ? null : source == null ? tools.outputUnavailableReason(edge.sourceNodeKey()) : UNAVAILABLE,
                    (edge.inputMapping().isEmpty() || available) && (runtime == null || runtime.graphRuntimeAvailable()), available ? List.of("MAPPING") : List.of()));
        }
        return new Analysis(snapshot, index, tools, new WorkflowDesignerAnalysisResponse(snapshot.id(), snapshot.flowCode(), snapshot.version(),
                digest, hasher.revisionDigest(stored), runtime != null && runtime.nativeConditionAvailable(),
                runtime != null && runtime.nativeConditionAvailable() ? null : NATIVE_UNAVAILABLE, List.copyOf(nodes), List.copyOf(edges), List.copyOf(diagnostics)));
    }

    static WorkflowDataSchema input(WorkflowGraphDataContractIndex index, String nodeKey) {
        return index == null ? null : schema(index, index.nodeExecutionInputs().get(nodeKey));
    }

    private static WorkflowDataSchema output(WorkflowGraphDataContractIndex index, String nodeKey, String port) {
        var output = index == null ? null : index.nodeOutputs().get(nodeKey);
        var reference = output == null ? null : output.ports().get(port);
        return reference == null ? null : schema(index, reference.contractId());
    }

    private static WorkflowDataSchema schema(WorkflowGraphDataContractIndex index, String id) {
        return id != null && index.contracts().get(id) instanceof WorkflowGraphDataContractIndex.Available available
                ? available.contract().schema() : null;
    }

    static List<Field> fields(WorkflowDataSchema schema) {
        return schema == null ? List.of() : schema.fields().stream().filter(field -> field.exposable() && !field.classification().isSensitive())
                .map(field -> new Field(field.path(), field.path(), field.type(), field.elementType(), field.required(), field.nullable(), null, List.of())).toList();
    }

    record Analysis(WorkflowTemplate snapshot, WorkflowGraphDataContractIndex index, WorkflowDesignerToolContracts tools,
                    WorkflowDesignerAnalysisResponse response) { }
}
