package io.saasforge.fileparsing.adapter.region;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.NotFoundException;
import com.google.zxing.ResultPoint;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;
import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.core.region.FileParseRegion;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** QR positions anchor explicit bands/offsets. Decoded QR text is never retained or logged. */
public final class QrAnchorFileParseRegionDetector implements FileParseRegionDetector {
    public static final String DETECTOR_CODE = "local.qr-anchor";
    @Override public String detectorCode() { return DETECTOR_CODE; }

    @Override public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) {
        var options = command.options();
        RegionDetectorOptions.keys(options, "axis", "policy", "offset", "maximumPixels", "minimumAnchorSeparationPixels");
        boolean vertical = RegionDetectorOptions.choice(options, "axis", "X", "Y").equals("Y");
        String policy = RegionDetectorOptions.choice(options, "policy", "BANDS", "OFFSET");
        Map<?, ?> offset = Map.of();
        if (policy.equals("OFFSET")) {
            if (!(options.get("offset") instanceof Map<?, ?> map)) throw new IllegalArgumentException("QR offset policy requires explicit bounds");
            offset = map;
            RegionDetectorOptions.keys(offset, "x", "y", "width", "height");
            if (offset.size() != 4) throw new IllegalArgumentException("QR offset requires all four normalized bounds");
        } else if (options.containsKey("offset")) throw new IllegalArgumentException("offset is only valid for OFFSET policy");
        double offsetX = 0, offsetY = 0, offsetWidth = 0, offsetHeight = 0;
        if (policy.equals("OFFSET")) {
            offsetX = RegionDetectorOptions.number(offset, "x", 0, -1, 1);
            offsetY = RegionDetectorOptions.number(offset, "y", 0, -1, 1);
            offsetWidth = RegionDetectorOptions.number(offset, "width", 0, .000001, 1);
            offsetHeight = RegionDetectorOptions.number(offset, "height", 0, .000001, 1);
        }
        var image = command.sourceImage();
        int maximumPixels = RegionDetectorOptions.integer(options, "maximumPixels", 4_000_000, 1, 4_000_000);
        if ((long) image.getWidth() * image.getHeight() > maximumPixels) throw new IllegalArgumentException("QR source pixel budget exceeded");
        int separation = RegionDetectorOptions.integer(options, "minimumAnchorSeparationPixels", 4, 1, 100000);
        List<Anchor> anchors = new ArrayList<>();
        try {
            var results = new QRCodeMultiReader().decodeMultiple(new BinaryBitmap(new HybridBinarizer(new ImageLuminance(image))),
                    Map.of(DecodeHintType.TRY_HARDER, Boolean.TRUE));
            if (results.length > FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING) throw new IllegalArgumentException("QR anchor count exceeds budget");
            for (var result : results) {
                ResultPoint[] points = result.getResultPoints();
                if (points == null || points.length < 3) throw new IllegalArgumentException("QR anchor geometry unavailable");
                double minX = image.getWidth(), minY = image.getHeight(), maxX = 0, maxY = 0;
                for (int index = 0; index < 3; index++) {
                    double x = points[index].getX(), y = points[index].getY();
                    if (!Double.isFinite(x) || !Double.isFinite(y) || x < 0 || y < 0 || x >= image.getWidth() || y >= image.getHeight()) {
                        throw new IllegalArgumentException("QR anchor geometry outside source");
                    }
                    minX = Math.min(x, minX); minY = Math.min(y, minY); maxX = Math.max(x, maxX); maxY = Math.max(y, maxY);
                }
                anchors.add(new Anchor((minX + maxX) / 2, (minY + maxY) / 2));
            }
        } catch (NotFoundException ignored) { return List.of(); }
        anchors.sort(Comparator.comparingDouble(anchor -> vertical ? anchor.y() : anchor.x()));
        List<FileParseRegion> regions = new ArrayList<>();
        double length = vertical ? image.getHeight() : image.getWidth();
        for (int index = 0; index < anchors.size(); index++) {
            var anchor = anchors.get(index);
            double position = vertical ? anchor.y() : anchor.x();
            if (index > 0 && position - (vertical ? anchors.get(index - 1).y() : anchors.get(index - 1).x()) < separation) {
                throw new IllegalArgumentException("QR anchors are ambiguous on selected axis");
            }
            FileParseNormalizedRectangle rectangle;
            if (policy.equals("BANDS")) {
                double start = index == 0 ? 0 : (position + (vertical ? anchors.get(index - 1).y() : anchors.get(index - 1).x())) / (2 * length);
                double end = index == anchors.size() - 1 ? 1 : (position + (vertical ? anchors.get(index + 1).y() : anchors.get(index + 1).x())) / (2 * length);
                rectangle = new FileParseNormalizedRectangle(vertical ? 0 : start, vertical ? start : 0,
                        vertical ? 1 : end - start, vertical ? end - start : 1);
            } else {
                rectangle = new FileParseNormalizedRectangle(anchor.x() / image.getWidth() + offsetX, anchor.y() / image.getHeight() + offsetY, offsetWidth, offsetHeight);
            }
            regions.add(new FileParseRegion("qr-anchor-" + (index + 1), rectangle));
        }
        return List.copyOf(regions);
    }

    private record Anchor(double x, double y) { }
    private static final class ImageLuminance extends LuminanceSource {
        private final BufferedImage image;
        private ImageLuminance(BufferedImage image) { super(image.getWidth(), image.getHeight()); this.image = image; }
        @Override public byte[] getRow(int y, byte[] row) {
            byte[] target = row == null || row.length < getWidth() ? new byte[getWidth()] : row;
            for (int x = 0; x < getWidth(); x++) {
                int argb = image.getRGB(x, y), alpha = argb >>> 24;
                int luminance = (((argb >>> 16) & 255) * 299 + ((argb >>> 8) & 255) * 587 + (argb & 255) * 114) / 1000;
                target[x] = (byte) ((luminance * alpha + 255 * (255 - alpha)) / 255);
            }
            return target;
        }
        @Override public byte[] getMatrix() {
            byte[] matrix = new byte[getWidth() * getHeight()];
            byte[] row = new byte[getWidth()];
            for (int y = 0; y < getHeight(); y++) System.arraycopy(getRow(y, row), 0, matrix, y * getWidth(), getWidth());
            return matrix;
        }
    }
}
