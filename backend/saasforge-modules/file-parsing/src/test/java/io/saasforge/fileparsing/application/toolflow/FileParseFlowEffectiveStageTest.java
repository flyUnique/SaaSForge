package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.transform.ProjectionTransformTool;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.support.FileParseToolFlowTestRuntime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseFlowEffectiveStageTest {
    @Test void targetReplacesTheWholeFrozenFlowOnlyForAnActiveRootStage() {
        try (var runtime = new FileParseToolFlowTestRuntime()) {
            var json = io.saasforge.common.json.JsonContractSupport.strictMapper();
            var transforms = FileParseProjectionTransformRegistry.builtins(json);
            var tool = new ProjectionTransformTool("projection.clean", transforms, "builtin.clean", "1");
            var compiler = new FileParseFlowCompiler(new FileParseToolRegistry(List.of(tool)), runtime.expressions);
            var input = new FileParseFlowPortSchema(tool.descriptor().inputSchema());
            var contract = new FileParseFlowStageSchema("test.clean", "1", "a".repeat(64), FileParseStageCode.CLEAN, input, input);
            var admission = new FileParseFlowPublicationAdmission(compiler, ignored -> contract, (stage,target,plan) -> { },
                    new ExpressionImplementationManifest(Map.of("test-contract", "sha256:"+"a".repeat(64)), Map.of(), Map.of()));
            var root = stage(admission, input, "root", true);
            var override = stage(admission, input, "target", false);
            var target = profile(List.of(override), 21L);
            assertThat(transforms.effectiveStage(root, target)).isEqualTo(override);
            assertThat(transforms.effectiveStage((StageDefinition) null, target)).isNull();
            var skipped = new StageDefinition(root.stageCode(), root.processorCode(), root.processorVersion(), root.routePolicyCode(), 0, true,
                    root.safeParameters(), null, root.frozenFlow());
            assertThat(transforms.effectiveStage(skipped, target)).isNull();
            var changed = new StageDefinition(root.stageCode(), root.processorCode(), root.processorVersion(), root.routePolicyCode(), 1, false,
                    override.safeParameters(), null, root.frozenFlow());
            assertThatThrownBy(() -> transforms.verify(changed)).hasMessageContaining("FLOW");
            assertThatThrownBy(() -> transforms.effectiveStage(profile(List.of(root), 21L), profile(List.of(override), 22L), FileParseStageCode.CLEAN))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
    private StageDefinition stage(FileParseFlowPublicationAdmission admission, FileParseFlowPortSchema input, String profile, boolean trim) {
        var flow = FileParseFlowDefinition.parse("{\"schemaVersion\":\"file-parse-tool-flow/v1\",\"body\":{\"type\":\"TOOL\",\"id\":\"clean\",\"tool\":{\"code\":\"projection.clean\",\"version\":\"1\"},\"inputs\":{\"projection\":{\"type\":\"REFERENCE\",\"from\":\"STAGE_INPUT\",\"pointer\":\"/projection\"}},\"parameters\":{\"rules\":{\"version\":\"1\",\"trim\":"+trim+"}},\"retry\":{\"maxAttempts\":1}}}");
        var frozen = admission.freeze(new FileParseFlowCompileRequest(flow, FileParseStageCode.CLEAN, input, ExpressionScopeKey.app(21L), profile, 1,
                FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.PUBLISH));
        return new StageDefinition(FileParseStageCode.CLEAN, "flow.clean", "1", "local-only-v1", 1, false, Map.of("flow", flow.toJson()), null, frozen);
    }
    private FileParseProfileVersion profile(List<StageDefinition> stages, Long app) {
        return new FileParseProfileVersion(31L, 32L, app, "profile", 1, "handler", FileParseProfileVersion.Status.PUBLISHED,
                new FileParseProfileDefinition.InputPolicy(Set.of("image/png"), 1024, 10, 10000), stages,
                io.saasforge.common.json.JsonContractSupport.strictMapper().createObjectNode(), new FileParseProfileDefinition.QualityPolicy(80),
                new FileParseProfileDefinition.ReviewPolicy(true), new FileParseProfileDefinition.RetentionPolicy(7), "a".repeat(64));
    }
}
