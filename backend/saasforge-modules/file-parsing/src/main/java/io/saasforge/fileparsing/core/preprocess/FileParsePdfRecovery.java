package io.saasforge.fileparsing.core.preprocess;

import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Set;
import java.util.ArrayList;
import java.util.HashSet;

/** Explicit local PDF fallback policy. Transient failures always retry their original frozen operation. */
public record FileParsePdfRecovery(Set<FileParsePreprocessFailure.Kind> onFailure, List<FileParsePreprocessRecipe> recipes) {
    public FileParsePdfRecovery {
        onFailure = Set.copyOf(onFailure); recipes = List.copyOf(recipes);
        if (onFailure.isEmpty() || !Set.of(FileParsePreprocessFailure.Kind.STRUCTURE, FileParsePreprocessFailure.Kind.FONT_RENDER,
                FileParsePreprocessFailure.Kind.ENCODING).containsAll(onFailure) || recipes.isEmpty() || recipes.size() > 3
                || recipes.stream().map(FileParsePreprocessRecipe::digest).distinct().count() != recipes.size())
            throw new IllegalArgumentException("PDF recovery requires explicit recoverable reasons and at most three distinct recipes");
        if (recipes.stream().anyMatch(recipe -> !FileParseInputRecipe.pdf(recipe)))
            throw new IllegalArgumentException("PDF recovery recipes must start from the original PDF");
    }
    public static FileParsePdfRecovery parse(Object value, ObjectMapper mapper) {
        if (value == null) return null;
        var node = mapper.valueToTree(value);
        QualityJsonBounds.requireBounded(node, 12, 4096, 65536);
        QualityJsonBounds.requireObject(node, Set.of("onFailure", "recipes"));
        if (node.size() != 2 || !node.path("onFailure").isArray() || !node.path("recipes").isArray())
            throw new IllegalArgumentException("PDF recovery requires exact failure policy and recipes");
        Set<FileParsePreprocessFailure.Kind> failures = new HashSet<>();
        for (var reason : node.path("onFailure")) {
            if (!reason.isString() || !failures.add(FileParsePreprocessFailure.Kind.valueOf(reason.stringValue())))
                throw new IllegalArgumentException("PDF recovery reasons must be distinct");
        }
        List<FileParsePreprocessRecipe> recipes = new ArrayList<>();
        for (var recipe : node.path("recipes")) recipes.add(FileParseInputRecipe.parse(recipe, mapper));
        return new FileParsePdfRecovery(failures, recipes);
    }
    public boolean permits(FileParsePreprocessFailure.Kind persistedKind, String persistedCode) {
        var kind = switch (persistedCode == null ? "" : persistedCode) {
            case "FILE_PARSE_PDF_DAMAGED" -> FileParsePreprocessFailure.Kind.STRUCTURE;
            case "FILE_PARSE_PDF_RENDER_FAILED" -> FileParsePreprocessFailure.Kind.FONT_RENDER;
            case "FILE_PARSE_POPPLER_OUTPUT_INVALID" -> FileParsePreprocessFailure.Kind.ENCODING;
            default -> null;
        };
        return kind != null && kind == persistedKind && onFailure.contains(kind);
    }
}
