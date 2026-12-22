package io.saasforge.workflow.core.graph;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.workflow.core.WorkflowFlowMode;

import io.saasforge.expression.error.ExpressionDiagnostic;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.port.ExpressionCompiler;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationException;
import io.saasforge.workflow.core.template.WorkflowTemplateValidationResult;
import io.saasforge.workflow.core.template.WorkflowValidationFixtures.RecordingExpressions;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.SCHEMA;
import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.condition;
import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.graph;
import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.nativeGraph;
import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.node;
import static io.saasforge.workflow.core.template.WorkflowValidationFixtures.rule;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowGraphDraftValidationTest {
    @Test
    void realExpressionCompilerDoesNotTouchExecutableCacheOrEmitCacheMetricsDuringRepeatedDraftValidation() throws Exception {
        var provider = org.mockito.Mockito.mock(io.saasforge.expression.port.ExpressionEngineProvider.class);
        org.mockito.Mockito.when(provider.descriptor()).thenReturn(WorkflowConditionCompilerTest.DESCRIPTOR);
        org.mockito.Mockito.when(provider.compile(org.mockito.ArgumentMatchers.any())).thenAnswer(invocation -> {
            ExpressionCompileRequest request = invocation.getArgument(0);
            var plan = WorkflowConditionCompilerTest.plan(request);
            var executable = new io.saasforge.expression.model.CompiledExpression() {
                public io.saasforge.expression.model.ExpressionProviderCoordinates coordinates() { return WorkflowConditionCompilerTest.COORDINATES; }
                public String normalizedExpressionDigest() { return plan.normalizedExpressionDigest(); }
                public int estimatedWeightBytes() { return 16; }
            };
            return new io.saasforge.expression.model.ExpressionCompilation(plan, executable, List.of());
        });
        var cache = org.mockito.Mockito.mock(io.saasforge.expression.port.ExpressionPlanCache.class);
        var metrics = org.mockito.Mockito.mock(io.saasforge.expression.port.ExpressionMetrics.class);
        try (var executor = io.saasforge.expression.runtime.BoundedExpressionExecutor.compile(
                io.saasforge.expression.runtime.ExpressionExecutionLimits.compileDefaults())) {
            var expressions = new io.saasforge.expression.application.DefaultExpressionCompiler(
                    io.saasforge.expression.registry.ExpressionEngineRegistry.from(List.of(provider)), cache, executor, metrics);
            var compiler = compiler(expressions, contracts(new ArrayList<>()));
            var snapshot = nativeGraph(22L, 31L, null);
            for (int attempt = 0; attempt < 2; attempt++) { assertThat(validate(compiler, snapshot, digest(snapshot))).isEmpty(); }
            org.mockito.Mockito.verifyNoInteractions(cache);
            org.mockito.Mockito.verify(metrics, org.mockito.Mockito.never()).cacheRequest(org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
            org.mockito.Mockito.verify(metrics, org.mockito.Mockito.never()).cacheEviction(org.mockito.ArgumentMatchers.any(),
                    org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
            org.mockito.Mockito.verify(provider, org.mockito.Mockito.times(2)).compile(org.mockito.ArgumentMatchers.any());
        }
    }

    @Test
    void mapInsertionOrderCannotReorderDiagnosticsAndEdgePointersUseAuthorIndices() throws Exception {
        var raw = new LinkedHashMap<String, Object>();
        raw.put("z", Map.of("source", "$.notfound", "required", false));
        raw.put("a", Map.of("source", "$.alsoMissing", "required", false));
        var nodes = List.of(node("gate", 10, WorkflowNodeType.CONDITION, condition(List.of(rule("r", 1)))));
        var initial = graph(22L, 31L, 9001L, nodes, raw);
        var edges = List.of(new WorkflowGraphEdge("z-edge", "gate", "yes", "end", raw),
                new WorkflowGraphEdge("a-edge", "start", "done", "gate", raw));
        var template = new WorkflowTemplate(initial.id(), initial.appId(), initial.tenantId(), initial.flowCode(), initial.flowName(), initial.flowMode(),
                initial.version(), initial.status(), initial.serviceScope(), initial.nodes(), initial.templateConfig(),
                new WorkflowGraphDefinition(edges, Map.of(), Map.of()), Map.of(), null, null, null, initial.audit());
        var compiler = compiler(new RecordingExpressions(), contracts(new ArrayList<>()));
        var first = validate(compiler, template, digest(template));
        assertThat(first).extracting(WorkflowTemplateValidationResult.Error::edgeKey).containsExactly("a-edge", "a-edge", "a-edge", "a-edge", "z-edge", "z-edge", "z-edge", "z-edge");
        assertThat(first).extracting(WorkflowTemplateValidationResult.Error::jsonPointer).containsExactly(
                "/graphDefinition/edges/1/inputMapping/a", "/graphDefinition/edges/1/inputMapping/a", "/graphDefinition/edges/1/inputMapping/z", "/graphDefinition/edges/1/inputMapping/z",
                "/graphDefinition/edges/0/inputMapping/a", "/graphDefinition/edges/0/inputMapping/a", "/graphDefinition/edges/0/inputMapping/z", "/graphDefinition/edges/0/inputMapping/z");
        var reversed = new LinkedHashMap<String, Object>();
        reversed.put("a", raw.get("a")); reversed.put("z", raw.get("z"));
        var secondEdges = edges.stream().map(edge -> new WorkflowGraphEdge(edge.edgeKey(), edge.sourceNodeKey(), edge.sourcePort(), edge.targetNodeKey(), reversed)).toList();
        var second = new WorkflowTemplate(template.id(), template.appId(), template.tenantId(), template.flowCode(), template.flowName(), template.flowMode(), template.version(),
                template.status(), template.serviceScope(), template.nodes(), template.templateConfig(), new WorkflowGraphDefinition(secondEdges, Map.of(), Map.of()), Map.of(), null, null, null, template.audit());
        assertThat(validate(compiler, second, digest(second))).isEqualTo(first);
        assertThatThrownBy(() -> compiler.compileForPublish(template)).isInstanceOf(WorkflowTemplateValidationException.class)
                .satisfies(failure -> assertThat(((WorkflowTemplateValidationException) failure).errors()).isEqualTo(first));
    }
    @Test
    void validationUsesOnlyNonCachingCompileWithExactScopeAndRealContractVersionAcrossTwoAppsAndTenants() throws Exception {
        var expressions = new RecordingExpressions();
        var requests = new ArrayList<WorkflowNodeDataContractRequest>();
        var compiler = compiler(expressions, contracts(requests));
        for (Long app : List.of(11L, 22L)) {
            for (Long tenant : new Long[]{null, 31L, 32L}) {
                var template = nativeGraph(app, tenant, null);
                var digest = WorkflowConditionCompilerTest.HASHER.authoringDigest(template);
                assertThat(validate(compiler, template, digest)).isEmpty();
                assertThat(validate(compiler, template, digest)).isEmpty();
                var actual = expressions.validation.getLast();
                assertThat(actual.identity().scope()).isEqualTo(tenant == null ? ExpressionScopeKey.app(app) : ExpressionScopeKey.tenant(app, tenant));
                assertThat(actual.identity().resourceNamespace()).isEqualTo("workflow-template");
                assertThat(actual.identity().resourceId()).isEqualTo("validation:" + digest);
                assertThat(actual.identity().resourceVersion()).isEqualTo(1);
                assertThat(actual.identity().componentKey()).isEqualTo("gate");
                assertThat(actual.identity().expressionKey()).isEqualTo("r");
                assertThat(requests.getLast().appId()).isEqualTo(app);
                assertThat(requests.getLast().tenantId()).isEqualTo(tenant);
                assertThat(requests.getLast().flowCode()).isEqualTo("actual-flow");
                assertThat(requests.getLast().templateVersion()).isEqualTo(7);
                assertThat(template.id()).isNull();
                assertThat(template.compiledPayload()).isEmpty();
                assertThat(WorkflowConditionCompilerTest.HASHER.authoringDigest(template)).isEqualTo(digest);
            }
        }
        assertThat(expressions.validation).hasSize(12);
        assertThat(expressions.ordinary).isEmpty();
        assertThat(requests).hasSize(12);
        compiler.compileForPublish(nativeGraph(22L, 31L, 9001L));
        assertThat(expressions.ordinary).hasSize(1);
        assertThat(expressions.ordinary.getFirst().identity().resourceVersion()).isEqualTo(7);
        assertThat(expressions.ordinary.getFirst().contextSchema()).isEqualTo(expressions.validation.getLast().contextSchema());
        assertThat(expressions.ordinary.getFirst().policy()).isSameAs(expressions.validation.getLast().policy());
    }

    @Test
    void aggregatesIndependentNodesRulesAndMappingsWithOriginalAuthorPointersAndSafeCoordinates() throws Exception {
        var expressions = new RecordingExpressions() {
            @Override public PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) {
                validation.add(request);
                var code = ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID;
                throw new ExpressionException(code, "SECRET source", List.of(new ExpressionDiagnostic("forged", "/source", 3, 2, code),
                        new ExpressionDiagnostic("forged", "/source", 1, 4, code), new ExpressionDiagnostic("forged", "/source", 1, 4, code),
                        new ExpressionDiagnostic("SECRET", "/SECRET", 8, 9, code)), false, new RuntimeException("SECRET cause"));
            }
        };
        var late = rule("late", 1);
        late.put("authoringMode", "BUILDER");
        late.put("builderDefinition", Map.of("field", "input.ok", "operator", "EXISTS"));
        var template = graph(22L, 31L, null, List.of(node("lateNode", 20, WorkflowNodeType.CONDITION, condition(List.of(late))),
                node("earlyNode", 10, WorkflowNodeType.CONDITION, condition(List.of(rule("second", 9), rule("first", -1))))),
                Map.of("ok", Map.of("source", "$.unknown", "required", false)));
        var errors = validate(compiler(expressions, contracts(new ArrayList<>())), template, digest(template));
        assertThat(errors).extracting(WorkflowTemplateValidationResult.Error::nodeKey).containsExactly("earlyNode", "earlyNode", "earlyNode", "earlyNode", "lateNode", "lateNode");
        assertThat(errors).extracting(WorkflowTemplateValidationResult.Error::ruleKey).containsExactly("first", "first", "second", "second", "late", null);
        assertThat(errors).extracting(WorkflowTemplateValidationResult.Error::jsonPointer).containsExactly(
                "/nodes/2/config/condition/rules/1/expression/source", "/nodes/2/config/condition/rules/1/expression/source",
                "/nodes/2/config/condition/rules/0/expression/source", "/nodes/2/config/condition/rules/0/expression/source",
                "/nodes/1/config/condition/rules/0/builderDefinition", "/graphDefinition/edges/0/inputMapping/ok");
        assertThat(errors).extracting(WorkflowTemplateValidationResult.Error::line).containsExactly(1, 3, 1, 3, null, null);
        assertThat(errors.getLast().edgeKey()).isEqualTo("edge0");
        assertThat(errors.getLast().code()).isEqualTo("WORKFLOW_INPUT_MAPPING_SOURCE_PATH_UNKNOWN");
        assertThat(errors.toString()).doesNotContain("SECRET", "forged", "$.unknown");
        assertThat(expressions.validation).extracting(request -> request.identity().expressionKey()).containsExactly("first", "second", "late");
    }

    @Test
    void malformedRuleSuppressesOnlyItselfWhileMalformedParentDoesNotSuppressOtherNodesOrMappings() throws Exception {
        var brokenRule = rule(" broken ", 2);
        var badParent = Map.<String, Object>of("condition", Map.of("schemaVersion", 1, "mode", "SECRET", "rules", List.of(rule("blockedRule", 1))));
        var expressions = new RecordingExpressions() {
            @Override public PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) {
                validation.add(request); throw new RuntimeException("SECRET");
            }
        };
        var template = graph(22L, 31L, null, List.of(node("bad", 10, WorkflowNodeType.CONDITION, badParent),
                node("goodParent", 20, WorkflowNodeType.CONDITION, condition(List.of(brokenRule, rule("independent", 3))))),
                Map.of("SECRET invalid path", Map.of("source", "$.ok", "required", false)));
        var errors = validate(compiler(expressions, contracts(new ArrayList<>())), template, digest(template));
        assertThat(errors).extracting(WorkflowTemplateValidationResult.Error::code).containsExactly("WORKFLOW_CONDITION_CONFIG_INVALID",
                "WORKFLOW_CONDITION_CONFIG_INVALID", "WORKFLOW_EXPRESSION_INTERNAL_ERROR", "WORKFLOW_INPUT_MAPPING_PATH_INVALID");
        assertThat(errors.get(1).ruleKey()).isNull();
        assertThat(errors.getLast().jsonPointer()).isEqualTo("/graphDefinition/edges/0/inputMapping");
        assertThat(errors.toString()).doesNotContain("SECRET", "broken", "blockedRule");
        assertThat(expressions.validation).extracting(request -> request.identity().expressionKey()).containsExactly("independent");
    }

    @Test
    void topologyShortCircuitsCapabilitiesAndRejectsLegacyControlsAndMalformedMappings() throws Exception {
        var expressions = new RecordingExpressions() {
            @Override public PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) { throw new AssertionError("no compile"); }
        };
        var contracts = new WorkflowNodeDataContractResolver(List.of(request -> { throw new AssertionError("no data"); }));
        var compiler = new WorkflowGraphReleaseCompiler(new WorkflowGraphCompiler(), new WorkflowConditionConfigCodec(),
                WorkflowConditionCompilerTest.compiler(c -> { throw new AssertionError("no descriptor"); }, expressions),
                new WorkflowEdgeInputMappingCompiler(contracts), contracts, WorkflowConditionCompilerTest.HASHER);
        var invalid = new WorkflowTemplate(null, 22L, null, "flow", "Flow", io.saasforge.workflow.core.WorkflowFlowMode.GRAPH, 7, io.saasforge.workflow.core.WorkflowTemplateStatus.DRAFT, null, List.of(), Map.of(), WorkflowGraphDefinition.empty(), Map.of(), null, null, null, io.saasforge.workflow.core.template.WorkflowTemplateAudit.created(MetadataMaintenanceActor.system("fixture:WorkflowGraphDraftValidationTest"), java.time.Instant.EPOCH));
        var errors = validate(compiler, invalid, digest(invalid));
        assertThat(errors).hasSize(1);
        assertThat(errors.getFirst().message()).isEqualTo("GRAPH workflow template must contain nodes");
        var legacy = graph(22L, null, null, List.of(node("legacy", 1, WorkflowNodeType.CONDITION, Map.of("conditionKey", "old"))), Map.of("invalid", "ignored"));
        assertThat(validate(compiler, legacy, digest(legacy))).extracting(WorkflowTemplateValidationResult.Error::code)
                .containsExactly("WORKFLOW_CONDITION_CONFIG_INVALID", "WORKFLOW_INPUT_MAPPING_SCHEMA_INVALID");
        assertThat(expressions.ordinary).isEmpty();
    }

    @Test
    void publishRejectsSafeAggregateAndValidationNeverFallsBackToOrdinaryCompiler() throws Exception {
        var ordinaryCalls = new ArrayList<ExpressionCompileRequest>();
        ExpressionCompiler unavailableValidation = new ExpressionCompiler() {
            @Override public io.saasforge.expression.model.PublishedExpressionPlan compile(ExpressionCompileRequest request) {
                ordinaryCalls.add(request); return WorkflowConditionCompilerTest.plan(request);
            }
            @Override public io.saasforge.expression.model.PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) {
                throw new io.saasforge.expression.error.ExpressionException(
                        io.saasforge.expression.error.ExpressionErrorCode.EXPRESSION_VALIDATION_COMPILE_UNSUPPORTED, "Validation compiler unavailable");
            }
        };
        var compiler = compiler(unavailableValidation, contracts(new ArrayList<>()));
        var snapshot = nativeGraph(22L, null, null);
        assertThat(validate(compiler, snapshot, digest(snapshot))).extracting(WorkflowTemplateValidationResult.Error::code)
                .containsExactly("WORKFLOW_EXPRESSION_VALIDATION_COMPILE_UNSUPPORTED");
        assertThat(ordinaryCalls).isEmpty();
        var failingCompiler = compiler(new ExpressionCompiler() {
            @Override public io.saasforge.expression.model.PublishedExpressionPlan compile(ExpressionCompileRequest request) { throw new RuntimeException("SECRET"); }
            @Override public io.saasforge.expression.model.PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request) { throw new RuntimeException("SECRET"); }
        }, contracts(new ArrayList<>()));
        assertThatThrownBy(() -> failingCompiler.compileForPublish(nativeGraph(22L, null, 9001L)))
                .isInstanceOf(WorkflowTemplateValidationException.class).satisfies(error -> {
                    var failure = (WorkflowTemplateValidationException) error;
                    assertThat(failure.errors()).extracting(WorkflowTemplateValidationResult.Error::code).containsExactly("WORKFLOW_EXPRESSION_INTERNAL_ERROR");
                    assertThat(failure.getCause()).isNull();
                    assertThat(failure.toString() + failure.errors()).doesNotContain("SECRET");
                });
    }

    private static WorkflowGraphReleaseCompiler compiler(ExpressionCompiler expressions, WorkflowNodeDataContractResolver contracts) {
        return new WorkflowGraphReleaseCompiler(new WorkflowGraphCompiler(), new WorkflowConditionConfigCodec(),
                WorkflowConditionCompilerTest.compiler(c -> WorkflowConditionCompilerTest.DESCRIPTOR, expressions),
                new WorkflowEdgeInputMappingCompiler(contracts), contracts, WorkflowConditionCompilerTest.HASHER);
    }
    private static WorkflowNodeDataContractResolver contracts(List<WorkflowNodeDataContractRequest> calls) {
        return new WorkflowNodeDataContractResolver(List.of(request -> {
            calls.add(request); return Optional.of(new WorkflowNodeDataContract(SCHEMA, Map.of("done", SCHEMA, "yes", SCHEMA)));
        }));
    }
    private static String digest(WorkflowTemplate template) { return WorkflowConditionCompilerTest.HASHER.authoringDigest(template); }
    private static List<WorkflowTemplateValidationResult.Error> validate(WorkflowGraphReleaseCompiler compiler, WorkflowTemplate template, String digest) throws Exception {
        return compiler.validateDraft(template, digest);
    }
}
