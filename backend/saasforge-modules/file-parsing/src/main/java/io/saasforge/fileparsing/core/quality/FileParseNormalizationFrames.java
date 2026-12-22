package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPortSchema;
import io.saasforge.fileparsing.core.toolflow.schema.FileParseProjectionFrameSchema;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Shared immutable normalization boundary for native execution and independent initial receipt reads. */
public final class FileParseNormalizationFrames {
    private FileParseNormalizationFrames() { }
    public static List<FileParseProjectionInput.Candidate> values(JsonNode before,JsonNode after,ObjectMapper json) {
        var schema=new FileParseFlowPortSchema(FileParseProjectionFrameSchema.projection());schema.validateValue(before);schema.validateValue(after);
        require(before.propertyNames().equals(after.propertyNames()));
        for(String field:before.propertyNames())if(!field.equals("candidates"))require(same(before.path(field),after.path(field)));
        require(!before.path("candidates").isEmpty() && before.path("candidates").size()==after.path("candidates").size());
        var result=new ArrayList<FileParseProjectionInput.Candidate>();var roots=new HashSet<String>();
        for(int index=0;index<before.path("candidates").size();index++) {
            var original=before.path("candidates").get(index);var candidate=after.path("candidates").get(index);
            require(original.propertyNames().equals(candidate.propertyNames()) && candidate.path("value").isObject());
            for(String field:original.propertyNames())if(!field.equals("value"))require(same(original.path(field),candidate.path(field)));
            var value=json.treeToValue(candidate,FileParseProjectionInput.Candidate.class);require(roots.add(value.rootCode()));result.add(value);
        }
        return List.copyOf(result);
    }
    private static boolean same(JsonNode left,JsonNode right) {return CanonicalJson.sha256Hex(left).equals(CanonicalJson.sha256Hex(right));}
    private static void require(boolean valid) {if(!valid)throw new IllegalArgumentException("FLOW_NORMALIZATION_SOURCE_OR_OUTPUT_INVALID");}
}
