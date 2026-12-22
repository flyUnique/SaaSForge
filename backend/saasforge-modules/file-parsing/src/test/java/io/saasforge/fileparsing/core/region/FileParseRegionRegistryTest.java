package io.saasforge.fileparsing.core.region;

import io.saasforge.fileparsing.adapter.region.ConfiguredGridFileParseRegionDetector;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseRegionRegistryTest {

    @Test
    void refusesAmbiguousOrUnknownDetectors() {
        var detector = new ConfiguredGridFileParseRegionDetector();
        assertThatThrownBy(() -> new FileParseRegionDetectorRegistry(List.of(detector, detector)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("duplicate");
        var registry = new FileParseRegionDetectorRegistry(List.of(detector));
        assertThatThrownBy(() -> registry.require("missing"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("registered");
    }
}
