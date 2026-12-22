package io.saasforge.fileparsing.application.debug;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.adapter.toolflow.extract.CollectPagesTool;
import io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseDebugFlowCollectionTest {
    static final tools.jackson.databind.json.JsonMapper JSON=JsonContractSupport.strictMapper();
    static final String HASH="a".repeat(64);
    @Test void derivedPagesKeepDebugManifestIdentitiesAndAttributeTheOriginalSourceOnlyOnce() {
        var pages=List.of(page(0,true),page(1,true));
        var rows=java.util.stream.IntStream.range(0,2).mapToObj(index -> Map.of("itemKey","page-"+index,"order",index,"outcome","SUCCEEDED",
                "value",Map.of("page",pages.get(index),"candidate",Map.of("text","page "+index),"raw",Map.of("debugTechnicalFileId",Long.toString(1001L+index),"checksumSha256",HASH),
                        "extracted",Map.of("debugTechnicalFileId",Long.toString(2001L+index),"checksumSha256",HASH),"projectionDigest",HASH,"fieldEvidence",List.of()))).toList();
        var collection=JSON.valueToTree(Map.of("collectionDigest",HASH,"items",rows));
        var manifest=java.util.stream.IntStream.range(0,2).mapToObj(index -> new FileParseFlowRuntimeRecords.ManifestItem(3001L+index,new FileParseFlowScope(7L,10L),100L,101L,
                "page-"+index,index,FileParseFlowRuntimeRecords.SourceKind.DEBUG_TECHNICAL_FILE,901L+index,HASH,HASH,
                new FileParseFlowRuntimeRecords.Payload(JSON.valueToTree(pages.get(index)),262144),Instant.parse("2026-10-31T00:00:00Z"),"actual-loop-fixture")).toList();
        assertThatCode(() -> FileParseFlowCollectionProofs.requireCompleteManifest(manifest,collection)).doesNotThrowAnyException();
        var result=new CollectPagesTool().execute(new FileParseToolInput(Map.of("pages",collection),Map.of(),List.of()),new FileParseToolExecutionContext.Pure());
        assertThat(result.value().path("sourceArtifactIds")).isEqualTo(JSON.valueToTree(List.of("401")));
        var forged=new FileParseFlowRuntimeRecords.ManifestItem(3001L,manifest.getFirst().scope(),100L,101L,"page-0",0,FileParseFlowRuntimeRecords.SourceKind.ARTIFACT,
                901L,HASH,HASH,manifest.getFirst().inputPayload(),manifest.getFirst().frozenAt(),"actual-loop-fixture");
        assertThatThrownBy(() -> FileParseFlowCollectionProofs.requireCompleteManifest(List.of(forged,manifest.get(1)),collection)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void derivedReferenceCannotBeSilentlyReturnedAsAnOriginalSourceWhenItsAnchorIsMissing() {
        var page=page(0,false);var collection=JSON.valueToTree(Map.of("collectionDigest",HASH,"items",List.of(Map.of("itemKey","page-0","order",0,"outcome","SUCCEEDED",
                "value",Map.of("page",page,"candidate",Map.of(),"raw",Map.of("debugTechnicalFileId","1001","checksumSha256",HASH),
                        "extracted",Map.of("debugTechnicalFileId","2001","checksumSha256",HASH),"projectionDigest",HASH,"fieldEvidence",List.of())))));
        assertThatThrownBy(() -> new CollectPagesTool().execute(new FileParseToolInput(Map.of("pages",collection),Map.of(),List.of()),new FileParseToolExecutionContext.Pure()))
                .isInstanceOf(IllegalArgumentException.class);
    }
    private static Map<String,Object> page(int order,boolean anchor) {
        var result=new java.util.LinkedHashMap<String,Object>();result.put("itemKey","page-"+order);result.put("order",order);result.put("pageIndex",order);result.put("nativeTextLength",0);
        result.put("source",Map.of("debugTechnicalFileId",Long.toString(901L+order),"checksumSha256",HASH));
        result.put("target",Map.of("debugRunId","800","runCaseId","802","side","CANDIDATE","rootCode","root","targetDigest",HASH));
        if(anchor)result.put("sourceAnchor",Map.of("artifactId","401","checksumSha256",HASH));return result;
    }
}
