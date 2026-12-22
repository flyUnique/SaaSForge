package io.saasforge.fileparsing.application.toolflow.compile;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseEvalDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseValueBinding;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowDiagnostic;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Pure structural/type compilation; never opens files, creates owners, or invokes tools. */
public final class FileParseFlowCompiler {
    public static final String VERSION = "1";
    private final FileParseToolRegistry tools;
    private final FileParseFlowExpressionAdapter expressions;
    private final FileParseFlowBindingCompiler bindings = new FileParseFlowBindingCompiler();

    public FileParseFlowCompiler(FileParseToolRegistry tools, FileParseFlowExpressionAdapter expressions) {
        this.tools = Objects.requireNonNull(tools); this.expressions = Objects.requireNonNull(expressions);
    }

    public FileParseFlowPlan compile(FileParseFlowCompileRequest request) {
        Objects.requireNonNull(request);
        io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts.json(
                request.definition().toJson(), request.limits().maximumDefinitionBytes());
        var state = new State(request);
        state.visit(request.definition().body(), "body", Map.of(), new LinkedHashMap<>(), 1, 0);
        var cost = new FileParseFlowCostAnalyzer(tools).analyze(request, state.collections, state.evaluations);
        List<FileParseFlowPlan.ToolDependency> dependencies = state.dependencies.values().stream()
                .sorted(java.util.Comparator.comparing(FileParseFlowPlan.ToolDependency::code).thenComparing(FileParseFlowPlan.ToolDependency::version)).toList();
        Map<String, Object> expressionDigests = new LinkedHashMap<>();
        state.plans.forEach((key, plan) -> expressionDigests.put(key, expressionIdentity(plan)));
        String digest = digest(Map.of("compiler", VERSION, "definition", request.definition().toJson(), "stage", request.stageCode(),
                "input", request.inputSchema(), "schemas", state.schemas, "expressions", expressionDigests, "tools", dependencies,
                "limits", request.limits(), "cost", cost));
        return new FileParseFlowPlan(VERSION, request.definition(), request.stageCode(), request.inputSchema(), state.schemas,
                state.plans, dependencies, request.limits(), cost, digest);
    }

    /** Metadata only. The same exact descriptor closure used by compilation qualifies frozen native targets. */
    public Map<String, FileParseToolDescriptor> toolDescriptors(FileParseFlowPlan plan) {
        var descriptors = new LinkedHashMap<String, FileParseToolDescriptor>();
        collectDescriptors(plan.definition().body(), plan, descriptors);
        return Map.copyOf(descriptors);
    }
    private void collectDescriptors(FileParseFlowNodeDefinition node, FileParseFlowPlan plan, Map<String, FileParseToolDescriptor> descriptors) {
        if (node instanceof FileParseFlowNodeDefinition.Tool tool) {
            var descriptor = tools.require(tool.tool().code(), tool.tool().version()).descriptor();
            var dependency = plan.tools().stream().filter(d -> d.code().equals(descriptor.code()) && d.version().equals(descriptor.version()))
                    .findFirst().orElseThrow(() -> new IllegalArgumentException("FLOW_TOOL_BINDING_MISSING"));
            if (!dependency.implementationDigest().equals(descriptor.implementationDigest()) || !dependency.descriptorDigest().equals(descriptorDigest(descriptor)))
                throw new IllegalArgumentException("FLOW_TOOL_BINDING_DRIFT");
            descriptors.put(tool.id(), descriptor);
        }
        node.children().forEach(child -> collectDescriptors(child, plan, descriptors));
    }

    private final class State {
        private final FileParseFlowCompileRequest request;
        private final Map<String, FileParseFlowPortSchema> schemas = new LinkedHashMap<>();
        private final Map<String, FileParseFlowPortSchema> collections = new LinkedHashMap<>();
        private final Map<String, FileParseFlowExpressionPlan> plans = new LinkedHashMap<>();
        private final Map<String, Integer> evaluations = new LinkedHashMap<>();
        private final Map<String, FileParseFlowPlan.ToolDependency> dependencies = new LinkedHashMap<>();
        State(FileParseFlowCompileRequest request) { this.request = request; }

