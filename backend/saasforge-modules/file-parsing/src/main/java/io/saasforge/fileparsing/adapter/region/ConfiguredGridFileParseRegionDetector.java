package io.saasforge.fileparsing.adapter.region;

import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.core.region.FileParseRegion;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetector;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public final class ConfiguredGridFileParseRegionDetector implements FileParseRegionDetector {
    public static final String DETECTOR_CODE = "configured.grid";

    @Override
    public String detectorCode() { return DETECTOR_CODE; }

    @Override
    public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) {
        if (!Set.of("rows", "columns").containsAll(command.options().keySet())) {
            throw new IllegalArgumentException("unknown grid detector option");
        }
        int rows = positiveInteger(command.options().get("rows"));
        int columns = positiveInteger(command.options().get("columns"));
        if ((long) rows * columns > FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING) {
            throw new IllegalArgumentException("region grid count exceeds server policy");
        }
        List<FileParseRegion> regions = new ArrayList<>();
        for (int row = 0; row < rows; row++) {
            double top = (double) row / rows;
            double bottom = (double) (row + 1) / rows;
            for (int column = 0; column < columns; column++) {
                double left = (double) column / columns;
                double right = (double) (column + 1) / columns;
                regions.add(new FileParseRegion("grid-" + (row + 1) + "-" + (column + 1),
                        new FileParseNormalizedRectangle(left, top, right - left, bottom - top)));
            }
        }
        return List.copyOf(regions);
    }

    private static int positiveInteger(Object value) {
        if (!(value instanceof Number number)) throw new IllegalArgumentException("grid dimensions must be integers");
        try {
            int parsed = new BigDecimal(number.toString()).intValueExact();
            if (parsed < 1 || parsed > FileParseRegionPolicy.MAXIMUM_REGIONS_CEILING) {
                throw new IllegalArgumentException("grid dimensions exceed server policy");
            }
            return parsed;
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("grid dimensions must be positive bounded integers", exception);
        }
    }
}
