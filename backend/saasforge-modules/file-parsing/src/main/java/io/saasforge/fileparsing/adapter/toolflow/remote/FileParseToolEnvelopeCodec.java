package io.saasforge.fileparsing.adapter.toolflow.remote;

import io.saasforge.common.id.InternalIdStrings;
import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolCompletion;
import io.saasforge.fileparsing.core.toolflow.remote.FileParseToolInvocation;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Strict Tool-v1 codec; identity conversion never walks or rewrites arbitrary Tool values/parameters. */
public final class FileParseToolEnvelopeCodec {
    private final ObjectMapper json;
    private static final Set<String> IDS=Set.of("flowRunId","nodeId","attemptId","parentJobId","jobId","stageReceiptId");
    private static final Set<String> OWNER_IDS=Set.of("requestId","unitId","originalRootUnitId","runId","runCaseId","projectionGroupId");
    public FileParseToolEnvelopeCodec(ObjectMapper json){this.json=JsonContractSupport.strictCopy(json);}
    public FileParseToolCompletion readToolCompletion(String source) {
        try {
            var tree=bounded(source);wire(tree,false);
            return JsonContractSupport.readContract(tree,FileParseToolCompletion.class);
        } catch(RuntimeException rejected){throw new IllegalArgumentException("Invalid remote Tool completion contract");}
    }
    public FileParseToolInvocation readToolInvocation(String source) {
        try {var tree=bounded(source);wire(tree,false);return JsonContractSupport.readContract(tree,FileParseToolInvocation.class);}
        catch(RuntimeException rejected){throw new IllegalArgumentException("Invalid remote Tool invocation contract");}
    }
    public String writeToolCompletion(FileParseToolCompletion completion){return write(completion);}
    public String writeToolInvocation(FileParseToolInvocation invocation){return write(invocation);}
    private String write(Object value) {
        ObjectNode tree=json.valueToTree(value);wire(tree,true);
        return JsonContractSupport.canonicalJson(FileParseFlowContracts.json(tree,1048576));
    }
    private JsonNode bounded(String source) {
        if(source==null || source.length()>1048576 || source.getBytes(java.nio.charset.StandardCharsets.UTF_8).length>1048576)
            throw new IllegalArgumentException("remote Tool envelope budget exceeded");
        var tree=FileParseFlowContracts.json(json.readTree(source),1048576);
        if(!tree.isObject() || !FileParseToolInvocation.VERSION.equals(tree.path("contractVersion").asString()))throw new IllegalArgumentException("unsupported remote Tool version");
        return tree;
    }
    private static void wire(JsonNode tree,boolean encode) {
        identity(tree.path("identity"),encode);
        numbers(tree.path("identity"),Set.of("ownerGeneration","flowGeneration","rootSupervisionGeneration"),encode);
        if(tree.path("limits").isObject())numbers(tree.path("limits"),Set.of("maximumBytes","timeoutSeconds"),encode);
        for(var input:tree.path("inputs"))numbers(input,Set.of("sizeBytes"),encode);
        for(var output:tree.path("outputs")) {
            if(output.has("artifact"))numbers(output.path("artifact"),Set.of("sizeBytes"),encode);
            else numbers(output,Set.of("maximumBytes"),encode);
        }
    }
    private static void numbers(JsonNode node,Set<String> fields,boolean encode) {
        for(String field:fields)if(node.hasNonNull(field)) {
            var value=node.path(field);
            if(encode && value.isIntegralNumber())((ObjectNode)node).put(field,value.asString());
            else if(!value.isString())throw new IllegalArgumentException("remote long values require strings");
            var text=node.path(field).asString();
            if(!text.matches("0|[1-9][0-9]{0,18}"))throw new IllegalArgumentException("invalid remote integer value");
            long parsed=Long.parseLong(text);
            if(!encode)((ObjectNode)node).put(field,parsed);
        }
    }
    private static void identity(JsonNode value,boolean encode) {
        if(!value.isObject())throw new IllegalArgumentException("remote identity required");
        fields(value,IDS,encode);var owner=value.path("owner");fields(owner,OWNER_IDS,encode);
        fields(owner.path("scope"),Set.of("tenantId","sourceAppId"),encode);fields(value.path("nativeReference"),Set.of("id"),encode);
    }
    private static void fields(JsonNode node,Set<String> fields,boolean encode) {
        if(!node.isObject())throw new IllegalArgumentException("remote owner identity required");
        for(String field:fields)if(node.hasNonNull(field)) {
            var value=node.path(field);
            if(encode && value.isIntegralNumber())((ObjectNode)node).put(field,value.asString());
            else if(!value.isString())throw new IllegalArgumentException("remote IDs require strings");
            Long id=InternalIdStrings.requirePositive(node.path(field).asString());
            if(!encode)((ObjectNode)node).put(field,id);
        }
    }
}
