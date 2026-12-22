package io.saasforge.fileparsing.application.toolflow.proof;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionAdapter;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowExpressionEvidence;
import io.saasforge.fileparsing.application.toolflow.runtime.control.FallbackControl;
import io.saasforge.fileparsing.application.toolflow.runtime.control.SwitchControl;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseEvalDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowNodeDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowValueResolver;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseValueBinding;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowExpressionResult;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.proof.ProjectionFlowProof;
import io.saasforge.fileparsing.core.toolflow.proof.VerifiedQualitySelection;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplayBudget;
import io.saasforge.fileparsing.port.toolflow.FileParseFlowPureReplaySources;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Pure control interpretation over a verified quality selection. It owns no durable nodes, attempts, receipts or native calls. */
public final class FileParseProjectionFlowReplayer {
    private static final Set<FileParseStageCode> PURE_STAGES = Set.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE);
    private final FileParseToolRegistry tools;
    private final FileParseFlowExpressionAdapter expressions;
    private final FileParseFlowPureReplayBudget budget;
    private final FileParseFlowPureReplaySources sources;

    public FileParseProjectionFlowReplayer(FileParseToolRegistry tools, FileParseFlowExpressionAdapter expressions,
            FileParseFlowPureReplayBudget budget, FileParseFlowPureReplaySources sources) {
        this.tools = Objects.requireNonNull(tools); this.expressions = Objects.requireNonNull(expressions);
        this.budget = Objects.requireNonNull(budget); this.sources = Objects.requireNonNull(sources);
    }
    public ProjectionFlowProof replay(VerifiedQualitySelection selection, List<FileParseFlowPlan> effectivePureStages) {
        return execute(selection, effectivePureStages, null);
    }
    /** Final read-only verification consumes the original typed EVAL receipts; missing receipts never trigger new evaluation. */
    public ProjectionFlowProof verify(VerifiedQualitySelection selection, List<FileParseFlowPlan> effectivePureStages, ProjectionFlowProof proof) {
        require(selection.owningReceiptId().equals(proof.owningReceiptId()) && selection.qualityRoundCode().equals(proof.qualityRoundCode())
                && selection.selectedUnits().equals(proof.selectedUnits()) && effectivePureStages.size() == proof.stages().size());
        return execute(selection, effectivePureStages, proof);
    }
    private ProjectionFlowProof execute(VerifiedQualitySelection selection, List<FileParseFlowPlan> plans, ProjectionFlowProof accepted) {
        require(plans.size() <= 3);
        JsonNode current = selection.input(); var stages = new ArrayList<ProjectionFlowProof.Stage>(); int previous = -1;
        for (int index = 0; index < plans.size(); index++) {
            var plan = plans.get(index);
            require(PURE_STAGES.contains(plan.stageCode()) && plan.stageCode().ordinal() > previous && plan.targetBindings().isEmpty());
            previous = plan.stageCode().ordinal(); qualify(plan.definition().body(), plan);
            for (var expression : plan.expressions().values()) require(expression.identity().appId().equals(selection.owner().scope().sourceAppId())
                    && (expression.identity().tenantId() == null || expression.identity().tenantId().equals(selection.owner().scope().tenantId())));
            plan.inputSchema().validateValue(current);
            var saved = accepted == null ? null : accepted.stages().get(index);
            if (saved != null) require(saved.stage() == plan.stageCode() && saved.planDigest().equals(plan.digest()) && saved.inputDigest().equals(digest(current)));
            var engine = new Engine(selection, plan, current, saved == null ? null : saved.evaluationFacts());
            var result = engine.visit(plan.definition().body(), "body", new Environment(current, Map.of(), new LinkedHashMap<>(), Map.of()));
            require(result.value() != null && result.failure() == null && !result.summary().qualityRejected());
            preserveFrame(current, result.value());
            var evidence = engine.evidence();
            var stage = new ProjectionFlowProof.Stage(plan.stageCode(), plan.digest(), digest(current), digest(result.value()), evidence);
            if (saved != null) require(stage.outputDigest().equals(saved.outputDigest()) && evidence.equals(saved.evaluationFacts()));
            stages.add(stage); current = result.value();
        }
        if (accepted != null) require(accepted.finalDigest().equals(digest(current)) && accepted.value().equals(current));
        return new ProjectionFlowProof(1, selection.owningReceiptId(), selection.qualityRoundCode(), selection.selectedUnits(), stages, current, digest(current));
    }
    private void qualify(FileParseFlowNodeDefinition node, FileParseFlowPlan plan) {
        if (node instanceof FileParseFlowNodeDefinition.Tool definition) {
            var descriptor = tools.require(definition.tool().code(), definition.tool().version()).descriptor();
            require(descriptor.effectClass() == FileParseToolDescriptor.EffectClass.PURE && descriptor.portGrants().isEmpty()
                    && descriptor.allowedStages().contains(plan.stageCode()) && descriptor.supportedContentFailures().isEmpty()
                    && plan.tools().stream().anyMatch(pin -> pin.code().equals(descriptor.code()) && pin.version().equals(descriptor.version())
                        && pin.implementationDigest().equals(descriptor.implementationDigest()) && pin.descriptorDigest().equals(FileParseFlowCompiler.descriptorDigest(descriptor))));
        }
        node.children().forEach(child -> qualify(child, plan));
    }
    private static void preserveFrame(JsonNode before, JsonNode after) {
        var source = before.path("projection"); var result = after.path("projection");
        require(source.isObject() && result.isObject() && source.path("source").equals(result.path("source")));
        for (String field : List.of("retainedProblems", "transformations", "executions")) {
            require(source.path(field).isArray() && result.path(field).isArray() && source.path(field).size() <= result.path(field).size());
            for (int index = 0; index < source.path(field).size(); index++) require(source.path(field).get(index).equals(result.path(field).get(index)));
        }
        if (source.has("problemSources")) {
            require(result.path("problemSources").isArray() && source.path("problemSources").size() <= result.path("problemSources").size());
            for (int index = 0; index < source.path("problemSources").size(); index++)
                require(source.path("problemSources").get(index).equals(result.path("problemSources").get(index)));
        }
    }
    private record Environment(JsonNode stageInput, Map<String, JsonNode> outputs, LinkedHashMap<String, JsonNode> loops,
            Map<String, String> itemKeys) implements FileParseFlowValueResolver.Inputs {
        @Override public JsonNode nodeOutput(String id) { return outputs.get(id); }
        @Override public JsonNode item(String loop) { return loop == null ? loops.isEmpty() ? null : loops.lastEntry().getValue() : loops.get(loop); }
        Environment with(String id, JsonNode value) { var copy = new LinkedHashMap<>(outputs); copy.put(id, value); return new Environment(stageInput, copy, loops, itemKeys); }
        Environment item(String id, FileParseFlowPureReplaySources.Item item) {
            var nested = new LinkedHashMap<>(loops); nested.put(id, item.value()); var keys = new LinkedHashMap<>(itemKeys); keys.put(id, item.key());
            return new Environment(stageInput, outputs, nested, keys);
        }
    }
    private record Result(JsonNode value, FileParseToolResult.Failure failure, FileParseFlowRuntimeRecords.FailureSummary summary) {
        static Result success(JsonNode value) { return new Result(value, null, FileParseFlowRuntimeRecords.FailureSummary.of(null, false)); }
        static Result rejected() { return new Result(null, null, FileParseFlowRuntimeRecords.FailureSummary.of(null, true)); }
    }
    private final class Engine {
        final VerifiedQualitySelection selection;
        final FileParseFlowPlan plan;
        final JsonNode saved;
        final Map<String, JsonNode> evaluations = new LinkedHashMap<>();
        final List<JsonNode> decisions = new ArrayList<>();
        final List<JsonNode> invocations = new ArrayList<>();
        final FileParseFlowValueResolver bindings = new FileParseFlowValueResolver();
        long nodeCount, evaluationCount, byteCount;
        Engine(VerifiedQualitySelection selection, FileParseFlowPlan plan, JsonNode input, JsonNode saved) {
            this.selection = selection; this.plan = plan; this.saved = saved;
            if (saved != null) require(saved.isObject() && saved.path("evaluations").isObject() && saved.path("decisions").isArray()
                    && saved.path("tools").equals(JsonContractSupport.strictMapper().valueToTree(plan.tools())));
        }
        Result visit(FileParseFlowNodeDefinition node, String path, Environment env) {
            if (++nodeCount > plan.limits().maximumDynamicNodes()) throw new IllegalArgumentException("FLOW_PURE_NODE_BUDGET");
            reserve(0, 0, 0); // Check the current physical owner; pure computation creates no durable node.
            var result = switch (node) {
                case FileParseFlowNodeDefinition.Tool tool -> tool(tool, path, env);
                case FileParseFlowNodeDefinition.Sequence sequence -> sequence(sequence, path, env);
                case FileParseFlowNodeDefinition.Switch choice -> choice(choice, path, env);
                case FileParseFlowNodeDefinition.Parallel parallel -> parallel(parallel, path, env);
                case FileParseFlowNodeDefinition.Foreach foreach -> foreach(foreach, path, env);
                case FileParseFlowNodeDefinition.Fallback fallback -> fallback(fallback, path, env);
            };
            if (result.value() != null) {
                plan.nodeSchemas().get(node.id()).validateValue(result.value()); int bytes = CanonicalJson.toCanonicalBytes(result.value()).length;
                if (bytes > plan.limits().maximumNodeOutputBytes())
                    throw new IllegalArgumentException("FLOW_PURE_OUTPUT_BUDGET");
                charge(bytes);
            }
            return result;
        }
        Result tool(FileParseFlowNodeDefinition.Tool definition, String path, Environment env) {
            var tool = tools.require(definition.tool().code(), definition.tool().version()); var values = new LinkedHashMap<String, Object>();
            definition.inputs().forEach((name, binding) -> values.put(name, JsonContractSupport.strictMapper().convertValue(resolve(binding, path+"/inputs/"+name, env), Object.class)));
            var input = new FileParseToolInput(values, definition.parameters(), List.of()); var descriptor = tool.descriptor();
            new FileParseFlowPortSchema(descriptor.inputSchema()).validateValue(JsonContractSupport.strictMapper().valueToTree(values));
            new FileParseFlowPortSchema(descriptor.parameterSchema()).validateValue(JsonContractSupport.strictMapper().valueToTree(definition.parameters()));
            var result = tool.execute(input, new FileParseToolExecutionContext.Pure());
            require(result.createdArtifactIds().isEmpty() && result.issues().isEmpty());
            var invocation = JsonContractSupport.canonicalTree(JsonContractSupport.strictMapper().valueToTree(Map.of(
                    "key", key(path, env), "path", path, "items", env.itemKeys(), "toolDigest", FileParseFlowCompiler.descriptorDigest(descriptor),
                    "inputDigest", digest(input), "outputDigest", digest(result.value() == null ? JsonContractSupport.strictMapper().valueToTree(result) : result.value()))));
            charge(CanonicalJson.toCanonicalBytes(invocation).length); invocations.add(invocation);
            if (result.failure() != null) {
                require(result.failure().kind() != FileParseToolResult.FailureKind.CONTENT);
                return new Result(null, result.failure(), FileParseFlowRuntimeRecords.FailureSummary.of(result.failure(), false));
            }
            new FileParseFlowPortSchema(descriptor.outputSchema()).validateValue(result.value()); return Result.success(result.value());
        }
        Result sequence(FileParseFlowNodeDefinition.Sequence definition, String path, Environment env) {
            var completed = env;
            for (var step : definition.steps()) {
                var result = visit(step, path+"/steps/"+step.id(), completed); if (result.value() == null) return result;
                completed = completed.with(step.id(), result.value());
            }
            return Result.success(resolve(definition.yieldValue(), path+"/yield", completed));
        }
        Result choice(FileParseFlowNodeDefinition.Switch definition, String path, Environment env) {
            var matches = new LinkedHashMap<String, Boolean>();
            for (var branch : definition.cases()) {
                var value = resolve(branch.when(), path+"/cases/"+branch.code()+"/when", env); require(value.isBoolean()); matches.put(branch.code(), value.booleanValue());
            }
            String selected = new SwitchControl().select(matches, definition.defaultBranch().code());
            decision(path, env, "SWITCH", Map.of("selected", selected, "matches", matches));
            for (var branch : definition.cases()) if (branch.code().equals(selected)) return visit(branch.body(), path+"/cases/"+selected+"/body", env);
            return visit(definition.defaultBranch().body(), path+"/default/"+selected, env);
        }
        Result parallel(FileParseFlowNodeDefinition.Parallel definition, String path, Environment env) {
            var output = JsonContractSupport.strictMapper().createObjectNode(); Result failed = null;
            for (var branch : definition.branches()) {
                var result = visit(branch.body(), path+"/branches/"+branch.code(), env);
                if (result.value() == null) failed = merge(failed, result); else output.set(branch.code(), result.value());
            }
            return failed == null ? Result.success(output) : failed;
        }
        Result foreach(FileParseFlowNodeDefinition.Foreach definition, String path, Environment env) {
            var source = resolve(definition.items(), path+"/items", env);
            int maximum=definition.maximumItems()==null?plan.limits().maximumItems():Math.min(definition.maximumItems(),plan.limits().maximumItems());
            require(source.isArray() && source.size() <= maximum);
            var items = sources.resolve(selection, source); require(items.size() == source.size()); var keys = new HashSet<String>();
            var rows = JsonContractSupport.strictMapper().createArrayNode();
            for (int index = 0; index < items.size(); index++) {
                var item = items.get(index); require(item.order() == index && keys.add(item.key()) && item.value().equals(source.get(index)));
                var result = visit(definition.body(), path+"/body", env.item(definition.id(), item)); if (result.value() == null) return result;
                var row = JsonContractSupport.strictMapper().createObjectNode().put("itemKey", item.key()).put("order", item.order()).put("outcome", "SUCCEEDED");
                row.set("value", result.value()); rows.add(row);
            }
            decision(path, env, "FOREACH_MANIFEST", Map.of("sourceDigest", digest(source), "items", items));
            var output = JsonContractSupport.strictMapper().createObjectNode().put("collectionDigest", digest(items)); output.set("items", rows);
            return Result.success(output);
        }
        Result fallback(FileParseFlowNodeDefinition.Fallback definition, String path, Environment env) {
            var control = new FallbackControl(); Result prefix = null;
            for (var attempt : definition.attempts()) {
                String childPath = path+"/attempts/"+attempt.code(); var result = visit(attempt.body(), childPath, env);
                if (result.value() != null) {
                    boolean accepted = control.qualityAllows(attempt.acceptance(), result.value(), null);
                    if (accepted && attempt.acceptance() != null && attempt.acceptance().expression() != null) {
                        var value = resolve(attempt.acceptance().expression(), childPath+"/acceptance", env.with(attempt.body().id(), result.value()));
                        require(value.isBoolean()); accepted = value.booleanValue();
                    }
                    decision(path, env, accepted ? "FALLBACK_ACCEPTANCE" : "QUALITY_REJECTED", Map.of("attempt", attempt.code(), "resultDigest", digest(result.value())));
                    if (accepted) return result;
                    result = Result.rejected();
                }
                prefix = merge(prefix, result);
                if (!control.mayContinue(definition.continueOn(), result.summary())) return prefix;
                decision(path, env, "FALLBACK_PREFIX", Map.of("attempt", attempt.code(), "summary", result.summary()));
            }
            return Objects.requireNonNull(prefix);
        }
        JsonNode resolve(FileParseValueBinding binding, String slot, Environment env) {
            return bindings.resolve(binding, slot, key(slot, env), env, (definition, expressionSlot, nodeKey, values) -> evaluate(definition, expressionSlot, env, values));
        }
        JsonNode evaluate(FileParseEvalDefinition definition, String slot, Environment env, Map<String, Object> values) {
            if (++evaluationCount > plan.limits().maximumExpressionEvaluations()) throw new IllegalArgumentException("FLOW_PURE_EVAL_BUDGET");
            var expression = plan.expressions().get(slot); require(expression != null); String input = digest(values); String key = key(slot, env);
            FileParseFlowExpressionResult result;
            if (saved == null) { reserve(0, 0, 1); result = expressions.evaluate(expression, values); }
            else { var receipt = saved.path("evaluations").path(key); require(receipt.isObject()); result = FileParseFlowExpressionResult.parse(receipt); }
            var value = FileParseFlowExpressionEvidence.require(expression, result, input);
            var receipt = JsonContractSupport.canonicalTree(JsonContractSupport.strictMapper().valueToTree(result));
            charge(CanonicalJson.toCanonicalBytes(receipt).length); evaluations.put(key, receipt); return value;
        }
        String key(String path, Environment env) { return digest(Map.of("plan", plan.digest(), "path", path, "items", env.itemKeys())); }
        void decision(String path, Environment env, String kind, Object value) {
            var fact = JsonContractSupport.canonicalTree(JsonContractSupport.strictMapper().valueToTree(Map.of("key", key(path, env), "kind", kind, "value", value)));
            charge(CanonicalJson.toCanonicalBytes(fact).length); decisions.add(fact);
        }
        void charge(long bytes) {
            if ((byteCount = Math.addExact(byteCount, bytes)) > plan.limits().maximumPersistedBytes())
                throw new IllegalArgumentException("FLOW_PURE_OUTPUT_BUDGET");
            reserve(0, bytes, 0);
        }
        void reserve(long nodes, long bytes, long evaluations) {
            if (saved == null) budget.reserve(selection, new FileParseFlowRuntimeRecords.Budget(nodes, bytes, evaluations));
        }
        JsonNode evidence() {
            var result = JsonContractSupport.canonicalTree(JsonContractSupport.strictMapper().valueToTree(
                    Map.of("purpose", "PURE_REPLAY", "tools", plan.tools(), "evaluations", evaluations, "decisions", decisions, "invocations", invocations)));
            if (saved != null) require(result.equals(saved));
            return result;
        }
    }
    private static Result merge(Result prior, Result next) {
        if (prior == null) return next;
        var selected = priority(next.failure()) > priority(prior.failure()) ? next.failure() : prior.failure();
        return new Result(null, selected, prior.summary().plus(next.summary()));
    }
    private static int priority(FileParseToolResult.Failure failure) {
        return failure == null ? 0 : switch (failure.kind()) { case CONTENT -> 1; case TEMPORARY -> 2; case HARD -> 3; case UNKNOWN -> 4; };
    }
    private static String digest(Object value) { return CanonicalJson.sha256Hex(value instanceof JsonNode node ? node : JsonContractSupport.strictMapper().valueToTree(value)); }
    private static void require(boolean valid) { if (!valid) throw new IllegalArgumentException("FLOW_PURE_PROOF_INVALID"); }
}
