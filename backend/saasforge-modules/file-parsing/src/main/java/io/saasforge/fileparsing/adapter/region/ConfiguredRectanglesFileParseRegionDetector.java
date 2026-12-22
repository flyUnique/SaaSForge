package io.saasforge.fileparsing.adapter.region;

import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.core.region.FileParseRegion;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ConfiguredRectanglesFileParseRegionDetector implements FileParseRegionDetector {
    public static final String DETECTOR_CODE = "configured.rectangles";

    @Override
    public String detectorCode() { return DETECTOR_CODE; }

    @Override
    public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) {
        if (!Set.of("rectangles").containsAll(command.options().keySet())
                || !(command.options().get("rectangles") instanceof List<?> values)
                || values.size() > FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING) {
            throw new IllegalArgumentException("configured rectangles require a bounded rectangles array");
        }
        List<FileParseRegion> regions = new ArrayList<>();
        for (Object value : values) {
            if (!(value instanceof Map<?, ?> rectangle)
                    || !Set.of("regionCode", "x", "y", "width", "height").containsAll(rectangle.keySet())
                    || !(rectangle.get("regionCode") instanceof String code)) {
                throw new IllegalArgumentException("configured region requires an explicit regionCode and rectangle");
            }
            regions.add(new FileParseRegion(code, new FileParseNormalizedRectangle(number(rectangle, "x"),
                    number(rectangle, "y"), number(rectangle, "width"), number(rectangle, "height"))));
        }
        return List.copyOf(regions);
    }

    private static double number(Map<?, ?> values, String key) {
        if (!(values.get(key) instanceof Number number)) {
            throw new IllegalArgumentException("region " + key + " must be numeric");
        }
        return number.doubleValue();
    }
}
