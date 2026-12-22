package io.saasforge.fileparsing.application.toolflow.runtime;

import io.saasforge.common.json.JsonContractSupport;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseValueBinding;
import io.saasforge.fileparsing.core.toolflow.definition.FileParseFlowValueResolver;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRuntimeRecords;
import tools.jackson.databind.JsonNode;
import java.util.LinkedHashMap;
import java.util.Map;

/** Lexical, immutable input views; a missing value and JSON null have different meanings. */
final class FileParseFlowBindings {
    record LoopValue(String key,int order,JsonNode value) { }
    record Environment(JsonNode stageInput,Map<String,FileParseFlowRuntimeRecords.NodeFact> visible,LinkedHashMap<String,LoopValue> loops)
            implements FileParseFlowValueResolver.Inputs {
        Environment { visible=Map.copyOf(visible);loops=new LinkedHashMap<>(loops); }
        Environment with(String id,FileParseFlowRuntimeRecords.NodeFact fact) {
            var next=new LinkedHashMap<>(visible);next.put(id,fact);return new Environment(stageInput,next,loops);
        }
        Environment item(String loop,FileParseFlowRuntimeRecords.ManifestItem item) {
            var next=new LinkedHashMap<>(loops);next.put(loop,new LoopValue(item.itemKey(),item.stableOrder(),item.inputPayload().json()));
            return new Environment(stageInput,visible,next);
        }
        Map<String,String> itemKeys() { var result=new LinkedHashMap<String,String>();loops.forEach((id,item) -> result.put(id,item.key()));return result; }
        @Override public JsonNode nodeOutput(String id) {
            var fact=visible.get(id);return fact==null || fact.output()==null?null:fact.output().json();
        }
        @Override public JsonNode item(String loop) {
            var selected=loop==null?(loops.isEmpty()?null:loops.lastEntry().getValue()):loops.get(loop);
            return selected==null?null:selected.value();
        }
        String digest() {
            var outputs=new LinkedHashMap<String,String>();visible.forEach((id,fact) -> outputs.put(id,fact.node().resultDigest()));
            return CanonicalJson.sha256Hex(JsonContractSupport.strictMapper().valueToTree(Map.of("stage",CanonicalJson.sha256Hex(stageInput),"outputs",outputs,"items",itemKeys())));
        }
    }
    interface Evaluations extends FileParseFlowValueResolver.Evaluations { }
    JsonNode resolve(FileParseValueBinding binding,String slot,String nodeKey,Environment env,Evaluations evaluations) {
        return new FileParseFlowValueResolver().resolve(binding,slot,nodeKey,env,evaluations);
    }
}
