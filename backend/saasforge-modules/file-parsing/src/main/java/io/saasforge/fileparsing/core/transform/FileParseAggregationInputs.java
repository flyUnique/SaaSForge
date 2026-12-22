package io.saasforge.fileparsing.core.transform;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Shared native collectAt preparation; candidates retain their actual roots and source references. */
public final class FileParseAggregationInputs {
    private FileParseAggregationInputs() { }
    public record Prepared(List<FileParseProjectionInput.Candidate> candidates,List<FileParseTransformEngine.Trace> traces) {
        public Prepared { candidates=List.copyOf(candidates);traces=List.copyOf(traces); }
    }
    public static Prepared prepare(List<FileParseProjectionInput.Candidate> candidates,ObjectNode rules,ObjectMapper json) {
        if(!rules.has("collectAt"))return new Prepared(candidates,List.of());
        var pointer=rules.path("collectAt");
        if(!pointer.isString() || !pointer.asString().startsWith("/") || pointer.asString().matches(".*~(?![01]).*"))
            throw new IllegalArgumentException("aggregate collectAt must be an explicit non-root JSON pointer");
        var values=new ArrayList<FileParseProjectionInput.Candidate>();var traces=new ArrayList<FileParseTransformEngine.Trace>();
        for(var candidate:candidates) {
            var collection=json.createArrayNode().add(candidate.value());var wrapper=json.createObjectNode();
            TransformRules.set(wrapper,pointer.asString(),collection);
            values.add(new FileParseProjectionInput.Candidate(candidate.rootCode(),candidate.sourceRefs(),wrapper));
            traces.add(new FileParseTransformEngine.Trace("/candidate",pointer.asString(),"aggregate.collectAt",rules.path("version").asString(),
                    FileParseTransformEngine.Operation.COLLECT,candidate.sourceRefs(),candidate.value(),collection));
        }
        return new Prepared(values,traces);
    }
}
