package io.saasforge.fileparsing.core.toolflow.tool;

import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record FileParseToolInput(Map<String, Object> values, Map<String, Object> parameters, List<FileParseArtifact> artifacts) {
    public FileParseToolInput {
        values = FileParseFlowContracts.values(values, 20971520);
        parameters = FileParseFlowContracts.values(parameters, 262144);
        artifacts = List.copyOf(Objects.requireNonNull(artifacts));
        if (artifacts.size() > 10000) throw new IllegalArgumentException("tool source budget exceeded");
    }
}
