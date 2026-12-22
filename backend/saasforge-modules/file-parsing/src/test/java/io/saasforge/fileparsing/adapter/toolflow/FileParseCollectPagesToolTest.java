package io.saasforge.fileparsing.adapter.toolflow;

import io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Pure collector contract, not a substitute for persisted owner/native provenance qualification. */
class FileParseCollectPagesToolTest {
    private static final JsonMapper JSON=new JsonMapper();
    private static final String HASH="a".repeat(64);
    private static Map<String,Object> page(int order,String profile) {
        return Map.of("itemKey","page:"+(31+order),"order",order,"pageIndex",order,"source",Map.of("artifactId",""+(31+order),"checksumSha256",HASH),
                "target",Map.of("groupId","41","profileVersionId",profile,"rootCode","root"),"nativeTextLength",0);
    }
    private static JsonNode collection(boolean reverse) {
        var result=JSON.createObjectNode().put("collectionDigest",HASH);var items=result.putArray("items");
        for(int order:reverse?new int[]{1,0}:new int[]{0,1}) {
            var row=items.addObject().put("itemKey","page:"+(31+order)).put("order",order).put("outcome","SUCCEEDED");
            var value=row.putObject("value");value.set("page",JSON.valueToTree(page(order,"51")));value.putObject("candidate").put("text","page-"+order);
            value.putObject("raw").put("artifactId",""+(61+order)).put("checksumSha256",HASH);
            value.putObject("extracted").put("artifactId",""+(71+order)).put("checksumSha256",HASH);value.put("projectionDigest",HASH);value.putArray("fieldEvidence");
        }
        return result;
    }
    private static List<FileParseFlowRuntimeRecords.ManifestItem> manifest() {
        return java.util.stream.IntStream.range(0,2).mapToObj(order -> new FileParseFlowRuntimeRecords.ManifestItem(101L+order,new FileParseFlowScope(7L,10L),11L,12L,
                "page:"+(31+order),order,FileParseFlowRuntimeRecords.SourceKind.ARTIFACT,31L+order,HASH,HASH,
                new FileParseFlowRuntimeRecords.Payload(JSON.valueToTree(Map.of("page",page(order,"51"))),262144),Instant.parse("2026-10-31T00:00:00Z"),"async-job:901")).toList();
    }
    private static FileParseToolInput input(JsonNode collection) {return new FileParseToolInput(Map.of("pages",JSON.convertValue(collection,Object.class)),Map.of(),List.of());}
    @Test void reverseCompletionStillCollectsInTheFrozenPageOrder() {
        var value=collection(true);CollectPagesTool.requireCompleteManifest(manifest(),value);
        var result=new CollectPagesTool().execute(input(value),new FileParseToolExecutionContext.Pure());
        assertThat(result.value().path("extractedCandidate").path("pages").get(0).path("text").asString()).isEqualTo("page-0");
        assertThat(result.value().path("extractedCandidate").path("pages").get(1).path("text").asString()).isEqualTo("page-1");
    }
    @Test void missingOrDuplicatedPagesCannotSatisfyTheFrozenManifest() {
        var missing=collection(false);((tools.jackson.databind.node.ArrayNode)missing.path("items")).remove(1);
        assertThatThrownBy(() -> CollectPagesTool.requireCompleteManifest(manifest(),missing)).isInstanceOf(IllegalArgumentException.class);
        var duplicate=collection(false);((tools.jackson.databind.node.ArrayNode)duplicate.path("items")).set(1,duplicate.path("items").get(0).deepCopy());
        assertThatThrownBy(() -> CollectPagesTool.requireCompleteManifest(manifest(),duplicate)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void anotherTargetsResultCannotReplaceARequiredPage() {
        var value=collection(false);((tools.jackson.databind.node.ObjectNode)value.path("items").get(1).path("value")).set("page",JSON.valueToTree(page(1,"52")));
        assertThatThrownBy(() -> CollectPagesTool.requireCompleteManifest(manifest(),value)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CollectPagesTool().execute(input(value),new FileParseToolExecutionContext.Pure())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void aFailedPageNeverBecomesAnEmptySuccessfulPage() {
        var value=collection(false);((tools.jackson.databind.node.ObjectNode)value.path("items").get(0)).put("outcome","KNOWN_FAILED").remove("value");
        assertThatThrownBy(() -> CollectPagesTool.requireCompleteManifest(manifest(),value)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CollectPagesTool().execute(input(value),new FileParseToolExecutionContext.Pure())).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void standaloneTestInputsUseOrderedCandidatesWithoutCreatingExtractionFactsOrProductionIds() {
        var collection=JSON.createObjectNode().put("inputKind","TOOL_DEBUG_TEST_INPUT");
        collection.putObject("source").put("toolDebugArtifactId","301").put("checksumSha256",HASH);
        collection.putObject("target").put("toolDebugSessionId","201").put("toolDebugRunId","101").put("rootCode","tool-debug-input").put("targetDigest",HASH);
        var rows=collection.putArray("testInputs");
        rows.addObject().put("itemKey","tool-debug-page:00000").put("order",0).put("sourcePointer","/candidates/0").putObject("candidate").put("text","first");
        rows.addObject().put("itemKey","tool-debug-page:00001").put("order",1).put("sourcePointer","/candidates/1").putObject("candidate").put("text","second");
        collection.put("collectionDigest",io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(collection));
        org.assertj.core.api.Assertions.assertThatCode(()->new CollectPagesTool().execute(input(collection),new FileParseToolExecutionContext.Pure())).doesNotThrowAnyException();
        var result=new CollectPagesTool().execute(input(collection),new FileParseToolExecutionContext.Pure()).value();
        assertThat(result.at("/extractedCandidate/pages/0/text").asString()).isEqualTo("first");
        assertThat(result.at("/extractedCandidate/pages/1/text").asString()).isEqualTo("second");
        assertThat(result.path("sourceArtifactIds")).isEmpty();
        assertThatThrownBy(()->CollectPagesTool.requireCompleteManifest(manifest(),collection)).isInstanceOf(IllegalArgumentException.class);
        var forged=collection.deepCopy();((tools.jackson.databind.node.ObjectNode)forged.at("/testInputs/0/candidate")).put("text","changed");
        assertThatThrownBy(()->new CollectPagesTool().execute(input(forged),new FileParseToolExecutionContext.Pure())).isInstanceOf(IllegalArgumentException.class);
    }
}
