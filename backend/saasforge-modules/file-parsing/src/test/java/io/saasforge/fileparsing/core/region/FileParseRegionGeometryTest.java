package io.saasforge.fileparsing.core.region;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class FileParseRegionGeometryTest {

    @Test
    void rejectsInvalidAndOutOfPageNormalizedRectangles() {
        for (double[] values : new double[][]{
                {-0.1, 0, 0.2, 0.2}, {0, 0, 0, 1}, {0.9, 0, 0.2, 1},
                {0, 0.8, 1, 0.3}, {Double.NaN, 0, 1, 1}, {0, 0, Double.POSITIVE_INFINITY, 1}}) {
            assertThatThrownBy(() -> new FileParseNormalizedRectangle(values[0], values[1], values[2], values[3]))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void pixelRoundingCoversRegionAndSourceMappingRoundTrips() {
        var rectangle = new FileParseNormalizedRectangle(0.125, 0.2, 0.5, 0.3);
        var pixels = rectangle.toPixels(101, 99);
        assertThat(pixels).isEqualTo(new FileParsePixelRectangle(12, 19, 52, 31));
        var geometry = new FileParseRegionGeometry(9001L, 9002L, 3, 101, 99,
                "region-1", "configured.rectangles", rectangle, pixels);
        var source = geometry.toSourcePixels(20.5, 10.25);
        var local = geometry.fromSourcePixels(source.x(), source.y());
        assertThat(source.x()).isCloseTo(32.5, within(0.000001));
        assertThat(source.y()).isCloseTo(29.25, within(0.000001));
        assertThat(local.x()).isCloseTo(20.5, within(0.000001));
        assertThat(local.y()).isCloseTo(10.25, within(0.000001));
        assertThatThrownBy(() -> geometry.toSourcePixels(53, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> geometry.fromSourcePixels(0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThat(geometry.toSummary()).containsEntry("sourceArtifactId", "9002")
                .containsEntry("rootArtifactId", "9001").containsEntry("coordinateSpace", "NORMALIZED_TOP_LEFT");
        assertThatThrownBy(() -> geometry.toSummary().put("sourceArtifactId", "other"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void readsOnlyCompleteConsistentGeometryAndRejectsTamperedMapping() {
        var geometry = new FileParseRegionGeometry(1L, 2L, 0, 100, 100, "one", "configured.grid",
                new FileParseNormalizedRectangle(0, 0, 0.5, 1), new FileParsePixelRectangle(0, 0, 50, 100));
        assertThat(FileParseRegionGeometry.fromSummary(geometry.toSummary())).isEqualTo(geometry);
        var modified = new java.util.LinkedHashMap<String, Object>(geometry.toSummary());
        modified.put("sourceArtifactId", "0");
        assertThatThrownBy(() -> FileParseRegionGeometry.fromSummary(modified)).isInstanceOf(IllegalArgumentException.class);
        modified.put("sourceArtifactId", "2");
        modified.put("pixelBounds", java.util.Map.of("x", 0, "y", 0, "width", 60, "height", 100));
        assertThatThrownBy(() -> FileParseRegionGeometry.fromSummary(modified)).isInstanceOf(IllegalArgumentException.class);
        modified.put("pixelBounds", geometry.pixelBounds().toSummary());
        modified.put("cropToSource", java.util.Map.of("scaleX", 2, "scaleY", 1, "translateX", 0, "translateY", 0));
        assertThatThrownBy(() -> FileParseRegionGeometry.fromSummary(modified)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void geometryMustUseExactValidatedPixelCrop() {
        assertThatThrownBy(() -> new FileParseRegionGeometry(1L, 2L, 0, 100, 100, "one", "configured.grid",
                new FileParseNormalizedRectangle(0, 0, 0.5, 1), new FileParsePixelRectangle(0, 0, 60, 100)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