        FileParseFlowPortSchema visit(FileParseFlowNodeDefinition node, String path, Map<String, FileParseFlowPortSchema> visible,
                LinkedHashMap<String, FileParseFlowPortSchema> loops, int depth, int foreachDepth) {
            if (depth > request.limits().maximumDepth() || foreachDepth > request.limits().maximumForeachDepth()) throw failure(path, "FLOW_DEPTH_EXCEEDED", "Flow nesting exceeds its budget");
            FileParseFlowPortSchema result;
            try {
                result = switch (node) {
                    case FileParseFlowNodeDefinition.Tool tool -> tool(tool, path, visible, loops);
                    case FileParseFlowNodeDefinition.Sequence sequence -> {
                        var completed = new LinkedHashMap<>(visible);
                        for (var child : sequence.steps()) completed.put(child.id(), visit(child, path + "/steps/" + child.id(), completed, loops, depth + 1, foreachDepth));
                        yield binding(sequence.yieldValue(), path + "/yield", sequence.id(), completed, loops);
                    }
                    case FileParseFlowNodeDefinition.Switch choice -> {
                        var outputs = new ArrayList<FileParseFlowPortSchema>();
                        for (var branch : choice.cases()) {
                            binding(branch.when(), path + "/cases/" + branch.code() + "/when", node.id(), visible, loops);
                            outputs.add(visit(branch.body(), path + "/cases/" + branch.code() + "/body", visible, loops, depth + 1, foreachDepth));
                        }
                        outputs.add(visit(choice.defaultBranch().body(), path + "/default/" + choice.defaultBranch().code(), visible, loops, depth + 1, foreachDepth));
                        yield common(outputs);
                    }
                    case FileParseFlowNodeDefinition.Parallel parallel -> {
                        var fields = new LinkedHashMap<String, FileParseFlowPortSchema>();
                        for (var branch : parallel.branches()) fields.put(branch.code(), visit(branch.body(), path + "/branches/" + branch.code(), visible, loops, depth + 1, foreachDepth));
                        yield FileParseFlowPortSchema.object(fields, fields.keySet());
                    }
                    case FileParseFlowNodeDefinition.Foreach foreach -> {
                        if (foreach.parallelism() > request.limits().maximumConcurrency()) throw new IllegalArgumentException("flow concurrency exceeds its budget");
                        var items = binding(foreach.items(), path + "/items", node.id(), visible, loops);
                        if (!"array".equals(items.type()) || items.nullable() || !Set.of("PAGE_MANIFEST", "GROUP_MANIFEST", "REGION_MANIFEST").contains(items.port())
                                || items.maximumItems() < 0) throw new IllegalArgumentException("foreach requires a bounded published source manifest");
                        if(foreach.maximumItems()!=null) {
                            var bounded=(tools.jackson.databind.node.ObjectNode)items.schema();
                            bounded.put("maxItems",Math.min(items.maximumItems(),foreach.maximumItems()));items=new FileParseFlowPortSchema(bounded);
                        }
                        if(items.maximumItems()>request.limits().maximumItems() || items.schema().path("minItems").asInt(0)>items.maximumItems())
                            throw new IllegalArgumentException("foreach source exceeds its item budget");
                        if (foreach.failurePolicy() == FileParseFlowNodeDefinition.FailurePolicy.COLLECT_OUTCOMES && !request.inputSchema().collectOutcomesAllowed()) throw new IllegalArgumentException("stage contract does not support collected outcomes");
                        collections.put(node.id(), items);
                        var nested = new LinkedHashMap<>(loops); nested.put(node.id(), items.items());
                        var value = visit(foreach.body(), path + "/body", visible, nested, depth + 1, foreachDepth + 1);
                        var fields = new LinkedHashMap<String, FileParseFlowPortSchema>();
                        fields.put("itemKey", FileParseFlowPortSchema.boundedString(1,256,null)); fields.put("order", FileParseFlowPortSchema.boundedInteger(0,9999));
                        fields.put("outcome", FileParseFlowPortSchema.boundedString(1,12,null)); fields.put("value", value); fields.put("errorRef", FileParseFlowPortSchema.boundedString(1,27,null));
                        var item = FileParseFlowPortSchema.object(fields, foreach.failurePolicy() == FileParseFlowNodeDefinition.FailurePolicy.REQUIRE_ALL
                                ? Set.of("itemKey", "order", "outcome", "value") : Set.of("itemKey", "order", "outcome"));
                        yield FileParseFlowPortSchema.object(Map.of("collectionDigest", FileParseFlowPortSchema.boundedString(64,64,"^[a-f0-9]{64}$"),
                                "items", FileParseFlowPortSchema.array(item, items.maximumItems(), "OUTCOME_COLLECTION")), Set.of("collectionDigest", "items"));
                    }
                    case FileParseFlowNodeDefinition.Fallback fallback -> {
                        if (fallback.attempts().size() > request.limits().maximumFallbackAttempts()) throw new IllegalArgumentException("fallback budget exceeded");
                        var outputs = new ArrayList<FileParseFlowPortSchema>();
                        for (var attempt : fallback.attempts()) {
                            var output = visit(attempt.body(), path + "/attempts/" + attempt.code(), visible, loops, depth + 1, foreachDepth);
                            if (attempt.acceptance() != null) {
                                for (String required : attempt.acceptance().requiredPaths()) output.at(required);
                                if (attempt.acceptance().expression() != null) {
                                    var accepted = new LinkedHashMap<>(visible); accepted.put(attempt.body().id(), output);
                                    binding(attempt.acceptance().expression(), path + "/attempts/" + attempt.code() + "/acceptance", node.id(), accepted, loops);
                                }
                            }
                            outputs.add(output);
                        }
                        yield common(outputs);
                    }
                };
            } catch (CompileException exception) { throw exception; }
            catch (IllegalArgumentException exception) { throw failure(path, "FLOW_CONTRACT_INVALID", exception.getMessage()); }
            schemas.put(node.id(), result);
            return result;
        }

