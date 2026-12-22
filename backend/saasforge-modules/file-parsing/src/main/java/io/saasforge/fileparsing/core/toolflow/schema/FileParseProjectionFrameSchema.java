package io.saasforge.fileparsing.core.toolflow.schema;

import tools.jackson.databind.JsonNode;
import java.util.Map;
import java.util.Set;

/** Shared immutable source/candidate/problem/trace frame used by Stage and quality projection contracts. */
public final class FileParseProjectionFrameSchema {
    private FileParseProjectionFrameSchema() { }
    public static JsonNode projection() {
        var refs = FileParseToolSchemas.array(FileParseToolSchemas.string(40).put("pattern", "^(artifact|tool-debug-artifact):[1-9][0-9]{0,18}$"), 10000, null);
        var candidate = FileParseToolSchemas.object(Map.of("rootCode", FileParseToolSchemas.string(160), "sourceRefs", refs,
                "value", FileParseToolSchemas.jsonObject()), Set.of("rootCode", "sourceRefs", "value"));
        var rootCodes=FileParseToolSchemas.array(FileParseToolSchemas.string(160),4096,null);
        var artifacts=FileParseToolSchemas.array(FileParseToolSchemas.artifact(),10000,null);
        var production=FileParseToolSchemas.object(Map.of("groupId",FileParseToolSchemas.id(),"rootCodes",rootCodes,"artifacts",artifacts),Set.of("groupId","rootCodes","artifacts"));
        var side=FileParseToolSchemas.string(9);side.putArray("enum").add("BASELINE").add("CANDIDATE");
        var debug=FileParseToolSchemas.object(Map.of("debugRunId",FileParseToolSchemas.id(),"runCaseId",FileParseToolSchemas.id(),"side",side,
                "rootCode",FileParseToolSchemas.string(160),"targetDigest",FileParseToolSchemas.hash(),
                "debugSource",FileParseToolSchemas.object(Map.of("artifactId",FileParseToolSchemas.id(),"checksumSha256",FileParseToolSchemas.hash()),Set.of("artifactId","checksumSha256")).put("x-flow-port","ARTIFACT_REF"),
                "rootCodes",rootCodes,"artifacts",artifacts),Set.of("debugRunId","runCaseId","side","rootCode","targetDigest","debugSource","rootCodes","artifacts"));
        var standalone=FileParseToolSchemas.object(Map.of("toolDebugSessionId",FileParseToolSchemas.id(),"toolDebugRunId",FileParseToolSchemas.id(),
                "targetDigest",FileParseToolSchemas.hash(),"rootCodes",rootCodes,"artifacts",artifacts),
                Set.of("toolDebugSessionId","toolDebugRunId","targetDigest","rootCodes","artifacts"));
        var source=FileParseToolSchemas.alternatives("GROUP_REF",java.util.List.of(production,debug,standalone));
        var problemSource = FileParseToolSchemas.object(Map.of("problemIndex", FileParseToolSchemas.integer(0, 9999),
                "problemDigest", FileParseToolSchemas.hash(), "rootCode", FileParseToolSchemas.string(160)), Set.of("problemIndex", "problemDigest", "rootCode"));
        return FileParseToolSchemas.object(Map.of("source", source,
                "candidates", FileParseToolSchemas.array(candidate, 4096, null),
                "retainedProblems", FileParseToolSchemas.array(FileParseToolSchemas.jsonObject(), 10000, null),
                "problemSources", FileParseToolSchemas.array(problemSource, 10000, null),
                "transformations", FileParseToolSchemas.array(FileParseToolSchemas.jsonObject(), 10000, null),
                "executions", FileParseToolSchemas.array(FileParseToolSchemas.jsonObject(), 10000, null)),
                Set.of("source", "candidates", "retainedProblems", "transformations", "executions")).put("x-flow-port", "GROUP_REF");
    }

    /** Owner namespaces are semantic checks in addition to the closed shape. */
    public static void requireSourceOwnership(JsonNode frame) {
        var source=frame.path("source");boolean standalone=source.has("toolDebugRunId");
        var roots=new java.util.HashSet<String>();source.path("rootCodes").forEach(value->roots.add(value.asString()));
        var refs=new java.util.HashSet<String>();
        for(var artifact:source.path("artifacts")) {
            boolean isStandalone=artifact.has("toolDebugArtifactId");
            if (isStandalone!=standalone) throw new IllegalArgumentException("FLOW_PROJECTION_SOURCE_OWNER_MISMATCH");
            if(isStandalone && !refs.add("tool-debug-artifact:"+artifact.path("toolDebugArtifactId").asString()))
                throw new IllegalArgumentException("FLOW_PROJECTION_SOURCE_ARTIFACT_DUPLICATE");
        }
        for(var candidate:frame.path("candidates")) {
            if(standalone && !roots.contains(candidate.path("rootCode").asString()))
                throw new IllegalArgumentException("FLOW_PROJECTION_SOURCE_MISMATCH");
            for(var reference:candidate.path("sourceRefs")) {
                boolean isStandalone=reference.asString().startsWith("tool-debug-artifact:");
                if(isStandalone!=standalone || isStandalone && !refs.contains(reference.asString()))
                    throw new IllegalArgumentException("FLOW_PROJECTION_SOURCE_OWNER_MISMATCH");
            }
            if(standalone && candidate.path("sourceRefs").isEmpty())throw new IllegalArgumentException("FLOW_PROJECTION_SOURCE_MISMATCH");
        }
        if(standalone && (roots.isEmpty() || refs.isEmpty()))throw new IllegalArgumentException("FLOW_PROJECTION_SOURCE_MISMATCH");
    }
}
