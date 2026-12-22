package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.transform.NormalizeCandidateTool;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseNormalizeToolTest {
    private final JsonMapper json=new JsonMapper();
    private final NormalizeCandidateTool tool=new NormalizeCandidateTool();
    @Test void normalizationChangesOnlyCandidateValuesAndDoesNotPromoteTheStageToQualityPureReplay() {
        var projection=json.readTree("""
            {"source":{"groupId":"31","rootCodes":["actual-root"],"artifacts":[{"artifactId":"61","checksumSha256":"HASH"}]},
             "candidates":[{"rootCode":"actual-root","sourceRefs":["artifact:61"],"value":{"name":" A ","nested":[" B "]}}],
             "retainedProblems":[{"code":"retained"}],"transformations":[{"actual":"trace"}],"executions":[{"actual":"execution"}]}
            """.replace("HASH","a".repeat(64)));
        var result=tool.execute(new FileParseToolInput(Map.of("projection",projection),Map.of(),List.of()),new FileParseToolExecutionContext.Pure()).value().path("projection");
        assertThat(result.at("/candidates/0/value/name").asString()).isEqualTo("A");assertThat(result.at("/candidates/0/value/nested/0").asString()).isEqualTo("B");
        for(String field:List.of("source","retainedProblems","transformations","executions"))assertThat(result.path(field)).isEqualTo(projection.path(field));
        assertThat(result.at("/candidates/0/rootCode")).isEqualTo(projection.at("/candidates/0/rootCode"));
        assertThat(result.at("/candidates/0/sourceRefs")).isEqualTo(projection.at("/candidates/0/sourceRefs"));
        assertThat(projection.at("/candidates/0/value/name").asString()).isEqualTo(" A ");
        assertThat(tool.descriptor().allowedStages()).containsExactly(FileParseStageCode.NORMALIZE);
        assertThat(FileParseProjectionTransformRegistry.STAGES).doesNotContain(FileParseStageCode.NORMALIZE);
    }
    @Test void normalizationHasNoNativeCapabilityOrUndeclaredParameterPath() {
        var input=new FileParseToolInput(Map.of(),Map.of(),List.of());
        assertThatThrownBy(()->tool.execute(input,new FileParseToolExecutionContext.Native(Map.of(),()->{throw new AssertionError("must not open ports");}))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(()->tool.execute(new FileParseToolInput(Map.of(),Map.of("actorId","1"),List.of()),new FileParseToolExecutionContext.Pure())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void standaloneProjectionCannotBorrowProductionArtifactIdentity() {
        var projection=json.readTree("""
            {"source":{"toolDebugSessionId":"31","toolDebugRunId":"32","targetDigest":"HASH","rootCodes":["input"],"artifacts":[{"toolDebugArtifactId":"61","checksumSha256":"HASH"}]},
             "candidates":[{"rootCode":"input","sourceRefs":["tool-debug-artifact:61"],"value":{"name":" A "}}],
             "retainedProblems":[],"transformations":[],"executions":[]}
            """.replace("HASH","a".repeat(64)));
        var input=new FileParseToolInput(Map.of("projection",projection),Map.of(),List.of());
        assertThat(tool.execute(input,new FileParseToolExecutionContext.Pure()).value().at("/projection/candidates/0/value/name").asString()).isEqualTo("A");
        var forged=projection.deepCopy();((tools.jackson.databind.node.ObjectNode)forged.at("/source/artifacts/0")).remove("toolDebugArtifactId");
        ((tools.jackson.databind.node.ObjectNode)forged.at("/source/artifacts/0")).put("artifactId","61");
        assertThatThrownBy(()->tool.execute(new FileParseToolInput(Map.of("projection",forged),Map.of(),List.of()),new FileParseToolExecutionContext.Pure())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void descriptorBindsTheWholeToolDebugImplementationArtifactAlongsideTheOriginalClosure() {
        var original=io.saasforge.fileparsing.core.transform.FileParseImplementationDigests.of(NormalizeCandidateTool.class,
                io.saasforge.fileparsing.core.transform.FileParseBuiltinNormalization.class,
                io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema.class,
                io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.class,
                io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema.class);
        var artifact=io.saasforge.expression.application.ExpressionImplementationDigests.artifact(NormalizeCandidateTool.class);
        assertThat(tool.descriptor().implementationDigest()).isEqualTo(io.saasforge.common.crypto.Sha256Digests.framed("file-parse-tool-unified-debug/v1",original,artifact));
    }
}
