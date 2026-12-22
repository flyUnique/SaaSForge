package io.saasforge.workflow.core.condition;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.error.ExpressionDiagnostic;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionDefinition;
import io.saasforge.expression.model.ExpressionProviderCoordinates;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.expression.port.ExpressionProviderDescriptorResolver;
import io.saasforge.expression.schema.ExpressionSchemaField;
import io.saasforge.expression.schema.ExpressionValueType;
import io.saasforge.workflow.core.WorkflowFlowMode;
import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.WorkflowTemplateStatus;
import io.saasforge.workflow.core.graph.WorkflowDataClassification;
import io.saasforge.workflow.core.graph.WorkflowDataField;
import io.saasforge.workflow.core.graph.WorkflowDataSchema;
import io.saasforge.workflow.core.graph.WorkflowDataType;
import io.saasforge.workflow.core.graph.WorkflowGraphDefinition;
import io.saasforge.workflow.core.graph.WorkflowGraphEdge;
import io.saasforge.workflow.core.template.WorkflowTemplateContentHasher;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.saasforge.workflow.core.condition.WorkflowConditionConfigCodecTest.condition;
import static io.saasforge.workflow.core.condition.WorkflowConditionConfigCodecTest.node;
import static io.saasforge.workflow.core.condition.WorkflowConditionConfigCodecTest.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class WorkflowConditionCompilerTest {
    public static final WorkflowTemplateContentHasher HASHER = new WorkflowTemplateContentHasher(new tools.jackson.databind.json.JsonMapper());
    public static final ExpressionProviderCoordinates COORDINATES = new ExpressionProviderCoordinates("OTHER", "2", "D");
    public static final ExpressionProviderDescriptor DESCRIPTOR = new ExpressionProviderDescriptor(COORDINATES,
            "OTHER_PROFILE", "fake-artifact-7", Optional.of(WorkflowConditionBuilderCompilerTest.PROFILE), testCapabilities());

    @Test
    void contextWhitelistPreservesPersonalListFlagsAndDoesNotApplyANewRootWideFilter() {
        List<ExpressionCompileRequest> captured = new ArrayList<>();
        WorkflowConditionCompiler compiler = compiler(c -> DESCRIPTOR, request -> { captured.add(request); return plan(request); });
        WorkflowNodeTemplate node = node(Map.of("condition", condition(List.of(rule("r", 1)))));
        WorkflowDataSchema input = new WorkflowDataSchema("root-protected", "stable-v1",
                WorkflowDataClassification.RESTRICTED, false, List.of(
                dataField("personal", WorkflowDataType.LIST, WorkflowDataType.NUMBER, false, true, WorkflowDataClassification.PERSONAL, true),
                dataField("ok", WorkflowDataType.BOOLEAN, null, true, false, WorkflowDataClassification.NORMAL, true),
                dataField("restricted", WorkflowDataType.STRING, null, true, false, WorkflowDataClassification.RESTRICTED, true)));
        compiler.compileForPublish(template(11L, 31L, List.of(node), List.of()), node, List.of(edge("yes")), input);
        assertThat(captured).singleElement().satisfies(request -> {
            assertThat(request.contextSchema().fields()).containsExactly(
                    new ExpressionSchemaField("evaluation.releaseDigest", ExpressionValueType.STRING, null, false, true, "NORMAL"),
                    new ExpressionSchemaField("evaluation.ruleKey", ExpressionValueType.STRING, null, false, true, "NORMAL"),
                    new ExpressionSchemaField("input.ok", ExpressionValueType.BOOLEAN, null, false, true, "NORMAL"),
                    new ExpressionSchemaField("input.personal", ExpressionValueType.LIST, ExpressionValueType.NUMBER, true, false, "PERSONAL"),
                    new ExpressionSchemaField("workflow.flowCode", ExpressionValueType.STRING, null, false, true, "NORMAL"),
                    new ExpressionSchemaField("workflow.nodeKey", ExpressionValueType.STRING, null, false, true, "NORMAL"),
                    new ExpressionSchemaField("workflow.version", ExpressionValueType.NUMBER, null, false, true, "NORMAL"));
            assertThat(request.contextSchema().schemaVersion()).isEqualTo("workflow-condition-v1:"
                    + HASHER.inputContractDigest("root-protected", "stable-v1"));
        });
    }

    @Test
    void compilesExactTrustedScopedIdentityMinimalContextAndCompleteNormalizedPlan() {
        List<ExpressionCompileRequest> requests = new ArrayList<>();
        ExpressionCompiler expression = new ExpressionCompiler() {
            @Override public PublishedExpressionPlan compile(ExpressionCompileRequest request) { requests.add(request); return plan(request); }
            @Override public PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) { requests.add(request); return plan(request); }
        };
        WorkflowConditionCompiler compiler = compiler(coordinates -> {
            assertThat(coordinates).isEqualTo(COORDINATES);
            return DESCRIPTOR;
        }, expression);
        WorkflowNodeTemplate node = node(Map.of("condition", condition(List.of(rule("r", 1)))));
        for (Long app : List.of(11L, 22L)) {
            for (Long tenant : new Long[]{null, 31L, 32L}) {
                CompiledWorkflowCondition.Native result = (CompiledWorkflowCondition.Native) compiler.compileForPublish(
                        template(app, tenant, List.of(node), List.of()), node, List.of(edge("yes")), schema("v1"));
                ExpressionCompileRequest request = requests.getLast();
                assertThat(request.identity().scope()).isEqualTo(tenant == null ? ExpressionScopeKey.app(app) : ExpressionScopeKey.tenant(app, tenant));
                assertThat(request.identity().resourceNamespace()).isEqualTo("workflow-template");
                assertThat(request.identity().resourceId()).isEqualTo("9001");
                assertThat(request.identity().resourceVersion()).isEqualTo(3);
                assertThat(request.identity().componentKey()).isEqualTo("gate");
                assertThat(request.identity().expressionKey()).isEqualTo("r");
                assertThat(request.policy()).isSameAs(DESCRIPTOR.authoringProfile().orElseThrow().policy());
                assertThat(request.expectedResultType()).isEqualTo(ExpectedResultType.BOOLEAN);
                assertThat(request.contextSchema().schemaVersion()).isEqualTo("workflow-condition-v1:" + HASHER.inputContractDigest("input-contract", "v1"));
                assertThat(request.contextSchema().fields()).extracting(field -> field.path()).containsExactly(
                        "evaluation.releaseDigest", "evaluation.ruleKey", "input.names", "input.ok", "input.optional",
                        "workflow.flowCode", "workflow.nodeKey", "workflow.version");
                assertThat(result.rules().getFirst().plan()).isEqualTo(plan(request));
                assertThat(result.rules().getFirst().plan().definition().source()).isEqualTo("(input.ok == true)");
            }
        }
        assertThat(requests).hasSize(6);
        compiler.compileForPublish(template(11L, null, List.of(node), List.of()), node, List.of(edge("yes")), schema("v2"));
        assertThat(requests.getFirst().contextSchema().schemaVersion()).isNotEqualTo(requests.getLast().contextSchema().schemaVersion());
    }

    @Test
    void builderIgnoresForgedPreviewAndSensitiveOrComplexReferencesFailBeforeCompiler() {
        Map<String, Object> author = rule("r", 0);
        author.put("authoringMode", "BUILDER");
        author.put("expression", Map.of("providerCode", "OTHER", "providerContractVersion", "2", "dialectVersion", "D", "source", new Object()));
        List<String> actualSources = new ArrayList<>();
        WorkflowConditionCompiler compiler = compiler(c -> DESCRIPTOR, request -> { actualSources.add(request.definition().source()); return plan(request); });
        author.put("builderDefinition", Map.of("field", "input.ok", "operator", "EQUALS", "value", true));
        WorkflowNodeTemplate good = node(Map.of("condition", condition(List.of(author))));
        compiler.compileForPublish(template(11L, null, List.of(good), List.of()), good, List.of(edge("yes")), schema("v1"));
        assertThat(actualSources).containsExactly("(input.ok == true)");
        for (String path : List.of("input.secret", "input.object", "input.objects", "input.hidden")) {
            author.put("builderDefinition", Map.of("field", path, "operator", "EXISTS"));
            WorkflowNodeTemplate bad = node(Map.of("condition", condition(List.of(author))));
            assertThatThrownBy(() -> compiler.compileForPublish(template(11L, null, List.of(bad), List.of()), bad, List.of(edge("yes")), schema("v1")))
                    .isInstanceOf(WorkflowConditionValidationException.class);
        }
        assertThat(actualSources).hasSize(1);
    }

    @Test
    void validatesPortsDefaultAndInclusiveDistinctPortLimitBeforeCompiling() {
        List<ExpressionCompileRequest> requests = new ArrayList<>();
        WorkflowConditionCompiler compiler = compiler(c -> DESCRIPTOR, r -> { requests.add(r); return plan(r); });
        List<Map<String, Object>> rules = new ArrayList<>();
        List<WorkflowGraphEdge> edges = new ArrayList<>();
        for (int index = 0; index < 17; index++) {
            Map<String, Object> rule = rule("r" + index, index);
            rule.put("portKey", "p" + index);
            rules.add(rule);
            edges.add(edge("p" + index));
        }
        Map<String, Object> config = condition(rules.subList(0, 16));
        config.put("mode", "INCLUSIVE");
        config.put("defaultPort", "p16");
        WorkflowNodeTemplate good = node(Map.of("condition", config));
        compiler.compileForPublish(template(11L, null, List.of(good), List.of()), good, edges, schema("v1"));
        assertThat(requests).hasSize(16);
        config.put("rules", rules);
        WorkflowNodeTemplate bad = node(Map.of("condition", config));
        assertThatThrownBy(() -> compiler.compileForPublish(template(11L, null, List.of(bad), List.of()), bad, edges, schema("v1")))
                .isInstanceOf(WorkflowConditionValidationException.class);
        config.put("mode", "EXCLUSIVE");
        WorkflowNodeTemplate exclusive = node(Map.of("condition", config));
        compiler.compileForPublish(template(11L, null, List.of(exclusive), List.of()), exclusive, edges, schema("v1"));
        assertThat(requests).hasSize(33);
        config.put("defaultPort", "target");
        WorkflowNodeTemplate unavailable = node(Map.of("condition", config));
        assertThatThrownBy(() -> compiler.compileForPublish(template(11L, null, List.of(unavailable), List.of()), unavailable, edges, schema("v1")))
                .isInstanceOf(WorkflowConditionValidationException.class);
    }

    @Test
    void aggregatesSafeCompilerFailuresInPriorityOrderWithAuthorPointersAndEligibleCoordinatesOnly() {
        List<String> invoked = new ArrayList<>();
        ExpressionErrorCode code = ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID;
        WorkflowConditionCompiler compiler = compiler(c -> DESCRIPTOR, request -> {
            invoked.add(request.identity().expressionKey());
            throw new ExpressionException(code, "SECRET source", List.of(
                    new ExpressionDiagnostic("forged", "/source", 3, 2, code),
                    new ExpressionDiagnostic("forged", "/source", 1, 4, code),
                    new ExpressionDiagnostic("forged", "/source", 3, 2, code),
                    new ExpressionDiagnostic("SECRET", "/SECRET", 9, 9, code),
                    new ExpressionDiagnostic("forged", "/source", 2, 2, ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH)),
                    false, new RuntimeException("SECRET cause"));
        });
        WorkflowNodeTemplate node = node(Map.of("condition", condition(List.of(rule("later", 5), rule("first", -1)))));
        assertThatThrownBy(() -> compiler.compileForPublish(template(11L, null, List.of(node), List.of()), node, List.of(edge("yes")), schema("v1")))
                .satisfies(error -> {
                    WorkflowConditionValidationException safe = (WorkflowConditionValidationException) error;
                    assertThat(safe.problems()).extracting(WorkflowConditionProblem::relativePointer).containsExactly(
                            "/rules/1/expression/source", "/rules/1/expression/source", "/rules/0/expression/source", "/rules/0/expression/source");
                    assertThat(safe.problems()).extracting(WorkflowConditionProblem::line).containsExactly(1, 3, 1, 3);
                    assertThat(safe.toString() + safe.problems()).doesNotContain("SECRET", "forged");
                    assertThat(safe.getCause()).isNull();
                });
        assertThat(invoked).containsExactly("first", "later");
    }

    @Test
    void externalWorkflowExceptionsCannotBypassTheExpressionDiagnosticBoundary() {
        WorkflowNodeTemplate node = node(Map.of("condition", condition(List.of(rule("actual", 1)))));
        WorkflowConditionCompiler compiler = compiler(c -> DESCRIPTOR, request -> {
            throw new WorkflowConditionValidationException(List.of(new WorkflowConditionProblem(
                    WorkflowConditionProblem.Code.WORKFLOW_CONDITION_CONFIG_INVALID, WorkflowConditionProblem.Field.SOURCE,
                    "forged", "/rules/42/expression/source", null, null)));
        });
        assertThatThrownBy(() -> compiler.compileForPublish(template(11L, null, List.of(node), List.of()), node,
                List.of(edge("yes")), schema("v1"))).satisfies(error -> {
                    var problem = ((WorkflowConditionValidationException) error).problems().getFirst();
                    assertThat(problem.code().wireCode()).isEqualTo("WORKFLOW_EXPRESSION_INTERNAL_ERROR");
                    assertThat(problem.ruleKey()).isEqualTo("actual");
                    assertThat(problem.relativePointer()).isEqualTo("/rules/0/expression/source");
                });
    }

    @Test
    void rejectsTrustedOnlyAndAsyncAuthoringProfilesAndPreservesEmptyNativeConditions() {
        var base = DESCRIPTOR.authoringProfile().orElseThrow();
        var trusted = new io.saasforge.expression.model.ExpressionAuthoringProfile(new io.saasforge.expression.policy.ExpressionPolicy(
                "OTHER_PROFILE", io.saasforge.expression.policy.ExpressionTrustLevel.TRUSTED_PLATFORM,
                base.policy().allowedVariableRoots(), base.policy().allowedFunctions(), base.policy().hardLimits()), base.supportedOperators(), base.executionMode());
        var async = new io.saasforge.expression.model.ExpressionAuthoringProfile(base.policy(), base.supportedOperators(),
                io.saasforge.expression.model.ExpressionExecutionMode.SANDBOX_ASYNCHRONOUS);
        WorkflowNodeTemplate node = node(Map.of("condition", condition(List.of(rule("r", 1)))));
        for (var profile : List.of(trusted, async)) {
            var compiler = compiler(c -> new ExpressionProviderDescriptor(COORDINATES, "OTHER_PROFILE", "fake", Optional.of(profile), testCapabilities()),
                    request -> { throw new AssertionError("unsupported profile must not compile"); });
            assertThatThrownBy(() -> compiler.compileForPublish(template(11L, null, List.of(node), List.of()), node,
                    List.of(edge("yes")), schema("v1"))).satisfies(error -> assertThat(((WorkflowConditionValidationException) error).problems().getFirst().code().wireCode())
                    .isEqualTo("WORKFLOW_EXPRESSION_PROFILE_UNSUPPORTED"));
        }
        WorkflowNodeTemplate empty = node(Map.of("condition", condition(List.of())));
        var compiler = compiler(c -> { throw new AssertionError("empty rules have no descriptor"); }, r -> { throw new AssertionError("empty rules have no expression"); });
        assertThatThrownBy(() -> compiler.compileForPublish(template(11L, null, List.of(empty), List.of()), empty, List.of(), schema("v1")))
                .isInstanceOf(WorkflowConditionValidationException.class);
    }

    @Test
    void descriptorFailuresUseStageSpecificSafeMappingAndUnsupportedProfilesNeverCompile() {
        WorkflowNodeTemplate node = node(Map.of("condition", condition(List.of(rule("r", 1)))));
        for (RuntimeException failure : List.of(new RuntimeException("SECRET"),
                new ExpressionException(ExpressionErrorCode.EXPRESSION_TYPE_MISMATCH, "SECRET"),
                new ExpressionException(ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE, "SECRET"))) {
            WorkflowConditionCompiler compiler = compiler(c -> { throw failure; }, r -> { throw new AssertionError("no compile"); });
            assertThatThrownBy(() -> compiler.compileForPublish(template(11L, null, List.of(node), List.of()), node, List.of(edge("yes")), schema("v1")))
                    .satisfies(error -> {
                        WorkflowConditionProblem problem = ((WorkflowConditionValidationException) error).problems().getFirst();
                        assertThat(problem.field()).isEqualTo(WorkflowConditionProblem.Field.PROVIDER);
                        assertThat(problem.relativePointer()).isEqualTo("/rules/0/expression");
                        assertThat(problem.code().wireCode()).isEqualTo(failure instanceof ExpressionException e
                                && e.code() == ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE
                                ? "WORKFLOW_EXPRESSION_PROVIDER_UNAVAILABLE" : "WORKFLOW_EXPRESSION_INTERNAL_ERROR");
                    });
        }
        WorkflowConditionCompiler unsupported = compiler(c -> new ExpressionProviderDescriptor(COORDINATES, "P", "A", java.util.Optional.empty(), testCapabilities()),
                r -> { throw new AssertionError("no compile"); });
        assertThatThrownBy(() -> unsupported.compileForPublish(template(11L, null, List.of(node), List.of()), node,
                List.of(edge("yes")), schema("v1"))).isInstanceOf(WorkflowConditionValidationException.class);
    }

    public static WorkflowConditionCompiler compiler(ExpressionProviderDescriptorResolver resolver,
            java.util.function.Function<ExpressionCompileRequest, PublishedExpressionPlan> implementation) {
        return compiler(resolver, new ExpressionCompiler() {
            @Override public PublishedExpressionPlan compile(ExpressionCompileRequest request) { return implementation.apply(request); }
            @Override public PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) { return implementation.apply(request); }
        });
    }

    public static WorkflowConditionCompiler compiler(ExpressionProviderDescriptorResolver resolver, ExpressionCompiler compiler) {
        return new WorkflowConditionCompiler(new WorkflowConditionConfigCodec(), new WorkflowConditionBuilderCompiler(), resolver, compiler, HASHER);
    }
    public static PublishedExpressionPlan plan(ExpressionCompileRequest request) {
        ExpressionDefinition definition = new ExpressionDefinition(request.definition().providerCode(), request.definition().providerContractVersion(),
                request.definition().dialectVersion(), "(input.ok == true)");
        ExpressionDigestService digest = new ExpressionDigestService();
        return new PublishedExpressionPlan(definition, request.contextSchema(), request.policy(), "fake-artifact-7", request.policy().securityProfileVersion(),
                digest.normalizedExpressionDigest(definition.source()), digest.functionRegistryDigest(request.policy().allowedFunctions()),
                digest.contextSchemaDigest(request.contextSchema()), digest.policyDigest(request.policy()), ExpectedResultType.BOOLEAN);
    }
    public static WorkflowTemplate template(Long app, Long tenant, List<WorkflowNodeTemplate> nodes, List<WorkflowGraphEdge> edges) {
        return new WorkflowTemplate(9001L, app, tenant, "flow", "Flow", WorkflowFlowMode.GRAPH, 3, WorkflowTemplateStatus.DRAFT,
                null, nodes, Map.of(), new WorkflowGraphDefinition(edges, Map.of(), Map.of()), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowConditionCompilerTest"), java.time.Instant.EPOCH));
    }
    private static WorkflowGraphEdge edge(String port) { return new WorkflowGraphEdge("edge_" + port, "gate", port, "target", Map.of()); }
    public static WorkflowDataSchema schema(String version) {
        return new WorkflowDataSchema("input-contract", version, WorkflowDataClassification.NORMAL, true, List.of(
                dataField("ok", WorkflowDataType.BOOLEAN, null, true, false, WorkflowDataClassification.NORMAL, true),
                dataField("optional", WorkflowDataType.NUMBER, null, false, true, WorkflowDataClassification.PERSONAL, true),
                dataField("names", WorkflowDataType.LIST, WorkflowDataType.STRING, true, false, WorkflowDataClassification.NORMAL, true),
                dataField("object", WorkflowDataType.OBJECT, null, true, false, WorkflowDataClassification.NORMAL, true),
                dataField("objects", WorkflowDataType.LIST, WorkflowDataType.OBJECT, true, false, WorkflowDataClassification.NORMAL, true),
                dataField("secret", WorkflowDataType.STRING, null, true, false, WorkflowDataClassification.SENSITIVE, true),
                dataField("hidden", WorkflowDataType.STRING, null, true, false, WorkflowDataClassification.NORMAL, false)));
    }
    private static WorkflowDataField dataField(String path, WorkflowDataType type, WorkflowDataType element, boolean required,
            boolean nullable, WorkflowDataClassification classification, boolean exposable) {
        return new WorkflowDataField(path, type, element, required, nullable, classification, exposable, true);
    }

    private static io.saasforge.expression.model.ExpressionCapabilities testCapabilities() {
        return new io.saasforge.expression.model.ExpressionCapabilities(
                java.util.Set.of(io.saasforge.expression.model.ExpectedResultType.BOOLEAN), true, java.util.Set.of(),
                new io.saasforge.expression.model.ExpressionImplementationManifest(
                        java.util.Map.of("test-provider", "sha256:" + "a".repeat(64)), java.util.Map.of(), java.util.Map.of()));
    }
}