        private FileParseFlowPortSchema tool(FileParseFlowNodeDefinition.Tool tool, String path, Map<String, FileParseFlowPortSchema> visible,
                LinkedHashMap<String, FileParseFlowPortSchema> loops) {
            var registered=tools.require(tool.tool().code(), tool.tool().version());var descriptor=registered.descriptor();
            if(registered instanceof io.saasforge.fileparsing.port.toolflow.FileParseExpressionEvaluationTool evaluation
                    && (!(tool.inputs().get("value") instanceof FileParseEvalDefinition expression) || expression.resultType()!=evaluation.resultType()))
                throw new IllegalArgumentException("expression.eval requires its explicit typed shared EVAL binding");
            if (!descriptor.allowedStages().contains(request.stageCode()) || tool.retry().maxAttempts() > request.limits().maximumToolAttempts()
                    || tool.retry().maxAttempts() > descriptor.retryContract().maximumAttempts()) throw new IllegalArgumentException("tool is not eligible for this stage or retry budget");
            var input = new FileParseFlowPortSchema(descriptor.inputSchema());
            if (!"object".equals(input.type()) || !tool.inputs().keySet().containsAll(input.required()) || !input.properties().keySet().containsAll(tool.inputs().keySet())) throw new IllegalArgumentException("tool input ports do not match the descriptor");
            new FileParseFlowPortSchema(descriptor.parameterSchema()).validateValue(JsonContractSupport.strictMapper().valueToTree(tool.parameters()));
            for (var entry : tool.inputs().entrySet()) {
                var source = binding(entry.getValue(), path + "/inputs/" + entry.getKey(), tool.id(), visible, loops);
                if (!input.properties().get(entry.getKey()).accepts(source)) throw new IllegalArgumentException("binding type is incompatible with tool input port");
            }
            dependencies.put(descriptor.code() + "@" + descriptor.version(), new FileParseFlowPlan.ToolDependency(descriptor.code(), descriptor.version(), descriptor.implementationDigest(), descriptorDigest(descriptor)));
            return new FileParseFlowPortSchema(descriptor.outputSchema());
        }

