package io.saasforge.fileparsing.core.region;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.Map;
import java.util.Objects;

/** Immutable server-created provenance for one crop of a canonical PREPROCESS_PAGE. */
public record FileParseRegionGeometry(Long rootArtifactId, Long sourceArtifactId, int pageIndex,
        int sourceWidth, int sourceHeight, String regionCode, String detectorCode,
        FileParseNormalizedRectangle normalizedBounds, FileParsePixelRectangle pixelBounds) {
    public FileParseRegionGeometry {
        if (rootArtifactId == null || rootArtifactId < 1 || sourceArtifactId == null || sourceArtifactId < 1
                || pageIndex < 0 || sourceWidth < 1 || sourceHeight < 1) {
            throw new IllegalArgumentException("region geometry requires trusted artifact IDs and page dimensions");
        }
        new FileParseRegion(regionCode, Objects.requireNonNull(normalizedBounds));
        if (detectorCode == null || !detectorCode.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("detectorCode must be a bounded technical identifier");
        }
        if (!normalizedBounds.toPixels(sourceWidth, sourceHeight).equals(pixelBounds)) {
            throw new IllegalArgumentException("pixel bounds must be the exact crop of normalized bounds");
        }
    }

    public PixelPoint toSourcePixels(double cropX, double cropY) {
        requirePoint(cropX, cropY, 0, 0, pixelBounds.width(), pixelBounds.height());
        return new PixelPoint(cropX + pixelBounds.x(), cropY + pixelBounds.y());
    }

    public PixelPoint fromSourcePixels(double sourceX, double sourceY) {
        requirePoint(sourceX, sourceY, pixelBounds.x(), pixelBounds.y(),
                pixelBounds.x() + pixelBounds.width(), pixelBounds.y() + pixelBounds.height());
        return new PixelPoint(sourceX - pixelBounds.x(), sourceY - pixelBounds.y());
    }

    public Map<String, Object> toSummary() {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("version", 1);
        summary.put("coordinateSpace", "NORMALIZED_TOP_LEFT");
        summary.put("rootArtifactId", rootArtifactId.toString());
        summary.put("sourceArtifactId", sourceArtifactId.toString());
        summary.put("pageIndex", pageIndex);
        summary.put("sourceWidth", sourceWidth);
        summary.put("sourceHeight", sourceHeight);
        summary.put("regionCode", regionCode);
        summary.put("detectorCode", detectorCode);
        summary.put("normalizedBounds", normalizedBounds.toSummary());
        summary.put("pixelBounds", pixelBounds.toSummary());
        summary.put("cropToSource", Map.of("scaleX", 1, "scaleY", 1, "translateX", pixelBounds.x(), "translateY", pixelBounds.y()));
        summary.put("sourceToCrop", Map.of("scaleX", 1, "scaleY", 1, "translateX", -pixelBounds.x(), "translateY", -pixelBounds.y()));
        return Map.copyOf(summary);
    }

    /** Decode persisted artifact summary only. This does not make candidate JSON a trusted artifact reference. */
    public static FileParseRegionGeometry fromSummary(Map<?, ?> summary) {
        if (summary == null || !summary.keySet().equals(Set.of("version", "coordinateSpace", "rootArtifactId", "sourceArtifactId",
                "pageIndex", "sourceWidth", "sourceHeight", "regionCode", "detectorCode", "normalizedBounds", "pixelBounds",
                "cropToSource", "sourceToCrop")) || integer(summary, "version") != 1
                || !"NORMALIZED_TOP_LEFT".equals(summary.get("coordinateSpace"))) {
            throw new IllegalArgumentException("unsupported or incomplete region geometry summary");
        }
        Map<?, ?> normalized = boundsMap(summary.get("normalizedBounds"));
        Map<?, ?> pixels = boundsMap(summary.get("pixelBounds"));
        FileParseRegionGeometry geometry = new FileParseRegionGeometry(id(summary, "rootArtifactId"), id(summary, "sourceArtifactId"),
                integer(summary, "pageIndex"), integer(summary, "sourceWidth"), integer(summary, "sourceHeight"),
                text(summary, "regionCode"), text(summary, "detectorCode"),
                new FileParseNormalizedRectangle(number(normalized, "x").doubleValue(), number(normalized, "y").doubleValue(),
                        number(normalized, "width").doubleValue(), number(normalized, "height").doubleValue()),
                new FileParsePixelRectangle(integer(pixels, "x"), integer(pixels, "y"), integer(pixels, "width"), integer(pixels, "height")));
        requireTransform(summary.get("cropToSource"), geometry.pixelBounds.x(), geometry.pixelBounds.y());
        requireTransform(summary.get("sourceToCrop"), -geometry.pixelBounds.x(), -geometry.pixelBounds.y());
        return geometry;
    }

    private static void requireTransform(Object value, int x, int y) {
        if (!(value instanceof Map<?, ?> transform)
                || !transform.keySet().equals(Set.of("scaleX", "scaleY", "translateX", "translateY"))
                || number(transform, "scaleX").compareTo(BigDecimal.ONE) != 0
                || number(transform, "scaleY").compareTo(BigDecimal.ONE) != 0
                || number(transform, "translateX").compareTo(BigDecimal.valueOf(x)) != 0
                || number(transform, "translateY").compareTo(BigDecimal.valueOf(y)) != 0) {
            throw new IllegalArgumentException("region pixel transform conflicts with validated crop bounds");
        }
    }

    private static Map<?, ?> boundsMap(Object value) {
        if (!(value instanceof Map<?, ?> bounds) || !bounds.keySet().equals(Set.of("x", "y", "width", "height"))) {
            throw new IllegalArgumentException("region geometry bounds must be complete");
        }
        return bounds;
    }

    private static Long id(Map<?, ?> values, String key) {
        try {
            return Long.valueOf(text(values, key));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("invalid region artifact identity", exception);
        }
    }

    private static String text(Map<?, ?> values, String key) {
        if (!(values.get(key) instanceof String text)) {
            throw new IllegalArgumentException("region geometry " + key + " must be a string");
        }
        return text;
    }

    private static int integer(Map<?, ?> values, String key) {
        try {
            return number(values, key).intValueExact();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("region geometry " + key + " must be a bounded integer", exception);
        }
    }

    private static BigDecimal number(Map<?, ?> values, String key) {
        try {
            if (!(values.get(key) instanceof Number number)) {
                throw new IllegalArgumentException("region geometry " + key + " must be numeric");
            }
            return new BigDecimal(number.toString());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("invalid region geometry number", exception);
        }
    }

    private static void requirePoint(double x, double y, double minX, double minY, double maxX, double maxY) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || x < minX || y < minY || x > maxX || y > maxY) {
            throw new IllegalArgumentException("point must be within the crop boundary");
        }
    }

    public record PixelPoint(double x, double y) { }
}
