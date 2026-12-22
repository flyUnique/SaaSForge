package io.saasforge.fileparsing.application.toolflow;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDebugProjectionFrameSchemaTest {
    @Test void debugProjectionRetainsRealCaseAndOriginalSourceWithoutInventingAProductionGroup() {
        var json=JsonContractSupport.strictMapper();
        var frame=json.readTree("""
                {"source":{"debugRunId":"101","runCaseId":"102","side":"CANDIDATE","rootCode":"input","targetDigest":"%s",
                 "debugSource":{"artifactId":"201","checksumSha256":"%s"},"rootCodes":["input"],"artifacts":[{"artifactId":"201","checksumSha256":"%s"}]},
                 "candidates":[{"rootCode":"input","sourceRefs":["artifact:201"],"value":{"field":"value"}}],
                 "retainedProblems":[],"transformations":[],"executions":[]}
                """.formatted("a".repeat(64),"b".repeat(64),"b".repeat(64)));
        var schema=new FileParseFlowPortSchema(FileParseProjectionFrameSchema.projection());
        assertThatCode(()->schema.validateValue(frame)).doesNotThrowAnyException();
        var mixed=frame.deepCopy();((tools.jackson.databind.node.ObjectNode)mixed.path("source")).put("groupId","999");
        assertThatThrownBy(()->schema.validateValue(mixed)).isInstanceOf(IllegalArgumentException.class);
        var noCase=frame.deepCopy();((tools.jackson.databind.node.ObjectNode)noCase.path("source")).remove("runCaseId");
        assertThatThrownBy(()->schema.validateValue(noCase)).isInstanceOf(IllegalArgumentException.class);
        var empty=frame.deepCopy();((tools.jackson.databind.node.ObjectNode)empty.path("source")).remove("debugSource");
        assertThatThrownBy(()->schema.validateValue(empty)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void toolDebugProjectionUsesSeparateClosedOwnerAndSourceReferences() {
        var json=JsonContractSupport.strictMapper();
        var frame=json.readTree("""
                {"source":{"toolDebugSessionId":"101","toolDebugRunId":"102","targetDigest":"%s","rootCodes":["input"],
                 "artifacts":[{"toolDebugArtifactId":"201","checksumSha256":"%s"}]},
                 "candidates":[{"rootCode":"input","sourceRefs":["tool-debug-artifact:201"],"value":{"field":" value "}}],
                 "retainedProblems":[],"transformations":[],"executions":[]}
                """.formatted("a".repeat(64),"a".repeat(64)));
        var schema=new FileParseFlowPortSchema(FileParseProjectionFrameSchema.projection());
        assertThatCode(()->schema.validateValue(frame)).doesNotThrowAnyException();
        var mixed=frame.deepCopy();((tools.jackson.databind.node.ObjectNode)mixed.path("source")).put("groupId","999");
        assertThatThrownBy(()->schema.validateValue(mixed)).isInstanceOf(IllegalArgumentException.class);
        var candidate=new io.saasforge.fileparsing.core.transform.FileParseProjectionInput.Candidate(
                "input",java.util.List.of("tool-debug-artifact:201"),frame.at("/candidates/0/value"));
        org.assertj.core.api.Assertions.assertThat(candidate.sourceRefs()).containsExactly("tool-debug-artifact:201");
    }
    @Test void standalonePageAndTargetAreClosedWithoutProductionOrGoldenIdentity() {
        var json=JsonContractSupport.strictMapper();var page=json.readTree("""
            {"itemKey":"tool-debug-page:00000","order":0,"pageIndex":0,
             "source":{"toolDebugArtifactId":"201","checksumSha256":"%s"},
             "sourceAnchor":{"toolDebugArtifactId":"201","checksumSha256":"%s"},
             "target":{"toolDebugSessionId":"101","toolDebugRunId":"102","rootCode":"tool-debug-input","targetDigest":"%s"}}
            """.formatted("a".repeat(64),"a".repeat(64),"b".repeat(64)));
        var schema=new FileParseFlowPortSchema(io.saasforge.fileparsing.adapter.toolflow.extract.FileParseExtractionToolSchemas.page());
        assertThatCode(()->schema.validateValue(page)).doesNotThrowAnyException();
        var mixed=page.deepCopy();((tools.jackson.databind.node.ObjectNode)mixed.path("target")).put("groupId","44");
        assertThatThrownBy(()->schema.validateValue(mixed)).isInstanceOf(IllegalArgumentException.class);
        var source=page.deepCopy();((tools.jackson.databind.node.ObjectNode)source.path("source")).put("artifactId","201");
        assertThatThrownBy(()->schema.validateValue(source)).isInstanceOf(IllegalArgumentException.class);
    }
}