        private FileParseFlowPortSchema binding(FileParseValueBinding binding, String slot, String nodeId, Map<String, FileParseFlowPortSchema> visible,
                LinkedHashMap<String, FileParseFlowPortSchema> loops) {
            if (binding instanceof FileParseValueBinding.Reference reference) return bindings.reference(reference, request.inputSchema(), visible, loops);
            if (binding instanceof FileParseEvalDefinition eval) {
                var inputs = new LinkedHashMap<String, FileParseFlowPortSchema>();
                for (var entry : eval.inputs().entrySet()) inputs.put(entry.getKey(), binding(entry.getValue(), slot + "/inputs/" + entry.getKey(), nodeId, visible, loops));
                var identity = new ExpressionPlanIdentity(request.scope(), "file-parse-profile", request.resourceId(), request.resourceVersion(), nodeId, slot);
                var compiled=expressions.compile(eval, inputs, identity, request.mode());plans.put(slot,compiled);
                evaluations.merge(nodeId, 1, Integer::sum);
                if(eval.resultType()==io.saasforge.expression.model.ExpectedResultType.STRING)
                    return new FileParseFlowPortSchema(JsonContractSupport.strictMapper().createObjectNode().put("type","string")
                            .put("maxLength",compiled.expression().policySnapshot().hardLimits().stringBytes()));
            }
            return bindings.literal(binding);
        }
    }

    private static FileParseFlowPortSchema common(List<FileParseFlowPortSchema> outputs) {
        outputs = outputs.stream().map(FileParseFlowPortSchema::withoutLiterals).toList();
        var first = outputs.getFirst();
        if ("object".equals(first.type()) && first.properties().isEmpty() && !first.schema().path("additionalProperties").equals(io.saasforge.common.json.JsonContractSupport.strictMapper().booleanNode(false))) throw new IllegalArgumentException("branch output cannot be an unconstrained object");
        for (var output : outputs) if (!first.accepts(output) || !output.accepts(first)) throw new IllegalArgumentException("branch output schemas are incompatible");
        return first;
    }

    public static String descriptorDigest(FileParseToolDescriptor descriptor) {
        var values = new LinkedHashMap<String, Object>();
        values.put("code", descriptor.code()); values.put("version", descriptor.version()); values.put("implementation", descriptor.implementationDigest());
        values.put("stages", descriptor.allowedStages().stream().map(Enum::name).sorted().toList());
        values.put("targets", descriptor.supportedTargets().stream().map(Enum::name).sorted().toList());
        values.put("input", descriptor.inputSchema()); values.put("parameters", descriptor.parameterSchema()); values.put("output", descriptor.outputSchema());
        values.put("effect", descriptor.effectClass()); values.put("resources", descriptor.resourceLimits());
        values.put("contentFailures", descriptor.supportedContentFailures().stream().map(Enum::name).sorted().toList()); values.put("replay", descriptor.replayContract());
        values.put("debug", descriptor.debugSupport().stream().map(Enum::name).sorted().toList()); values.put("roles", descriptor.outputRoles().stream().map(Enum::name).sorted().toList());
        values.put("provenance", descriptor.provenanceContract());
        values.put("retryContract",descriptor.retryContract());
        values.put("portGrants",descriptor.portGrants().stream().map(Enum::name).sorted().toList());
        return digest(values);
    }

    private static Map<String, Object> expressionIdentity(FileParseFlowExpressionPlan plan) {
        var expression = plan.expression();
        return Map.of("identity", plan.identity(), "binding", plan.bindingDigest(), "capabilities", plan.capabilityDigest(), "resultType", expression.resultType(),
                "source", expression.normalizedExpressionDigest(), "functions", expression.functionRegistryDigest(), "schema", expression.contextSchemaDigest(),
                "policy", expression.policyDigest(), "engine", expression.engineArtifactVersion(), "security", expression.securityProfileVersion());
    }

    private static String digest(Object value) { return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(value)); }
    private static CompileException failure(String path, String code, String message) {
        return new CompileException(List.of(new FileParseFlowDiagnostic(code, path, null, message == null ? "Flow contract is invalid" : message)));
    }
    public static final class CompileException extends IllegalArgumentException {
        private final List<FileParseFlowDiagnostic> diagnostics;
        public CompileException(List<FileParseFlowDiagnostic> diagnostics) { super(diagnostics.getFirst().safeMessage()); this.diagnostics = List.copyOf(diagnostics); }
        public List<FileParseFlowDiagnostic> diagnostics() { return diagnostics; }
    }
}
