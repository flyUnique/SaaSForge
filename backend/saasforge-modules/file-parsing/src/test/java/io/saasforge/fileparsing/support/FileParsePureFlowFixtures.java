package io.saasforge.fileparsing.support;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.expression.model.ExpressionImplementationManifest;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.fileparsing.adapter.toolflow.transform.ProjectionTransformTool;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowCompiler;
import io.saasforge.fileparsing.application.toolflow.compile.FileParseFlowPublicationAdmission;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowDefinition;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowHosts;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowLimits;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowCompileRequest;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowStageSchema;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Actual shared compiler, AVIATOR and registered pure algorithms; readiness/Stage metadata are explicitly controlled. */
public final class FileParsePureFlowFixtures implements AutoCloseable {
    public final FileParseToolFlowTestRuntime runtime = new FileParseToolFlowTestRuntime();
    public final FileParseProjectionTransformRegistry transforms = FileParseProjectionTransformRegistry.builtins(JsonContractSupport.strictMapper());
    public final FileParseToolRegistry tools = new FileParseToolRegistry(java.util.stream.Stream.concat(List.of(FileParseStageCode.CLEAN, FileParseStageCode.MAP, FileParseStageCode.AGGREGATE)
            .stream().<FileParseTool>map(stage -> new ProjectionTransformTool("projection."+stage.name().toLowerCase(Locale.ROOT), transforms,
                    "builtin."+stage.name().toLowerCase(Locale.ROOT), "1")),java.util.stream.Stream.of(new io.saasforge.fileparsing.adapter.toolflow.transform.NormalizeCandidateTool())).toList());
    public final FileParseFlowCompiler compiler = new FileParseFlowCompiler(tools, runtime.expressions);

    public StageDefinition stage(FileParseStageCode stage, Map<String, Object> parameters, Long app, String profile) {
        var definition = FileParseFlowDefinition.parse(JsonContractSupport.strictMapper().valueToTree(Map.of("schemaVersion", "file-parse-tool-flow/v1", "body",
                Map.of("type", "TOOL", "id", "transform", "tool", Map.of("code", toolCode(stage), "version", "1"),
                        "inputs", Map.of("projection", Map.of("type", "REFERENCE", "from", "STAGE_INPUT", "pointer", "/projection")),
                        "parameters", parameters, "retry", Map.of("maxAttempts", 1)))));
        var tool = tools.require(toolCode(stage), "1"); var schema = new FileParseFlowPortSchema(tool.descriptor().inputSchema());
        var admission = admission(stage);
        var binding = admission.freeze(new FileParseFlowCompileRequest(definition, stage, schema, ExpressionScopeKey.app(app), profile, 1,
                FileParseFlowLimits.defaults(), FileParseFlowCompileRequest.Mode.PUBLISH));
        return new StageDefinition(stage, FileParseFlowHosts.code(stage), "1", "local-only-v1", 1, false, Map.of("flow", definition.toJson()), null, binding);
    }
    public FileParseFlowPublicationAdmission admission(FileParseStageCode stage) {
        var tool = tools.require(toolCode(stage), "1"); var schema = new FileParseFlowPortSchema(tool.descriptor().inputSchema());
        var contract = new FileParseFlowStageSchema("test."+stage.name().toLowerCase(Locale.ROOT), "1", "a".repeat(64), stage, schema, schema);
        return new FileParseFlowPublicationAdmission(compiler, ignored -> contract, (code,target,plan) -> { },
                new ExpressionImplementationManifest(Map.of("test-stage", "sha256:"+"a".repeat(64)), Map.of(), Map.of()));
    }
    private static String toolCode(FileParseStageCode stage) {return stage==FileParseStageCode.NORMALIZE?"candidate.normalize":"projection."+stage.name().toLowerCase(Locale.ROOT);}
    @Override public void close() { runtime.close(); }
}
