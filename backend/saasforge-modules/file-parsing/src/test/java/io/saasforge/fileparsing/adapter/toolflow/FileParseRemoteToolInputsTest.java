package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.remote.FileParseRemoteToolInputs;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseRemoteToolInputsTest {
    private static final tools.jackson.databind.JsonNode SOURCE_SCHEMA=io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("""
        {"type":"object","properties":{"pages":{"type":"array","maxItems":20,"items":{"type":"object","properties":{"source":{"type":"object","x-flow-port":"ARTIFACT_REF","properties":{"artifactId":{"type":"string"},"checksumSha256":{"type":"string"}},"required":["artifactId","checksumSha256"],"additionalProperties":false}},"required":["source"],"additionalProperties":false}}},"required":["pages"],"additionalProperties":false}
        """);

    static {
        ((tools.jackson.databind.node.ObjectNode)SOURCE_SCHEMA.at("/properties/pages/items/properties")).set("source",
            io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.artifact());
    }
    @Test void resolvesExactNestedFileReferencesOnlyWithinTheActualAppTenantAndRequest() {
        var repository=mock(FileParseArtifactRepository.class);
        var input=new FileParseToolInput(Map.of("pages",List.of(Map.of("source",Map.of("artifactId","31","checksumSha256","a".repeat(64))))),Map.of(),List.of());
        for(Long app:List.of(21L,22L)) {
            var actual=new FileParseArtifact(31L,7L,app,100L,null,400L,FileParseArtifactRole.PREPROCESS_PAGE,"owned-"+app,"image/png",1,"a".repeat(64),0,null,100,200,false,true,Map.of(),"SYSTEM",null,"actual-child",Instant.parse("2026-10-31T00:00:00Z"));
            when(repository.findById(7L,app,100L,31L)).thenReturn(Optional.of(actual));
            assertThat(FileParseRemoteToolInputs.resolve(new FileParseExecutionScope(7L,app,100L),input,SOURCE_SCHEMA,repository)).containsExactly(actual);
        }
        assertThatThrownBy(() -> FileParseRemoteToolInputs.resolve(new FileParseExecutionScope(8L,21L,100L),input,SOURCE_SCHEMA,repository)).isInstanceOf(IllegalArgumentException.class);
        var changed=new FileParseToolInput(Map.of("pages",List.of(Map.of("source",Map.of("artifactId","31","checksumSha256","b".repeat(64))))),Map.of(),List.of());
        assertThatThrownBy(() -> FileParseRemoteToolInputs.resolve(new FileParseExecutionScope(7L,21L,100L),changed,SOURCE_SCHEMA,repository)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void businessNumbersAreNotReinterpretedAsArtifactIdentities() {
        var repo=mock(FileParseArtifactRepository.class);
        assertThat(FileParseRemoteToolInputs.resolve(new FileParseExecutionScope(7L,21L,100L),new FileParseToolInput(Map.of("businessId",31,"business",Map.of("artifactId","31","checksumSha256","a".repeat(64))),Map.of(),List.of()),io.saasforge.common.json.JsonContractSupport.strictMapper().readTree("{\"type\":\"object\",\"properties\":{},\"additionalProperties\":true}"),repo)).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(repo);
    }
}
