package io.saasforge.fileparsing.core.preprocess;

import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

public final class FileParsePreprocessRegistry {
    private final Map<String, FileParsePreprocessOperation> operations;
    public FileParsePreprocessRegistry(Collection<FileParsePreprocessOperation> values) {
        Map<String, FileParsePreprocessOperation> result = new LinkedHashMap<>();
        for (var operation : values) {
            var key = operation.identity().code() + "@" + operation.identity().version();
            if (result.putIfAbsent(key, operation) != null) throw new IllegalArgumentException("duplicate preprocessing operation " + key);
        }
        operations = Map.copyOf(result);
    }
    public FileParsePreprocessOperation require(FileParsePreprocessIdentity identity) {
        var operation = requireIdentity(identity);
        operation.requireAvailable();
        return operation;
    }
    public FileParsePreprocessOperation requireIdentity(FileParsePreprocessIdentity identity) {
        var operation = operations.get(identity.code() + "@" + identity.version());
        if (operation == null || !operation.identity().equals(identity))
            throw new FileParsePreprocessFailure(FileParsePreprocessFailure.Kind.CONFIGURATION, "FILE_PARSE_PREPROCESS_IMPLEMENTATION_MISSING", null);
        return operation;
    }
    public void validate(FileParsePreprocessRecipe recipe) { recipe.steps().forEach(step -> require(step.operation())); }
}
