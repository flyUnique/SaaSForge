package io.saasforge.workflow.core.condition;

import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionAuthoringProfile;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionExecutionMode;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.policy.ExpressionTrustLevel;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.expression.schema.ExpressionContextSchema;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.graph.WorkflowDataSchema;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Code;
import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Field;

public final class WorkflowConditionCompiler {
    private final WorkflowConditionConfigCodec codec;
    private final WorkflowConditionBuilderCompiler builder;
    private final ExpressionProviderDescriptorResolver descriptors;
    private final ExpressionCompiler expressions;
    private final WorkflowConditionContextSchemaFactory contextSchemas;
    private final WorkflowConditionDiagnosticMapper diagnostics = new WorkflowConditionDiagnosticMapper();

    public WorkflowConditionCompiler(WorkflowConditionConfigCodec codec, WorkflowConditionBuilderCompiler builder,
            ExpressionProviderDescriptorResolver descriptors, ExpressionCompiler expressions, WorkflowTemplateContentHasher hasher) {
        this.codec = Objects.requireNonNull(codec, "codec");
        this.builder = Objects.requireNonNull(builder, "builder");
        this.descriptors = Objects.requireNonNull(descriptors, "descriptors");
        this.expressions = Objects.requireNonNull(expressions, "expressions");
        this.contextSchemas = new WorkflowConditionContextSchemaFactory(Objects.requireNonNull(hasher, "hasher"));
    }

    public CompiledWorkflowCondition compileForPublish(WorkflowTemplate persistedTemplate, WorkflowNodeTemplate node,
            List<WorkflowGraphEdge> outgoingEdges, WorkflowDataSchema trustedInputSchema) {
        requirePersistedIdentity(persistedTemplate);
        return compile(persistedTemplate, node, outgoingEdges, trustedInputSchema, WorkflowExpressionCompileMode.PUBLISH, null);
    }

    public CompiledWorkflowCondition compile(WorkflowTemplate template, WorkflowNodeTemplate node,
            List<WorkflowGraphEdge> outgoingEdges, WorkflowDataSchema trustedInputSchema, WorkflowExpressionCompileMode mode, String authoringDigest) {
        Objects.requireNonNull(mode, "mode");
        if (mode == WorkflowExpressionCompileMode.PUBLISH) { requirePersistedIdentity(template); }
        else { requireValidationDigest(authoringDigest); }
        var inspection = codec.inspectNative(node);
        WorkflowConditionDefinition definition = inspection.definition();
        if (definition == null) {
            if (!inspection.problems().isEmpty()) { throw new WorkflowConditionValidationException(inspection.problems()); }
            throw new WorkflowConditionValidationException(List.of(new WorkflowConditionProblem(
                    Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.CONDITION, null, "", null, null)));
        }
        List<WorkflowConditionProblem> problems = new ArrayList<>(inspection.problems());
        List<WorkflowConditionProblem> portProblems = validatePorts(node, definition, outgoingEdges);
        problems.addAll(portProblems);
        if (portProblems.stream().anyMatch(problem -> problem.code() == Code.WORKFLOW_CONDITION_PORT_LIMIT_EXCEEDED)) {
            throw new WorkflowConditionValidationException(problems);
        }
        ExpressionContextSchema schema = contextSchemas.create(Objects.requireNonNull(trustedInputSchema, "trustedInputSchema"));
        ExpressionScopeKey scope = template.tenantId() == null ? ExpressionScopeKey.app(template.appId())
                : ExpressionScopeKey.tenant(template.appId(), template.tenantId());
        List<CompiledWorkflowConditionRule> rules = new ArrayList<>();
        for (WorkflowConditionRule rule : definition.rules()) {
            if (portProblems.stream().anyMatch(problem -> rule.ruleKey().equals(problem.ruleKey()))) { continue; }
            ExpressionProviderCoordinates coordinates = new ExpressionProviderCoordinates(rule.providerCode(), rule.providerContractVersion(), rule.dialectVersion());
            ExpressionProviderDescriptor descriptor;
            try {
                descriptor = Objects.requireNonNull(descriptors.requireDescriptor(coordinates));
            } catch (RuntimeException failure) {
                problems.add(diagnostics.descriptorFailure(failure, rule));
                continue;
            }
            ExpressionAuthoringProfile profile = descriptor.authoringProfile().orElse(null);
            if (!descriptor.coordinates().equals(coordinates) || profile == null
                    || profile.policy().trustLevel() != ExpressionTrustLevel.UNTRUSTED_AUTHOR
                    || profile.executionMode() != ExpressionExecutionMode.IN_PROCESS_SYNCHRONOUS) {
                problems.add(new WorkflowConditionProblem(Code.WORKFLOW_EXPRESSION_PROFILE_UNSUPPORTED, Field.PROVIDER,
                        rule.ruleKey(), "/rules/" + rule.authorIndex() + "/expression", null, null));
                continue;
            }
            String source;
            try {
                source = rule.authoringMode() == WorkflowConditionAuthoringMode.BUILDER
                        ? builder.compileBuilder(rule.builderDefinition(), schema, profile, rule.ruleKey(), "/rules/" + rule.authorIndex() + "/builderDefinition")
                        : rule.source();
            } catch (WorkflowConditionValidationException failure) {
                problems.addAll(failure.problems());
                continue;
            }
            try {
                ExpressionPlanIdentity identity = new ExpressionPlanIdentity(scope, "workflow-template",
                        mode == WorkflowExpressionCompileMode.PUBLISH ? template.id().toString() : "validation:" + authoringDigest,
                        mode == WorkflowExpressionCompileMode.PUBLISH ? template.version() : 1, node.nodeKey(), rule.ruleKey());
                PublishedExpressionPlan plan = mode.compile(expressions, new ExpressionCompileRequest(identity,
                        new ExpressionDefinition(rule.providerCode(), rule.providerContractVersion(), rule.dialectVersion(), source),
                        schema, profile.policy(), ExpectedResultType.BOOLEAN));
                rules.add(new CompiledWorkflowConditionRule(rule.ruleKey(), rule.portKey(), rule.priority(), plan));
            } catch (RuntimeException failure) {
                problems.addAll(diagnostics.compilationFailure(failure, rule));
            }
        }
        if (!problems.isEmpty()) { throw new WorkflowConditionValidationException(problems); }
        return new CompiledWorkflowCondition.Native(definition.mode(), definition.defaultPort(), rules);
    }

