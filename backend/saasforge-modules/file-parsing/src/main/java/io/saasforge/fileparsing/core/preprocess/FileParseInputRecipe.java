package io.saasforge.fileparsing.core.preprocess;

import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.Set;

/** Public recipe grammar shared by publication and execution; no runtime source or geometry is client supplied. */
public final class FileParseInputRecipe {
    private FileParseInputRecipe() { }
    public static FileParsePreprocessRecipe parse(JsonNode value, ObjectMapper mapper) {
        if (value == null || value.isMissingNode()) return null;
        QualityJsonBounds.requireBounded(value, 8, 2048, 32768);
        QualityJsonBounds.requireObject(value, Set.of("code", "version", "steps"));
        if (value.size() != 3 || !value.path("steps").isArray()) throw new IllegalArgumentException("input recipe requires its complete identity and steps");
        for (var step : value.path("steps")) {
            QualityJsonBounds.requireObject(step, Set.of("operation", "parameters"));
            QualityJsonBounds.requireObject(step.path("operation"), Set.of("code", "version", "digest"));
            if (step.size() != 2 || step.path("operation").size() != 3 || !step.path("parameters").isObject())
                throw new IllegalArgumentException("input recipe steps require exact implementation identity and parameters");
        }
        var recipe = mapper.treeToValue(value, FileParsePreprocessRecipe.class);
        validate(recipe, mapper);
        return recipe;
    }
    public static boolean pdf(FileParsePreprocessRecipe recipe) {
        return recipe != null && !recipe.steps().getFirst().operation().code().equals("local.image-normalize");
    }
    public static void validate(FileParsePreprocessRecipe recipe, ObjectMapper mapper) {
        if (recipe == null) return;
        boolean image = false;
        for (int i = 0; i < recipe.steps().size(); i++) {
            var step = recipe.steps().get(i);
            var p = mapper.valueToTree(step.parameters());
            switch (step.operation().code()) {
                case "local.image-normalize" -> {
                    if (!image && i > 0) throw new IllegalArgumentException("PDF recipe must render before image operations");
                    image = true;
                    QualityJsonBounds.requireObject(p, Set.of("maxWidth", "maxHeight", "maxPixels", "maxSourcePixels", "maxOutputBytes", "enhancement"));
                    number(p, "maxWidth", 16384); number(p, "maxHeight", 16384);
                    number(p, "maxPixels", 40000000); number(p, "maxSourcePixels", 100000000);
                    var e = p.path("enhancement");
                    if (!e.isMissingNode()) {
                        QualityJsonBounds.requireObject(e, Set.of("contrast", "sharpen", "denoise", "removeHsv"));
                        decimal(e, "contrast", .5, 2); decimal(e, "sharpen", 0, 1);
                        if (e.has("denoise") && !e.path("denoise").isBoolean()) throw new IllegalArgumentException("denoise must be boolean");
                        var hsv = e.path("removeHsv");
                        if (!hsv.isMissingNode()) {
                            QualityJsonBounds.requireObject(hsv, Set.of("hueMin", "hueMax", "saturationMin", "valueMin"));
                            if (!hsv.has("hueMin") || !hsv.has("hueMax")) throw new IllegalArgumentException("HSV range must be explicit");
                            for (String key : Set.of("hueMin", "hueMax", "saturationMin", "valueMin")) decimal(hsv, key, 0, 1);
                        }
                    }
                }
                case "pdfbox.normalize", "pdfbox.render", "poppler.render" -> {
                    if (image || step.operation().code().equals("pdfbox.normalize") && i != 0)
                        throw new IllegalArgumentException("unsupported input recipe operation ordering");
                    image = !step.operation().code().equals("pdfbox.normalize");
                    QualityJsonBounds.requireObject(p, step.operation().code().equals("poppler.render")
                            ? Set.of("dpi", "maxPixels", "maxOutputBytes", "timeoutSeconds")
                            : Set.of("dpi", "maxPages", "maxPixels", "maxOutputBytes", "timeoutSeconds"));
                    number(p, "dpi", 600); number(p, "maxPages", 10000); number(p, "timeoutSeconds", 300);
                    number(p, "maxPixels", step.operation().code().equals("poppler.render") ? 40000000 : 100000000);
                }
                default -> throw new IllegalArgumentException("unsupported recognition input operation");
            }
            number(p, "maxOutputBytes", 67108864);
        }
        if (!image) throw new IllegalArgumentException("recognition input recipe must produce an image");
    }
    private static void number(JsonNode p, String key, long maximum) {
        if (p.has(key) && (!p.path(key).isIntegralNumber() || !p.path(key).canConvertToLong()
                || p.path(key).longValue() < 1 || p.path(key).longValue() > maximum))
            throw new IllegalArgumentException("input recipe numeric parameter exceeds bounds: " + key);
    }
    private static void decimal(JsonNode p, String key, double minimum, double maximum) {
        if (p.has(key) && (!p.path(key).isNumber() || !Double.isFinite(p.path(key).doubleValue())
                || p.path(key).doubleValue() < minimum || p.path(key).doubleValue() > maximum))
            throw new IllegalArgumentException("input recipe enhancement exceeds bounds: " + key);
    }
    public static JsonNode schema(ObjectMapper mapper) {
        // Semantic validation above is mandatory at both publication and execution.
        return mapper.createObjectNode().put("type", "object");
    }
}
