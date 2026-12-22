package io.saasforge.fileparsing.application.debug;

import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionTools;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseDebugDemoFlowDefinitionTest {
    private static final JsonMapper JSON = new JsonMapper();

    @Test
    void versionFourUsesActualNativeToolFlowAndAggregationWithoutFabricatedQuality() {
        var definition = new FileParseDebugDemoProfileDefinitionFactory().definition(9L);
        assertThat(definition.versionNo()).isEqualTo(12);
        assertThat(definition.stages()).extracting(stage -> stage.processorCode()).containsExactly(
                "builtin.input-validate", "builtin.document-preprocess", "flow.extract", "builtin.aggregate",
                "business-handler.match", "business-handler.validate", "builtin.build-candidate");
        assertThat(definition.stages()).allMatch(stage -> !stage.safeParameters().containsKey("qualityScore"));
        assertThat(definition.stages().stream().mapToInt(stage -> stage.weight()).sum()).isEqualTo(100);
        assertThat(definition.inputPolicy().allowedContentTypes()).contains("text/plain", "application/json", "text/csv", "application/zip");
        assertThat(definition.outputSchema().toString()).contains("pages");
    }

    @Test
    void authorGraphCompilesAgainstRegisteredToolsNativePagePortsAndSharedTypedExpressions() {
        var definition = new FileParseDebugDemoProfileDefinitionFactory().definition(21L);
        var stage = definition.stages().stream().filter(value -> value.stageCode() == FileParseStageCode.EXTRACT).findFirst().orElseThrow();
        assertThat(stage.safeParameters()).containsKey("flow");
        var graph = FileParseFlowDefinition.parse(JSON.valueToTree(stage.safeParameters().get("flow")).toString());
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var compiler = new FileParseFlowCompiler(new FileParseToolRegistry(FileParseExtractionTools.defaults()), runtime.expressions);
            var plan = compiler.compile(new FileParseFlowCompileRequest(graph, FileParseStageCode.EXTRACT,
                    new FileParseFlowStageSchemas().require(FileParseStageCode.EXTRACT).input(), ExpressionScopeKey.app(21L),
                    definition.profileCode(), 4L, FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.VALIDATE));
            assertThat(plan.expressions()).isNotEmpty();
            assertThat(plan.expressions().values()).allSatisfy(expression -> {
                assertThat(expression.expression().resultType().name()).isEqualTo("BOOLEAN");
                assertThat(expression.nativeIdentity().scope()).isEqualTo(ExpressionScopeKey.app(21L));
            });
            var tree = JSON.valueToTree(graph);
            assertThat(tree.toString()).contains("FOREACH", "SWITCH", "FALLBACK", "candidate.collect-pages", "document.native-extract");
            assertThat(tree.path("body").path("steps").get(0).path("parallelism").intValue()).isEqualTo(2);
            assertThat(tree.path("body").path("steps").get(0).path("maximumItems").intValue()).isEqualTo(20);
            assertThat(plan.targetBindings()).isEmpty();
            assertThat(plan.tools()).hasSize(3);
        }
    }
}