    public static void requirePersistedIdentity(WorkflowTemplate template) {
        Objects.requireNonNull(template, "template");
        if (template.id() == null || template.id() <= 0 || template.appId() == null || template.appId() <= 0
                || template.tenantId() != null && template.tenantId() <= 0 || template.version() <= 0) {
            throw new IllegalArgumentException("Published workflow requires a persisted identity");
        }
    }

    public static void requireValidationDigest(String authoringDigest) {
        if (authoringDigest == null || !authoringDigest.matches("sha256:[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Validation requires an authoring digest");
        }
    }

    private List<WorkflowConditionProblem> validatePorts(WorkflowNodeTemplate node, WorkflowConditionDefinition definition, List<WorkflowGraphEdge> edges) {
        Set<String> ports = edges.stream().filter(edge -> edge.sourceNodeKey().equals(node.nodeKey()))
                .map(WorkflowGraphEdge::sourcePort).collect(Collectors.toSet());
        List<WorkflowConditionProblem> problems = new ArrayList<>();
        if (definition.rules().isEmpty()
                || node.nodeType() == io.saasforge.workflow.core.graph.WorkflowNodeType.LOOP
                && (definition.mode() != WorkflowConditionMode.EXCLUSIVE || !Set.of("body", "done").contains(definition.defaultPort())
                || definition.rules().stream().anyMatch(rule -> !Set.of("body", "done").contains(rule.portKey())))) {
            problems.add(new WorkflowConditionProblem(Code.WORKFLOW_CONDITION_CONFIG_INVALID, Field.CONDITION, null, "", null, null));
        }
        if (definition.defaultPort() != null && !ports.contains(definition.defaultPort())) {
            problems.add(new WorkflowConditionProblem(Code.WORKFLOW_CONDITION_PORT_INVALID, Field.DEFAULT_PORT, null, "/defaultPort", null, null));
        }
        definition.rules().stream().sorted(Comparator.comparingInt(WorkflowConditionRule::authorIndex)).forEach(rule -> {
            if (!ports.contains(rule.portKey())) {
                problems.add(new WorkflowConditionProblem(Code.WORKFLOW_CONDITION_PORT_INVALID, Field.PORT_KEY, rule.ruleKey(),
                        "/rules/" + rule.authorIndex() + "/portKey", null, null));
            }
        });
        if (definition.mode() == WorkflowConditionMode.INCLUSIVE
                && definition.rules().stream().map(WorkflowConditionRule::portKey).distinct().count() > 16) {
            problems.add(new WorkflowConditionProblem(Code.WORKFLOW_CONDITION_PORT_LIMIT_EXCEEDED, Field.RULES, null, "/rules", null, null));
        }
        return List.copyOf(problems);
    }
}
