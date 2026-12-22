package io.saasforge.fileparsing.adapter.toolflow.extract;

import io.saasforge.fileparsing.core.toolflow.schema.FileParseToolSchemas;
import tools.jackson.databind.JsonNode;
import java.util.Map;
import java.util.Set;

public final class FileParseExtractionToolSchemas {
    private FileParseExtractionToolSchemas() { }
    public static JsonNode target() {
        var side=FileParseToolSchemas.string(9); side.putArray("enum").add("BASELINE").add("CANDIDATE");
        return FileParseToolSchemas.alternatives("GROUP_REF",java.util.List.of(
                FileParseToolSchemas.object(Map.of("groupId",FileParseToolSchemas.id(),"profileVersionId",FileParseToolSchemas.id(),"rootCode",FileParseToolSchemas.string(160)),
                        Set.of("groupId","profileVersionId","rootCode")),
                FileParseToolSchemas.object(Map.of("debugRunId",FileParseToolSchemas.id(),"runCaseId",FileParseToolSchemas.id(),"side",side,
                        "rootCode",FileParseToolSchemas.string(160),"targetDigest",FileParseToolSchemas.hash()),
                        Set.of("debugRunId","runCaseId","side","rootCode","targetDigest")), standaloneTarget()));
    }
    public static tools.jackson.databind.node.ObjectNode standaloneTarget() {
        return FileParseToolSchemas.object(Map.of("toolDebugSessionId",FileParseToolSchemas.id(),"toolDebugRunId",FileParseToolSchemas.id(),
                "rootCode",FileParseToolSchemas.string(160),"targetDigest",FileParseToolSchemas.hash()),
                Set.of("toolDebugSessionId","toolDebugRunId","rootCode","targetDigest"));
    }
    public static tools.jackson.databind.node.ObjectNode standaloneArtifact() {
        return FileParseToolSchemas.object(Map.of("toolDebugArtifactId",FileParseToolSchemas.id(),"checksumSha256",FileParseToolSchemas.hash()),Set.of("toolDebugArtifactId","checksumSha256"));
    }
    public static JsonNode page() {
        return FileParseToolSchemas.object(Map.of("itemKey",FileParseToolSchemas.string(256),"order",FileParseToolSchemas.integer(0,9999),
                "pageIndex",FileParseToolSchemas.integer(0,9999),"source",FileParseToolSchemas.artifact(),"target",target(),
                "sourceAnchor",FileParseToolSchemas.alternatives("ARTIFACT_REF",java.util.List.of(
                        FileParseToolSchemas.object(Map.of("artifactId",FileParseToolSchemas.id(),"checksumSha256",FileParseToolSchemas.hash()),Set.of("artifactId","checksumSha256")),standaloneArtifact())),
                "nativeText",FileParseToolSchemas.artifact(),"nativeTextLength",FileParseToolSchemas.integer(0,67108864)),
                Set.of("itemKey","order","pageIndex","source","target")).put("x-flow-port","PAGE_REF");
    }
    public static JsonNode input() {return FileParseToolSchemas.object(Map.of("page",page()),Set.of("page"));}
    public static JsonNode nativeInput() {return FileParseToolSchemas.object(Map.of("page",page(),"source",FileParseToolSchemas.artifact()),Set.of("page"));}
    public static JsonNode result() {
        return FileParseToolSchemas.object(Map.of("page",page(),"candidate",FileParseToolSchemas.jsonObject(),"raw",FileParseToolSchemas.artifact(),
                "extracted",FileParseToolSchemas.artifact(),"projectionDigest",FileParseToolSchemas.hash(),
                "fieldEvidence",FileParseToolSchemas.array(FileParseToolSchemas.jsonObject(),10000,null)),
                Set.of("page","candidate","raw","extracted","projectionDigest","fieldEvidence"));
    }
    public static JsonNode parameters(boolean profile,boolean layout) {
        var fields=new java.util.LinkedHashMap<String,JsonNode>();var required=new java.util.LinkedHashSet<String>();
        if(profile) {
            fields.put("executionProfile",FileParseToolSchemas.object(Map.of("code",FileParseToolSchemas.string(128),"version",FileParseToolSchemas.string(64)),Set.of("code","version")));
            required.add("executionProfile");
        }
        if(layout) {fields.put("layoutRules",FileParseToolSchemas.jsonObject());required.add("layoutRules");}
        return FileParseToolSchemas.object(fields,required);
    }
    public static JsonNode collection() {
        var row=FileParseToolSchemas.object(Map.of("itemKey",FileParseToolSchemas.string(256),"order",FileParseToolSchemas.integer(0,9999),
                "outcome",FileParseToolSchemas.string(32),"value",result(),"errorRef",FileParseToolSchemas.string(128)),Set.of("itemKey","order","outcome"));
        var formal=FileParseToolSchemas.object(Map.of("collectionDigest",FileParseToolSchemas.hash(),"items",FileParseToolSchemas.array(row,10000,"OUTCOME_COLLECTION")),Set.of("collectionDigest","items"));
        var testRow=FileParseToolSchemas.object(Map.of("itemKey",FileParseToolSchemas.string(256),"order",FileParseToolSchemas.integer(0,9999),
                "sourcePointer",FileParseToolSchemas.string(128),"candidate",FileParseToolSchemas.jsonObject()),Set.of("itemKey","order","sourcePointer","candidate"));
        var kind=FileParseToolSchemas.string(32).put("const","TOOL_DEBUG_TEST_INPUT");
        var standalone=FileParseToolSchemas.object(Map.of("inputKind",kind,"collectionDigest",FileParseToolSchemas.hash(),"source",standaloneArtifact(),
                "target",standaloneTarget(),"testInputs",FileParseToolSchemas.array(testRow,10000,null)),
                Set.of("inputKind","collectionDigest","source","target","testInputs"));
        return FileParseToolSchemas.alternatives("JSON",java.util.List.of(formal,standalone));
    }
}
