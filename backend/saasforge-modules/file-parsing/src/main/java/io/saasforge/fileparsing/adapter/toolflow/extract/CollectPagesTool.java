package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import io.saasforge.fileparsing.core.debug.FileParseDebugRecords;
import io.saasforge.fileparsing.core.layout.FileParseSavedOcrProjection;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolInput;
import io.saasforge.fileparsing.core.toolflow.tool.FileParseToolResult;
import io.saasforge.fileparsing.core.transform.FileParseImplementationDigests;
import io.saasforge.fileparsing.port.toolflow.FileParseTool;
import io.saasforge.fileparsing.port.toolflow.FileParseToolExecutionContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pure assembly; trusted preparation and replay must first qualify the actual frozen manifest. */
public final class CollectPagesTool implements FileParseTool {
    private static final JsonMapper JSON=new JsonMapper();
    private final FileParseToolDescriptor descriptor=new FileParseToolDescriptor("candidate.collect-pages","1",io.saasforge.fileparsing.adapter.toolflow.FileParseBuiltinToolDigests.bind(
            FileParseImplementationDigests.of(CollectPagesTool.class,FileParseExtractionToolSchemas.class,FileParseToolSchemas.class,FileParseSavedOcrProjection.class,io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs.class)),
            Set.of(FileParseStageCode.EXTRACT),Set.of(FileParseExecutionTarget.IN_PROCESS),
            FileParseToolSchemas.object(Map.of("pages",FileParseExtractionToolSchemas.collection()),Set.of("pages")),FileParseToolSchemas.empty(),
            FileParseToolSchemas.object(Map.of("extractedCandidate",FileParseToolSchemas.jsonObject(),
                    "sourceArtifactIds",FileParseToolSchemas.array(FileParseToolSchemas.id(),10000,null)),Set.of("extractedCandidate","sourceArtifactIds")),
            FileParseToolDescriptor.EffectClass.PURE,new FileParseToolDescriptor.ResourceLimits(20971520,262144,1,1,1),Set.of(),
            FileParseToolDescriptor.ReplayContract.PURE_RECOMPUTE,Set.of(FileParseDebugRecords.Mode.PARSE_COMPARE,FileParseDebugRecords.Mode.RULE_REPLAY),Set.of(),"frozen-manifest-collection/v1",
            new FileParseToolDescriptor.RetryContract(Set.of(),1,false,false),Set.of());
    @Override public FileParseToolDescriptor descriptor() {return descriptor;}
    @Override public FileParseToolResult execute(FileParseToolInput input,FileParseToolExecutionContext context) {
        if(!(context instanceof FileParseToolExecutionContext.Pure))throw new IllegalArgumentException("FLOW_PURE_COLLECTION_CONTEXT_REQUIRED");
        var collection=JSON.valueToTree(input.values().get("pages"));
        new FileParseFlowPortSchema(FileParseExtractionToolSchemas.collection()).validateValue(collection);
        var candidates=new ArrayList<JsonNode>();var sourceIds=new java.util.LinkedHashSet<String>();
        if("TOOL_DEBUG_TEST_INPUT".equals(collection.path("inputKind").asString())) {
            var material=(tools.jackson.databind.node.ObjectNode)collection.deepCopy();String digest=material.remove("collectionDigest").asString();
            if(!io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(material).equals(digest))throw new IllegalArgumentException("TOOL_DEBUG_COLLECTION_DIGEST_INVALID");
            var keys=new java.util.HashSet<String>();var rows=collection.path("testInputs");
            if(rows.isEmpty())throw new IllegalArgumentException("TOOL_DEBUG_COLLECTION_EMPTY");
            for(int index=0;index<rows.size();index++) {
                var row=rows.get(index);String key=row.path("itemKey").asString();
                if(row.path("order").intValue()!=index || !keys.add(key) || !key.equals("tool-debug-page:"+String.format(java.util.Locale.ROOT,"%05d",index))
                        || !row.path("sourcePointer").asString().equals("/candidates/"+index))throw new IllegalArgumentException("TOOL_DEBUG_COLLECTION_ORDER_INVALID");
                candidates.add(row.path("candidate").deepCopy());
            }
        } else {
            var values=ordered(collection);JsonNode target=null;
            for(var row:values) {
                var page=row.path("value").path("page");var current=page.path("target");
                if(target!=null && !target.equals(current))throw new IllegalArgumentException("FLOW_COLLECTION_TARGET_MISMATCH");target=current;
                candidates.add(row.path("value").path("candidate").deepCopy());sourceIds.add(io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs.originalSourceAnchor(page).path("artifactId").asString());
            }
        }
        var result=JSON.createObjectNode();result.set("extractedCandidate",new FileParseSavedOcrProjection(JSON).group(candidates,false));
        result.set("sourceArtifactIds",JSON.valueToTree(List.copyOf(sourceIds)));return FileParseToolResult.success(result);
    }
    public static void requireCompleteManifest(List<FileParseFlowRuntimeRecords.ManifestItem> supplied,JsonNode collection) {
        io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs.requireCompleteManifest(supplied, collection);
    }
    private static List<JsonNode> ordered(JsonNode collection) {
        new FileParseFlowPortSchema(FileParseExtractionToolSchemas.collection()).validateValue(collection);
        return io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowCollectionProofs.ordered(collection);
    }
}
