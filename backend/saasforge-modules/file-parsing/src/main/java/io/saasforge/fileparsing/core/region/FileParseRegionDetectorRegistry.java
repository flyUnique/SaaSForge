package io.saasforge.fileparsing.core.region;

import io.saasforge.fileparsing.port.FileParseRegionDetector;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class FileParseRegionDetectorRegistry {
    private final Map<String, FileParseRegionDetector> detectors;

    public FileParseRegionDetectorRegistry(List<FileParseRegionDetector> detectors) {
        Map<String, FileParseRegionDetector> indexed = new LinkedHashMap<>();
        for (FileParseRegionDetector detector : List.copyOf(Objects.requireNonNull(detectors))) {
            String code = detector.detectorCode();
            if (code == null || !code.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
                throw new IllegalArgumentException("region detector code must be a bounded technical identifier");
            }
            if (indexed.putIfAbsent(code, detector) != null) {
                throw new IllegalArgumentException("duplicate region detector code: " + code);
            }
        }
        this.detectors = Map.copyOf(indexed);
    }

    public FileParseRegionDetector require(String detectorCode) {
        FileParseRegionDetector detector = detectors.get(detectorCode);
        if (detector == null) {
            throw new IllegalArgumentException("region detector is not registered: " + detectorCode);
        }
        return detector;
    }
}
