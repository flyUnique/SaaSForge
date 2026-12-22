package io.saasforge.fileparsing.core.toolflow.schema;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.Map;
import java.util.Set;

/** Shared closed JSON port construction; these tags carry provenance rather than granting it. */
public final class FileParseToolSchemas {
    private static final JsonMapper JSON=new JsonMapper();
    private FileParseToolSchemas() { }
    public static ObjectNode object(Map<String,JsonNode> properties,Set<String> required) {
        var value=JSON.createObjectNode().put("type","object");var fields=value.putObject("properties");
        properties.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> fields.set(entry.getKey(),entry.getValue()));
        var keys=value.putArray("required");required.stream().sorted().forEach(keys::add);value.put("additionalProperties",false);return value;
    }
    public static ObjectNode integer(long minimum,long maximum) {return JSON.createObjectNode().put("type","integer").put("minimum",minimum).put("maximum",maximum);}
    public static ObjectNode string(int maximum) {return JSON.createObjectNode().put("type","string").put("maxLength",maximum);}
    public static ObjectNode id() {return string(19).put("pattern","^[1-9][0-9]{0,18}$");}
    public static ObjectNode hash() {return string(64).put("minLength",64).put("pattern","^[a-f0-9]{64}$");}
    public static ObjectNode artifact() {
        return alternatives("ARTIFACT_REF",java.util.List.of(
                object(Map.of("artifactId",id(),"checksumSha256",hash()),Set.of("artifactId","checksumSha256")),
                object(Map.of("debugTechnicalFileId",id(),"checksumSha256",hash()),Set.of("debugTechnicalFileId","checksumSha256")),
                object(Map.of("toolDebugArtifactId",id(),"checksumSha256",hash()),Set.of("toolDebugArtifactId","checksumSha256"))));
    }
    /** Closed identity variants; mixed identities and an empty identity are rejected by JSON Schema itself. */
    public static ObjectNode alternatives(String port,java.util.List<ObjectNode> variants) {
        if (variants.size()<2 || variants.size()>4) throw new IllegalArgumentException("bounded closed reference variants required");
        var properties=new java.util.LinkedHashMap<String,JsonNode>(); var required=new java.util.LinkedHashSet<String>();
        variants.getFirst().path("required").forEach(value -> required.add(value.asString()));
        for (var variant:variants) {
            var keys=new java.util.HashSet<String>(); variant.path("required").forEach(value -> keys.add(value.asString())); required.retainAll(keys);
            for (var field:variant.path("properties").properties()) {
                var previous=properties.putIfAbsent(field.getKey(),field.getValue());
                if (previous!=null && !previous.equals(field.getValue())) throw new IllegalArgumentException("reference variants disagree on a field type");
            }
        }
        var result=object(properties,required).put("x-flow-port",port); var choices=result.putArray("oneOf"); variants.forEach(choices::add); return result;
    }
    public static ObjectNode array(JsonNode items,int maximum,String port) {
        var value=JSON.createObjectNode().put("type","array").put("maxItems",maximum);value.set("items",items);if(port!=null)value.put("x-flow-port",port);return value;
    }
    public static ObjectNode jsonObject() {var value=JSON.createObjectNode().put("type","object").put("additionalProperties",true);value.putObject("properties");return value;}
    public static ObjectNode empty() {return object(Map.of(),Set.of());}
}
