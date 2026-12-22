package io.saasforge.fileparsing.core.region;

import java.util.Map;

public record FileParsePixelRectangle(int x, int y, int width, int height) {
    public FileParsePixelRectangle {
        if (x < 0 || y < 0 || width < 1 || height < 1
                || (long) x + width > Integer.MAX_VALUE || (long) y + height > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("pixel rectangle must have positive bounded dimensions");
        }
    }

    public long pixels() {
        return (long) width * height;
    }

    public boolean overlaps(FileParsePixelRectangle other) {
        return x < (long) other.x + other.width && other.x < (long) x + width
                && y < (long) other.y + other.height && other.y < (long) y + height;
    }

    public Map<String, Object> toSummary() {
        return Map.of("x", x, "y", y, "width", width, "height", height);
    }
}
