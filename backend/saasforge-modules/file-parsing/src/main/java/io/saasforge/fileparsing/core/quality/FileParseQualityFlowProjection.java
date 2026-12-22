package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.transform.FileParseProjectionInput;
import io.saasforge.fileparsing.core.transform.FileParseTransformEngine;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Quality-owner-specific generation or read-only verification. No default implementation can accept a Flow. */
@FunctionalInterface
public interface FileParseQualityFlowProjection {
    Output apply(Input input);
    record Input(Long groupId, StageDefinition stage, List<FileParseProjectionInput.Candidate> candidates,
            Map<String, FileParseUnitSnapshot> selected, List<FileParseTransformEngine.Problem> retainedProblems,
            List<PostQualityProjection.Pending> pending, List<JsonNode> traces, List<JsonNode> executions) {
        public Input {
            groupId = FileParseFlowContracts.positiveId(groupId); java.util.Objects.requireNonNull(stage);
            candidates = List.copyOf(candidates); selected = Map.copyOf(selected); retainedProblems = List.copyOf(retainedProblems);
            pending = List.copyOf(pending); traces = traces.stream().map(JsonNode::deepCopy).toList(); executions = executions.stream().map(JsonNode::deepCopy).toList();
        }
        @Override public List<JsonNode> traces() { return traces.stream().map(JsonNode::deepCopy).toList(); }
        @Override public List<JsonNode> executions() { return executions.stream().map(JsonNode::deepCopy).toList(); }
    }
    record Output(JsonNode frame, JsonNode proof) {
        public Output { frame = FileParseFlowContracts.json(frame, 262144); proof = FileParseFlowContracts.json(proof, 20971520); }
        @Override public JsonNode frame() { return frame.deepCopy(); }
        @Override public JsonNode proof() { return proof.deepCopy(); }
    }
}
