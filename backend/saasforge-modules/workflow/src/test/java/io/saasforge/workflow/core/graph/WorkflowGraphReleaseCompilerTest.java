package io.saasforge.workflow.core.graph;

import io.saasforge.workflow.core.WorkflowNodeTemplate;
import io.saasforge.workflow.core.WorkflowOwnerType;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import io.saasforge.workflow.core.condition.WorkflowConditionCompilerTest;
import io.saasforge.workflow.core.condition.WorkflowConditionConfigCodec;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowGraphReleaseCompilerTest {
    @Test
    void endRejectsMissingMismatchedNullableOrPrivateInputBeforePublication() {
        var schema = new WorkflowDataSchema("input", "1", WorkflowDataClassification.NORMAL, true, List.of(
                new WorkflowDataField("amount", WorkflowDataType.NUMBER, null, true, false, WorkflowDataClassification.NORMAL, true, true),
                new WorkflowDataField("maybe", WorkflowDataType.STRING, null, true, true, WorkflowDataClassification.NORMAL, true, true),
                new WorkflowDataField("secret", WorkflowDataType.STRING, null, true, false, WorkflowDataClassification.RESTRICTED, false, true)));
        var contracts = new WorkflowNodeDataContractResolver(List.of(request -> java.util.Optional.of(
                new WorkflowNodeDataContract(schema, Map.of("success", schema)))));
        var compiler = compiler(contracts, WorkflowConditionCompilerTest.compiler(c -> WorkflowConditionCompilerTest.DESCRIPTOR, WorkflowConditionCompilerTest::plan));
        for (String path : List.of("missing", "amount", "maybe", "secret")) {
            var template = WorkflowConditionCompilerTest.template(22L, 31L, List.of(
                    node("start", WorkflowNodeType.START, Map.of()), node("end", WorkflowNodeType.END,
                    Map.of("end", Map.of("mode", "CUSTOM", "fields", List.of(Map.of("name", "result", "type", "STRING",
                            "source", "INPUT_FIELD", "path", path)))))),
                    List.of(new WorkflowGraphEdge("a", "start", "success", "end", Map.of())));
            assertThat(compiler.validateDraft(template, WorkflowConditionCompilerTest.HASHER.authoringDigest(template))).as(path)
                    .extracting(io.saasforge.workflow.core.template.WorkflowTemplateValidationResult.Error::code)
                    .contains("WORKFLOW_END_CONFIG_INVALID");
        }
    }

    @Test
    void invalidTopologyStopsExternalCallsAndLegacyControlsCannotPublish() {
        WorkflowNodeDataContractResolver contracts = new WorkflowNodeDataContractResolver(List.of(request -> { throw new AssertionError("no data provider"); }));
        WorkflowGraphReleaseCompiler compiler = compiler(contracts, WorkflowConditionCompilerTest.compiler(
                coordinates -> { throw new AssertionError("no descriptor"); }, request -> { throw new AssertionError("no expression"); }));
        WorkflowTemplate invalid = WorkflowConditionCompilerTest.template(11L, null,
                List.of(node("gate", WorkflowNodeType.CONDITION, Map.of("condition", Map.of("schemaVersion", 1)))), List.of());
        assertThatThrownBy(() -> compiler.compileForPublish(invalid)).isInstanceOf(WorkflowGraphValidationException.class);
        WorkflowTemplate legacy = template(false, Map.of("oldField", "old runtime ignored this"));
        assertThatThrownBy(() -> compiler.compileForPublish(legacy))
                .isInstanceOf(io.saasforge.workflow.core.template.WorkflowTemplateValidationException.class);

    }

    @Test
    void legacyControlWithoutCanonicalConfigCannotPublish() {
        WorkflowNodeDataContractResolver contracts = new WorkflowNodeDataContractResolver(List.of());
        WorkflowGraphReleaseCompiler compiler = compiler(contracts, WorkflowConditionCompilerTest.compiler(
                coordinates -> { throw new AssertionError("no descriptor"); }, request -> { throw new AssertionError("no expression"); }));
        WorkflowTemplate template = WorkflowConditionCompilerTest.template(11L, null, List.of(
                node(" start ", WorkflowNodeType.START, Map.of()), node(" gate ", WorkflowNodeType.CONDITION, Map.of()),
                node(" end ", WorkflowNodeType.END, Map.of())), List.of(
                new WorkflowGraphEdge(" a ", " start ", " done ", " gate ", Map.of()),
                new WorkflowGraphEdge(" b ", " gate ", " yes ", " end ", Map.of())));
        assertThatThrownBy(() -> compiler.compileForPublish(template))
                .isInstanceOf(io.saasforge.workflow.core.template.WorkflowTemplateValidationException.class);

    }

    @Test
    void nativeEmptyRulesStillRequireTrustedInputContractAndDraftIdentityNeverCompiles() {
        var contracts = new WorkflowNodeDataContractResolver(List.of());
        var compiler = compiler(contracts, WorkflowConditionCompilerTest.compiler(c -> { throw new AssertionError("no descriptor"); }, r -> { throw new AssertionError("no expression"); }));
        var template = WorkflowConditionCompilerTest.template(11L, null, List.of(node("start", WorkflowNodeType.START, Map.of()),
                node("gate", WorkflowNodeType.CONDITION, Map.of("condition", Map.of("schemaVersion", 1, "mode", "EXCLUSIVE", "rules", List.of()))),
                node("end", WorkflowNodeType.END, Map.of())), List.of(new WorkflowGraphEdge("a", "start", "done", "gate", Map.of()),
                new WorkflowGraphEdge("b", "gate", "yes", "end", Map.of())));
        assertThatThrownBy(() -> compiler.compileForPublish(template))
                .isInstanceOf(io.saasforge.workflow.core.template.WorkflowTemplateValidationException.class)
                .satisfies(failure -> assertThat(((io.saasforge.workflow.core.template.WorkflowTemplateValidationException) failure).errors())
                        .extracting(io.saasforge.workflow.core.template.WorkflowTemplateValidationResult.Error::code)
                        .containsExactly("WORKFLOW_DATA_SCHEMA_UNAVAILABLE"));
        var draft = new WorkflowTemplate(null, template.appId(), null, template.flowCode(), template.flowName(), template.flowMode(), template.version(),
                template.status(), null, template.nodes(), Map.of(), template.graphDefinition(), Map.of(), null, null, null, template.audit());
        assertThatThrownBy(() -> compiler.compileForPublish(draft)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void releaseAllowsRuleKeysToRepeatAcrossDistinctNativeNodes() {
        List<WorkflowNodeDataContractRequest> calls = new ArrayList<>();
        WorkflowDataSchema schema = new WorkflowDataSchema("contract", "v1", WorkflowDataClassification.NORMAL, true,
                List.of(new WorkflowDataField("ok", WorkflowDataType.BOOLEAN, null, true, false, WorkflowDataClassification.NORMAL, true, true)));
        var contracts = new WorkflowNodeDataContractResolver(List.of(request -> {
            calls.add(request);
            return java.util.Optional.of(new WorkflowNodeDataContract(schema, Map.of("done", schema, "yes", schema)));
        }));
        var compiler = compiler(contracts, WorkflowConditionCompilerTest.compiler(c -> WorkflowConditionCompilerTest.DESCRIPTOR, WorkflowConditionCompilerTest::plan));
        Map<String, Object> nativeConfig = template(true, Map.of()).nodes().get(1).config();
        WorkflowTemplate template = WorkflowConditionCompilerTest.template(22L, 31L, List.of(
                node("start", WorkflowNodeType.START, Map.of()), node("bridge", WorkflowNodeType.JOIN, Map.of()),
                node("first", WorkflowNodeType.CONDITION, nativeConfig), node("second", WorkflowNodeType.CONDITION, nativeConfig),
                node("end", WorkflowNodeType.END, Map.of())), List.of(
                new WorkflowGraphEdge("a", "start", "done", "bridge", Map.of()),
                new WorkflowGraphEdge("b", "bridge", "done", "first", Map.of("ok", Map.of("source", "$.ok", "required", true))),
                new WorkflowGraphEdge("c", "first", "yes", "second", Map.of()), new WorkflowGraphEdge("d", "second", "yes", "end", Map.of())));
        var snapshot = new WorkflowCompiledWire(WorkflowConditionCompilerTest.HASHER).read(compiler.compileForPublish(template).compiledPayload());
        assertThat(snapshot.conditions()).containsOnlyKeys("first", "second");
        for (String key : List.of("first", "second")) {
            assertThat(((CompiledWorkflowCondition.Native) snapshot.conditions().get(key)).rules().getFirst().ruleKey()).isEqualTo("r");
        }
        assertThat(snapshot.edgeInputMappings().get("b").mode()).isEqualTo(WorkflowEdgeInputMapping.Mode.MAPPED);
        assertThat(calls).hasSize(4);
    }

    @Test
    void nativeReleaseCompilesAllMappingsAndTrustedConditionContractsAndPreservesAuthors() {
        List<WorkflowNodeDataContractRequest> requests = new ArrayList<>();
        WorkflowDataSchema input = new WorkflowDataSchema("contract", "v1", WorkflowDataClassification.NORMAL, true,
                List.of(new WorkflowDataField("ok", WorkflowDataType.BOOLEAN, null, true, false, WorkflowDataClassification.NORMAL, true, true)));
        WorkflowNodeDataContractResolver contracts = new WorkflowNodeDataContractResolver(List.of(request -> {
            requests.add(request);
            return java.util.Optional.of(new WorkflowNodeDataContract(input, Map.of("done", input, "yes", input)));
        }));
        WorkflowGraphReleaseCompiler compiler = compiler(contracts, WorkflowConditionCompilerTest.compiler(c -> WorkflowConditionCompilerTest.DESCRIPTOR, WorkflowConditionCompilerTest::plan));
        WorkflowTemplate template = template(true, Map.of("ok", Map.of("source", "$.ok", "required", true)));
        String before = WorkflowConditionCompilerTest.HASHER.authoringDigest(template);
        var release = compiler.compileForPublish(template);
        var snapshot = new WorkflowCompiledWire(WorkflowConditionCompilerTest.HASHER).read(release.compiledPayload());
        assertThat(snapshot.conditions()).containsOnlyKeys("gate");
        assertThat(snapshot.conditions().get("gate")).isInstanceOf(CompiledWorkflowCondition.Native.class);
        assertThat(snapshot.edgeInputMappings().get("a").mode()).isEqualTo(WorkflowEdgeInputMapping.Mode.MAPPED);
        assertThat(snapshot.edgeInputMappings().get("b").mode()).isEqualTo(WorkflowEdgeInputMapping.Mode.PASSTHROUGH);
        assertThat(snapshot.authoringDigest()).isEqualTo(before);
        assertThat(WorkflowConditionCompilerTest.HASHER.authoringDigest(template)).isEqualTo(before);
        assertThat(requests).hasSize(3).allSatisfy(request -> {
            assertThat(request.appId()).isEqualTo(22);
            assertThat(request.tenantId()).isEqualTo(31);
            assertThat(request.templateVersion()).isEqualTo(3);
        });
    }

    @Test
    void loopCompilesTheSameNativeConditionPlanWithBodyAndDone() {
        WorkflowDataSchema schema = new WorkflowDataSchema("contract", "v1", WorkflowDataClassification.NORMAL, true,
                List.of(new WorkflowDataField("ok", WorkflowDataType.BOOLEAN, null, true, false, WorkflowDataClassification.NORMAL, true, true)));
        var contracts = new WorkflowNodeDataContractResolver(List.of(request -> java.util.Optional.of(
                new WorkflowNodeDataContract(schema, Map.of("success", schema, "body", schema, "done", schema)))));
        var compiler = compiler(contracts, WorkflowConditionCompilerTest.compiler(c -> WorkflowConditionCompilerTest.DESCRIPTOR, WorkflowConditionCompilerTest::plan));
        var condition = Map.<String, Object>of("schemaVersion", 1, "mode", "EXCLUSIVE", "defaultPort", "done", "rules", List.of(
                Map.of("ruleKey", "continue", "portKey", "body", "priority", 1, "authoringMode", "EXPRESSION", "expression",
                        Map.of("providerCode", "OTHER", "providerContractVersion", "2", "dialectVersion", "D", "source", "input.ok == true"))));
        var template = WorkflowConditionCompilerTest.template(22L, 31L, List.of(
                node("start", WorkflowNodeType.START, Map.of()),
                node("loop", WorkflowNodeType.LOOP, Map.of("maxIterations", 3, "condition", condition)),
                node("body", WorkflowNodeType.TOOL, Map.of()), node("end", WorkflowNodeType.END, Map.of())), List.of(
                new WorkflowGraphEdge("a", "start", "success", "loop", Map.of()),
                new WorkflowGraphEdge("b", "loop", "body", "body", Map.of()),
                new WorkflowGraphEdge("c", "body", "success", "loop", Map.of()),
                new WorkflowGraphEdge("d", "loop", "done", "end", Map.of())));
        var snapshot = new WorkflowCompiledWire(WorkflowConditionCompilerTest.HASHER).read(compiler.compileForPublish(template).compiledPayload());
        assertThat(snapshot.conditions()).containsOnlyKeys("loop");
        assertThat(snapshot.conditions().get("loop")).isInstanceOfSatisfying(CompiledWorkflowCondition.Native.class, plan -> {
            assertThat(plan.defaultPort()).isEqualTo("done");
            assertThat(plan.rules()).singleElement().satisfies(rule -> assertThat(rule.portKey()).isEqualTo("body"));
        });
    }

    private WorkflowGraphReleaseCompiler compiler(WorkflowNodeDataContractResolver contracts,
            io.saasforge.workflow.core.condition.WorkflowConditionCompiler conditions) {
        return new WorkflowGraphReleaseCompiler(new WorkflowGraphCompiler(), new WorkflowConditionConfigCodec(), conditions,
                new WorkflowEdgeInputMappingCompiler(contracts), contracts, WorkflowConditionCompilerTest.HASHER);
    }

    private WorkflowTemplate template(boolean nativeMode, Map<String, Object> mapping) {
        Map<String, Object> config = nativeMode ? Map.of("condition", Map.of("schemaVersion", 1,
                "mode", "EXCLUSIVE", "rules", List.of(Map.of("ruleKey", "r", "portKey", "yes", "priority", 1,
                        "authoringMode", "EXPRESSION", "expression", Map.of("providerCode", "OTHER", "providerContractVersion", "2",
                                "dialectVersion", "D", "source", "input.ok == true"))))) : Map.of("conditionKey", " legacy-key ");
        return WorkflowConditionCompilerTest.template(22L, 31L, List.of(node("start", WorkflowNodeType.START, Map.of()),
                node("gate", WorkflowNodeType.CONDITION, config), node("end", WorkflowNodeType.END, Map.of())), List.of(
                new WorkflowGraphEdge("a", "start", "done", "gate", mapping), new WorkflowGraphEdge("b", "gate", "yes", "end", Map.of())));
    }
    private WorkflowNodeTemplate node(String key, WorkflowNodeType type, Map<String, Object> config) {
        return new WorkflowNodeTemplate(key, key, type, WorkflowOwnerType.PLATFORM, "", 1, true, Map.of(), Map.of(), config, Map.of());
    }
}
