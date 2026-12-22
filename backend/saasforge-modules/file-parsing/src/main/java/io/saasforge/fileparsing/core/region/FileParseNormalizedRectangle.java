package io.saasforge.fileparsing.core.region;

import java.util.Map;

/** A bounded rectangle in the source page, with origin at the top left. */
public record FileParseNormalizedRectangle(double x, double y, double width, double height) {
    public FileParseNormalizedRectangle {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(width) || !Double.isFinite(height)
                || x < 0 || y < 0 || width <= 0 || height <= 0 || x + width > 1 || y + height > 1) {
            throw new IllegalArgumentException("region rectangle must have positive area within the normalized page");
        }
    }

    public FileParsePixelRectangle toPixels(int sourceWidth, int sourceHeight) {
        if (sourceWidth < 1 || sourceHeight < 1) {
            throw new IllegalArgumentException("source dimensions must be positive");
        }
        int left = (int) Math.floor(x * sourceWidth);
        int top = (int) Math.floor(y * sourceHeight);
        int right = Math.min(sourceWidth, (int) Math.ceil((x + width) * sourceWidth));
        int bottom = Math.min(sourceHeight, (int) Math.ceil((y + height) * sourceHeight));
        return new FileParsePixelRectangle(left, top, right - left, bottom - top);
    }

    public boolean overlaps(FileParseNormalizedRectangle other) {
        return x < other.x + other.width && other.x < x + width
                && y < other.y + other.height && other.y < y + height;
    }

    public Map<String, Object> toSummary() {
        return Map.of("x", x, "y", y, "width", width, "height", height);
    }
}
