package io.saasforge.fileparsing.core.preprocess;

import java.util.List;
import java.util.Map;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import tools.jackson.databind.json.JsonMapper;

public record FileParsePreprocessRecipe(String code, String version, List<Step> steps) {
    public FileParsePreprocessRecipe {
        if (code == null || !code.matches("[a-z][a-z0-9.-]{0,95}") || version == null || !version.matches("[A-Za-z0-9._-]{1,64}"))
            throw new IllegalArgumentException("invalid recipe identity");
        steps = List.copyOf(steps);
        if (steps.isEmpty() || steps.size() > 4) throw new IllegalArgumentException("recipe requires one to four steps");
    }
    public String digest() { return CanonicalJson.sha256Hex(new JsonMapper().valueToTree(this)); }
    public record Step(FileParsePreprocessIdentity operation, Map<String, Object> parameters) {
        public Step {
            java.util.Objects.requireNonNull(operation);
            var tree = new JsonMapper().valueToTree(parameters);
            io.saasforge.fileparsing.core.quality.QualityJsonBounds.requireBounded(tree, 8, 512, 16384);
            parameters = io.saasforge.common.json.JsonValues.immutableJsonMap(parameters, "preprocess parameters");
        }
    }
}
