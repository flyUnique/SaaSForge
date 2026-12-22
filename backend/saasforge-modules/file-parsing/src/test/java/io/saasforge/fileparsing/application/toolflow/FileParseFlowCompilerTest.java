package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;

import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.node;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.request;
import static io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime.sequence;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowCompilerTest {
    @Test void exactRegisteredToolCompilesWithoutExecutingIt() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            var original=FileParseToolFlowTestRuntime.tool("inspect",FileParseToolFlowTestRuntime.EMPTY,FileParseToolFlowTestRuntime.EMPTY);
            var tool=new io.saasforge.fileparsing.port.toolflow.FileParseTool() {
                public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor(){return original.descriptor();}
                public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult execute(
                        io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input,
                        io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext context) {throw new AssertionError("compile cannot execute a tool");}
            };
            var compiler=new io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler(
                    new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(java.util.List.of(tool)),support.expressions);
            var plan=compiler.compile(request(node("inspect","inspect","{}")));
            assertThat(plan.tools()).hasSize(1).first().satisfies(dependency->{
                assertThat(dependency.code()).isEqualTo(original.descriptor().code());
                assertThat(dependency.implementationDigest()).isEqualTo(original.descriptor().implementationDigest());
            });
        }
    }

    @Test void compilesTypedPredecessorBindingsAndFreezesExpressionAndToolDependencies() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            var plan = support.compiler.compile(request(sequence(node("inspect", "inspect", "{}"),
                    node("decide", "decide", "{\"accepted\":" + FileParseToolFlowTestRuntime.EVAL + "}"))));
            assertThat(plan.expressions()).hasSize(1);
            assertThat(plan.tools()).hasSize(2);
            assertThat(plan.nodeSchemas()).containsKeys("root", "inspect", "decide");
            assertThat(plan.digest()).hasSize(64);
            assertThat(support.evaluations).hasValue(0);
        }
    }
    @Test void rejectsForwardAndSiblingBranchReferences() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            String read = node("decide", "decide", "{\"accepted\":" + FileParseToolFlowTestRuntime.EVAL + "}");
            assertThatThrownBy(() -> support.compiler.compile(request(sequence(read, node("inspect", "inspect", "{}")))))
                    .isInstanceOf(IllegalArgumentException.class);
            String parallel = "{\"id\":\"parallel\",\"type\":\"PARALLEL\",\"join\":\"ALL\",\"branches\":[{\"code\":\"left\",\"body\":"
                    + node("inspect", "inspect", "{}") + "},{\"code\":\"right\",\"body\":" + read + "}]}";
            assertThatThrownBy(() -> support.compiler.compile(request(parallel))).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void rejectsMissingRequiredInputsAndBooleanEvalIntoNumericPorts() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            assertThatThrownBy(() -> support.compiler.compile(request(node("number", "number", "{}"))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> support.compiler.compile(request(sequence(node("inspect", "inspect", "{}"),
                    node("number", "number", "{\"value\":" + FileParseToolFlowTestRuntime.EVAL + "}")))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void foreachRequiresPublishedSourcesAndBoundedExpansion() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            String body = "{\"id\":\"pages\",\"type\":\"FOREACH\",\"items\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"},\"parallelism\":4,\"failurePolicy\":\"REQUIRE_ALL\",\"body\":" + node("inspect", "inspect", "{}") + "}";
            String schema = "{\"type\":\"object\",\"properties\":{\"pages\":{\"type\":\"array\",\"maxItems\":20,\"x-flow-port\":\"PAGE_MANIFEST\",\"items\":{\"type\":\"object\",\"properties\":{}}}},\"required\":[\"pages\"]}";
            assertThat(support.compiler.compile(request(body, schema)).cost().dynamicNodes()).isEqualTo(21);
            assertThatThrownBy(() -> support.compiler.compile(request(body, schema.replace("PAGE_MANIFEST", "JSON"))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> support.compiler.compile(request(body, schema.replace(":20", ":10001"))))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void missingAndNullableValuesRequireExplicitContractsRatherThanImplicitCoercion() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            String input = "{\"type\":\"object\",\"properties\":{\"value\":{\"type\":\"number\"}},\"additionalProperties\":false}";
            String reference = "{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/value\"}";
            assertThatThrownBy(() -> support.compiler.compile(request(node("number", "number", "{\"value\":" + reference + "}"), input)))
                    .isInstanceOf(IllegalArgumentException.class);
            String optional = reference.replace("\"/value\"", "\"/value\",\"optional\":true,\"default\":0");
            assertThat(support.compiler.compile(request(node("number", "number", "{\"value\":" + optional + "}"), input)).tools()).hasSize(1);
            String nullable = input.replace("\"number\"", "[\"number\",\"null\"]");
            assertThatThrownBy(() -> support.compiler.compile(request(node("number", "number", "{\"value\":" + optional + "}"), nullable)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void nestedItemsResolveOnlyDeclaredAncestorsAndNeverExposeAnotherItemsInternalNode() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            String schema = """
                    {"type":"object","properties":{"pages":{"type":"array","maxItems":2,"x-flow-port":"PAGE_MANIFEST","items":{
                    "type":"object","properties":{"originalLength":{"type":"number"},"regions":{"type":"array","maxItems":2,
                    "x-flow-port":"REGION_MANIFEST","items":{"type":"object","properties":{},"additionalProperties":false}}},
                    "required":["originalLength","regions"],"additionalProperties":false}}},"required":["pages"],"additionalProperties":false}
                    """;
            String input = "{\"value\":{\"type\":\"REFERENCE\",\"from\":\"ITEM\",\"loop\":\"pages\",\"pointer\":\"/originalLength\"}}";
            String inner = foreach("regions", "{\"type\":\"REFERENCE\",\"from\":\"ITEM\",\"pointer\":\"/regions\"}", node("number", "number", input));
            String outer = foreach("pages", "{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"}", inner);
            assertThat(support.compiler.compile(request(outer, schema)).cost().dynamicNodes()).isEqualTo(7);
            assertThatThrownBy(() -> support.compiler.compile(request(outer.replace("\"loop\":\"pages\"", "\"loop\":\"absent\""), schema)))
                    .isInstanceOf(IllegalArgumentException.class);
            String crossItem = node("read", "number", "{\"value\":{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"number\",\"pointer\":\"\"}}");
            assertThatThrownBy(() -> support.compiler.compile(request(sequence(outer, crossItem), schema)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void expansionOf50001AndThirdNestedForeachAreRejectedBeforeScheduling() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            String schema = "{\"type\":\"object\",\"properties\":{\"pages\":{\"type\":\"array\",\"maxItems\":10000,\"x-flow-port\":\"PAGE_MANIFEST\",\"items\":{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}}},\"required\":[\"pages\"]}";
            String children = sequence(node("a", "inspect", "{}"), node("b", "inspect", "{}"), node("c", "inspect", "{}"), node("d", "inspect", "{}"));
            String items = "{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/pages\"}";
            assertThatThrownBy(() -> support.compiler.compile(request(foreach("pages", items, children), schema)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("budget");
            assertThatThrownBy(() -> request(foreach("outer", items, foreach("middle", items, foreach("inner", items, node("a", "inspect", "{}")))), schema))
                    .isInstanceOf(IllegalArgumentException.class);
            String excessive = java.util.stream.IntStream.range(0, 256).mapToObj(i -> node("n" + i, "inspect", "{}")).collect(java.util.stream.Collectors.joining(","));
            assertThatThrownBy(() -> request(sequence(excessive))).isInstanceOf(IllegalArgumentException.class);
            String deep = node("leaf", "inspect", "{}");
            for (int i = 0; i < 8; i++) deep = sequence(deep).replace("\"root\"", "\"s" + i + "\"");
            String tooDeep = deep;
            assertThatThrownBy(() -> request(tooDeep)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void validationCompilationLeavesThePublishedCacheEmptyAndSchemasCannotFetchExternalReferences() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            var flow = support.compiler.compile(request(sequence(node("inspect", "inspect", "{}"), node("decide", "decide", "{\"accepted\":" + FileParseToolFlowTestRuntime.EVAL + "}"))));
            var plan = flow.expressions().values().iterator().next();
            var expression = plan.expression();
            var key = new io.saasforge.expression.model.ExpressionPlanCacheKey(plan.nativeIdentity(), expression.definition().providerCode(), expression.definition().providerContractVersion(),
                    expression.definition().dialectVersion(), expression.securityProfileVersion(), expression.engineArtifactVersion(), expression.functionRegistryDigest(), expression.contextSchemaDigest(), expression.policyDigest(), expression.normalizedExpressionDigest());
            assertThat(support.cache.get(key)).isEmpty();
            assertThatThrownBy(() -> new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"type\":\"object\",\"$ref\":\"https://invalid.example/schema\"}")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void booleanConstantBranchesShareABooleanPortAndAppIdentitiesRemainSeparate() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            String condition = FileParseToolFlowTestRuntime.EVAL.replace("{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"inspect\",\"pointer\":\"/nativeTextLength\"}", "{\"type\":\"CONSTANT\",\"value\":100}");
            String branch = "{\"id\":\"choice\",\"type\":\"SWITCH\",\"cases\":[{\"code\":\"yes\",\"when\":" + condition + ",\"body\":{\"type\":\"SEQUENCE\",\"id\":\"yes\",\"steps\":[],\"yield\":{\"type\":\"CONSTANT\",\"value\":true}}}],"
                    + "\"default\":{\"code\":\"no\",\"body\":{\"type\":\"SEQUENCE\",\"id\":\"no\",\"steps\":[],\"yield\":{\"type\":\"CONSTANT\",\"value\":false}}}}";
            var first = support.compiler.compile(request(branch));
            assertThat(first.nodeSchemas().get("choice").type()).isEqualTo("boolean");
            var original = request(branch);
            var other = new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(original.definition(), original.stageCode(), original.inputSchema(),
                    io.saasforge.expression.model.ExpressionScopeKey.app(22L), original.resourceId(), original.resourceVersion(), original.limits(), original.mode());
            var second = support.compiler.compile(other);
            assertThat(first.digest()).isNotEqualTo(second.digest());
            assertThat(second.expressions().values().iterator().next().nativeIdentity().scope()).isEqualTo(io.saasforge.expression.model.ExpressionScopeKey.app(22L));
        }
    }

    @Test void tightenedDefinitionBudgetsAreCheckedByTheCompiler() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            var original = request(node("inspect", "inspect", "{}"));
            var maximum = original.limits();
            var small = new io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits(32, maximum.maximumStaticNodes(), maximum.maximumDepth(),
                    maximum.maximumForeachDepth(), maximum.maximumItems(), maximum.maximumDynamicNodes(), maximum.maximumFallbackAttempts(), maximum.maximumToolAttempts(),
                    maximum.maximumConcurrency(), maximum.maximumNodeOutputBytes(), maximum.maximumPersistedBytes(), maximum.maximumExpressionEvaluations());
            var tightened = new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(original.definition(), original.stageCode(), original.inputSchema(),
                    original.scope(), original.resourceId(), original.resourceVersion(), small, original.mode());
            assertThatThrownBy(() -> support.compiler.compile(tightened)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("budget");
        }
    }

    @Test void pureProjectionCostIncludesTwoQualityRecomputations() {
        try (var support = new FileParseToolFlowTestRuntime()) {
            var nativeTool = FileParseToolFlowTestRuntime.tool("decide", "{\"type\":\"object\",\"properties\":{\"accepted\":{\"type\":\"boolean\"}},\"required\":[\"accepted\"],\"additionalProperties\":false}", FileParseToolFlowTestRuntime.EMPTY);
            var descriptor = nativeTool.descriptor();
            var pureTool = new io.saasforge.fileparsing.port.toolflow.FileParseTool() {
                @Override public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor() {
                    return new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor(descriptor.code(), descriptor.version(), descriptor.implementationDigest(),
                            java.util.Set.of(io.saasforge.fileparsing.core.stage.FileParseStageCode.CLEAN), descriptor.supportedTargets(), descriptor.inputSchema(), descriptor.parameterSchema(), descriptor.outputSchema(),
                            descriptor.effectClass(), descriptor.resourceLimits(), descriptor.supportedContentFailures(), descriptor.replayContract(), descriptor.debugSupport(), descriptor.outputRoles(), descriptor.provenanceContract(),descriptor.retryContract(),descriptor.portGrants());
                }
                @Override public io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult execute(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput input,
                        io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext context) { throw new AssertionError("compile only"); }
            };
            String eval = FileParseToolFlowTestRuntime.EVAL.replace("{\"type\":\"REFERENCE\",\"from\":\"NODE_OUTPUT\",\"node\":\"inspect\",\"pointer\":\"/nativeTextLength\"}", "{\"type\":\"CONSTANT\",\"value\":100}");
            var original = request(node("decide", "decide", "{\"accepted\":" + eval + "}"));
            var request = new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest(original.definition(), io.saasforge.fileparsing.core.stage.FileParseStageCode.CLEAN,
                    original.inputSchema(), original.scope(), original.resourceId(), original.resourceVersion(), original.limits(), original.mode());
            var compiler = new io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler(new io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry(java.util.List.of(pureTool)), support.expressions);
            var cost = compiler.compile(request).cost();
            assertThat(cost.dynamicNodes()).isEqualTo(1);
            assertThat(cost.expressionEvaluations()).isEqualTo(3);
            assertThat(cost.toolAttempts()).isEqualTo(3);
        }
    }

    @Test void closedSchemaMetadataCannotSelectAnExternalDialectOrCoercePolicyFlags() {
        var mapper = io.saasforge.common.json.JsonContractSupport.strictMapper();
        assertThatThrownBy(() -> new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(mapper.readTree("{\"type\":\"object\",\"$schema\":\"urn:flow-unregistered:schema\"}")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("schema dialect");
        assertThatThrownBy(() -> new io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema(mapper.readTree("{\"type\":\"object\",\"x-flow-collect-outcomes\":\"true\"}")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void heterogeneousConstantArraysCannotAdvertiseOnlyTheirFirstElementsType() {
        assertThatThrownBy(() -> io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema.constant(
                io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("[1,\"two\"]")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String foreach(String id, String items, String body) {
        return "{\"id\":\"" + id + "\",\"type\":\"FOREACH\",\"items\":" + items + ",\"parallelism\":2,\"failurePolicy\":\"REQUIRE_ALL\",\"body\":" + body + "}";
    }
}
