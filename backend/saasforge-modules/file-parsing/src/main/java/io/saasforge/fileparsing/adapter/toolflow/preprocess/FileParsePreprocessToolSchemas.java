package io.saasforge.fileparsing.adapter.toolflow.preprocess;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.Map;
import java.util.Set;

/** Closed port shapes; native references are tagged so constants/EVAL cannot manufacture artifact identities. */
final class FileParsePreprocessToolSchemas {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private FileParsePreprocessToolSchemas() { }
    static ObjectNode object(Map<String,JsonNode> properties,Set<String> required) {
        return io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.object(properties,required);
    }
    static JsonNode number(long minimum,long maximum) {return io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.integer(minimum,maximum);}
    static JsonNode artifact() {
        return io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas.artifact();
    }
    static JsonNode page() {return object(Map.of("pageIndex",number(0,9999)),Set.of("pageIndex")).put("x-flow-port","PAGE_REF");}
    static JsonNode source() {return object(Map.of("source",artifact()),Set.of("source"));}
    static JsonNode pageSource(boolean required) {return object(Map.of("source",artifact(),"page",page()),required?Set.of("source","page"):Set.of("source"));}
    static JsonNode regionSource() {
        var region=object(Map.of("regionId",JSON.readTree("{\"type\":\"string\",\"pattern\":\"^[1-9][0-9]{0,18}$\",\"maxLength\":19}")),Set.of("regionId")).put("x-flow-port","REGION_REF");
        return object(Map.of("source",artifact(),"region",region),Set.of("source"));
    }
    static JsonNode cropParameters() {
        var unit=JSON.readTree("{\"type\":\"number\",\"minimum\":0,\"maximum\":1}");
        var rectangle=object(Map.of("x",unit,"y",unit,"width",unit,"height",unit),Set.of("x","y","width","height"));
        var code=JSON.readTree("{\"type\":\"string\",\"pattern\":\"^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$\",\"maxLength\":128}");
        return object(Map.of("maxOutputBytes",number(1,67108864),"rectangle",rectangle,"regionCode",code),Set.of());
    }
    static JsonNode memberSource() {return object(Map.of("source",artifact(),"memberOrder",number(0,9999)),Set.of("source","memberOrder"));}
    static JsonNode empty() {return object(Map.of(),Set.of());}
    static JsonNode artifactOutput() {return object(Map.of("artifact",artifact()),Set.of("artifact"));}
    static JsonNode textOutput() {return object(Map.of("artifact",artifact(),"textLength",number(0,67108864)),Set.of("artifact","textLength"));}
    static JsonNode inspectionOutput() {
        var pages=JSON.createObjectNode();pages.put("type","array");pages.put("x-flow-port","PAGE_MANIFEST");pages.put("minItems",1);pages.put("maxItems",10000);pages.set("items",page());
        return object(Map.of("source",artifact(),"pageCount",number(1,10000),"pages",pages),Set.of("source","pageCount","pages"));
    }
    static JsonNode renderParameters() {return object(Map.of("dpi",number(1,600),"maxPages",number(1,10000),"maxPixels",number(1,100000000),
            "maxOutputBytes",number(1,67108864),"timeoutSeconds",number(1,300)),Set.of());}
    static JsonNode imageParameters() {
        var unit=JSON.readTree("{\"type\":\"number\",\"minimum\":0,\"maximum\":1}");
        var hsv=object(Map.of("hueMin",unit,"hueMax",unit,"saturationMin",unit,"valueMin",unit),Set.of());
        var enhancement=object(Map.of("contrast",JSON.readTree("{\"type\":\"number\",\"minimum\":0.5,\"maximum\":2}"),"sharpen",unit,
                "denoise",JSON.readTree("{\"type\":\"boolean\"}"),"removeHsv",hsv),Set.of());
        return object(Map.of("maxWidth",number(1,16384),"maxHeight",number(1,16384),"maxPixels",number(1,40000000),
                "maxSourcePixels",number(1,100000000),"maxOutputBytes",number(1,67108864),"enhancement",enhancement),Set.of());
    }
    static JsonNode archiveParameters() {
        var types=JSON.readTree("{\"type\":\"array\",\"minItems\":1,\"maxItems\":32,\"items\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":128}}");
        return object(Map.of("allowedContentTypes",types,"maxMembers",number(1,10000),"maxMemberBytes",number(1,67108864),
                "maxTotalBytes",number(1,536870912),"maxDepth",number(0,0)),Set.of());
    }
}
