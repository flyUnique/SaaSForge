package io.saasforge.ocr.adapter.provider;

import io.saasforge.ocr.domain.OcrLayout.Frame;
import io.saasforge.ocr.domain.OcrLayout.Point;
import io.saasforge.ocr.domain.OcrLayout.Region;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Converts only known input-image coordinates; absent geometry never invalidates recognized content. */
public final class OcrGeometry {
    private OcrGeometry() { }

    public static Region polygon(List<Point> pixels, Frame frame, Integer width, Integer height) {
        if (pixels == null || pixels.size() < 3 || pixels.size() > 100 || pixels.stream().anyMatch(java.util.Objects::isNull)) return null;
        List<Point> normalized = frame == Frame.INPUT_IMAGE && width != null && height != null && width > 0 && height > 0
                ? pixels.stream().map(p -> new Point(p.x() / width, p.y() / height)).toList() : List.of();
        return new Region(frame, pixels, normalized);
    }

    public static <T> List<Point> points(List<T> values, Function<T, ? extends Number> x, Function<T, ? extends Number> y) {
        if (values == null || values.size() < 3 || values.size() > 100) return List.of();
        List<Point> result = new ArrayList<>();
        for (T value : values) {
            if (value == null || x.apply(value) == null || y.apply(value) == null) return List.of();
            double px = x.apply(value).doubleValue(), py = y.apply(value).doubleValue();
            if (!Double.isFinite(px) || !Double.isFinite(py)) return List.of();
            result.add(new Point(px, py));
        }
        return List.copyOf(result);
    }

    public static List<Point> rectangle(Number x, Number y, Number width, Number height) {
        if (x == null || y == null || width == null || height == null || width.doubleValue() <= 0 || height.doubleValue() <= 0) {
            return List.of();
        }
        double left = x.doubleValue(), top = y.doubleValue(), right = left + width.doubleValue(), bottom = top + height.doubleValue();
        if (!Double.isFinite(left + top + right + bottom)) return List.of();
        return List.of(new Point(left, top), new Point(right, top), new Point(right, bottom), new Point(left, bottom));
    }

    public static List<Point> centeredRectangle(Number x, Number y, Number width, Number height, Number angle) {
        if (x == null || y == null || width == null || height == null) return List.of();
        List<Point> points = rectangle(x.doubleValue() - width.doubleValue() / 2,
                y.doubleValue() - height.doubleValue() / 2, width, height);
        double radians = Math.toRadians(angle == null ? 0 : angle.doubleValue());
        if (!Double.isFinite(radians)) return List.of();
        double cos = Math.cos(radians), sin = Math.sin(radians), cx = x.doubleValue(), cy = y.doubleValue();
        return points.stream().map(p -> new Point(cx + (p.x() - cx) * cos - (p.y() - cy) * sin,
                cy + (p.x() - cx) * sin + (p.y() - cy) * cos)).toList();
    }
}
