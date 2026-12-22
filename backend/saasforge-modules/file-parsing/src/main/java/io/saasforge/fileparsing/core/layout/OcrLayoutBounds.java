package io.saasforge.fileparsing.core.layout;

import io.saasforge.ocr.domain.OcrLayout;

import java.util.List;
import java.util.Optional;

/** Known normalized input-image bounds. Deskewed or dimensionless coordinates cannot be projected. */
public record OcrLayoutBounds(double left, double top, double right, double bottom) {
    public OcrLayoutBounds {
        if (!Double.isFinite(left + top + right + bottom) || left < 0 || top < 0 || right > 1 || bottom > 1
                || right <= left || bottom <= top) throw new IllegalArgumentException("Invalid normalized layout bounds");
    }

    public double centerY() { return (top + bottom) / 2; }

    public static Optional<OcrLayoutBounds> from(OcrLayout.Page page, OcrLayout.Region region) {
        if (region == null || region.frame() != OcrLayout.Frame.INPUT_IMAGE || page.width() == null) return Optional.empty();
        List<OcrLayout.Point> normalized = region.normalizedPolygon();
        if (normalized.isEmpty()) {
            normalized = region.pixelPolygon().stream()
                    .map(point -> new OcrLayout.Point(point.x() / page.width(), point.y() / page.height())).toList();
        }
        double left = Double.POSITIVE_INFINITY, top = Double.POSITIVE_INFINITY;
        double right = Double.NEGATIVE_INFINITY, bottom = Double.NEGATIVE_INFINITY;
        for (OcrLayout.Point point : normalized) {
            if (point.x() < 0 || point.x() > 1 || point.y() < 0 || point.y() > 1) return Optional.empty();
            left = Math.min(left, point.x());
            right = Math.max(right, point.x());
            top = Math.min(top, point.y());
            bottom = Math.max(bottom, point.y());
        }
        return right > left && bottom > top ? Optional.of(new OcrLayoutBounds(left, top, right, bottom)) : Optional.empty();
    }
}
