package io.saasforge.fileparsing.adapter.region;

import io.saasforge.fileparsing.core.region.FileParseRegion;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import java.util.ArrayList;
import java.util.List;

/** Content projection on one explicit axis. No document/domain classification is inferred. */
public final class WhitespaceFileParseRegionDetector implements FileParseRegionDetector {
    public static final String DETECTOR_CODE = "local.whitespace";
    @Override public String detectorCode() { return DETECTOR_CODE; }

    @Override public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) {
        var options = command.options();
        RegionDetectorOptions.keys(options, "axis", "sampleStep", "maximumSamples", "whiteThreshold", "minimumInkFraction",
                "minimumGapPixels", "minimumContentPixels", "minimumRegionWidth", "minimumRegionHeight");
        boolean vertical = RegionDetectorOptions.choice(options, "axis", "X", "Y").equals("Y");
        var image = command.sourceImage();
        int length = vertical ? image.getHeight() : image.getWidth();
        int breadth = vertical ? image.getWidth() : image.getHeight();
        int maximumSamples = RegionDetectorOptions.integer(options, "maximumSamples", 2_000_000, 1, 4_000_000);
        int defaultStep = Math.max(1, (int) Math.ceil((double) length * breadth / maximumSamples));
        int step = RegionDetectorOptions.integer(options, "sampleStep", defaultStep, 1, 4096);
        int samples = (breadth + step - 1) / step;
        if ((long) length * samples > maximumSamples) throw new IllegalArgumentException("region sampling budget exceeded");
        int threshold = RegionDetectorOptions.integer(options, "whiteThreshold", 245, 0, 255);
        double inkFraction = RegionDetectorOptions.number(options, "minimumInkFraction", .001, 0.000001, 1);
        int gap = RegionDetectorOptions.integer(options, "minimumGapPixels", 10, 1, 100000);
        int minimumContent = RegionDetectorOptions.integer(options, "minimumContentPixels", 1, 1, 100000);
        int minimumWidth = RegionDetectorOptions.integer(options, "minimumRegionWidth", 1, 1, 100000);
        int minimumHeight = RegionDetectorOptions.integer(options, "minimumRegionHeight", 1, 1, 100000);
        List<FileParseRegion> result = new ArrayList<>();
        int start = -1;
        int lastContent = -1;
        int contentLines = 0;
        for (int position = 0; position <= length; position++) {
            int ink = 0;
            if (position < length) {
                for (int cross = 0; cross < breadth; cross += step) {
                    int argb = image.getRGB(vertical ? cross : position, vertical ? position : cross);
                    int alpha = argb >>> 24;
                    int luminance = (((argb >>> 16) & 255) * 299 + ((argb >>> 8) & 255) * 587 + (argb & 255) * 114) / 1000;
                    if ((luminance * alpha + 255 * (255 - alpha)) / 255 < threshold) ink++;
                }
            }
            if (position < length && (double) ink / samples >= inkFraction) {
                if (start < 0) start = position;
                lastContent = position;
                contentLines++;
            } else if (start >= 0 && (position == length || position - lastContent >= gap)) {
                int extent = lastContent - start + 1;
                int width = vertical ? breadth : extent;
                int height = vertical ? extent : breadth;
                if (contentLines >= minimumContent && width >= minimumWidth && height >= minimumHeight) {
                    if (result.size() >= FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING) {
                        throw new IllegalArgumentException("whitespace regions exceed count budget");
                    }
                    result.add(new FileParseRegion("whitespace-" + (result.size() + 1), RegionDetectorOptions.pixels(
                            vertical ? 0 : start, vertical ? start : 0, width, height, image.getWidth(), image.getHeight())));
                }
                start = -1;
                contentLines = 0;
            }
        }
        return List.copyOf(result);
    }
}
