package io.saasforge.fileparsing.adapter.region;

import io.saasforge.fileparsing.core.region.FileParseRegionDetectorRegistry;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseRegionCropperTest {

    @Test
    void gridCropsExactSourcePixelsInEachTrustedApp() {
        var cropper = new FileParseRegionCropper(new FileParseRegionDetectorRegistry(List.of(new ConfiguredGridFileParseRegionDetector(), new ConfiguredRectanglesFileParseRegionDetector())));
        for (Long appId : List.of(1L, 2L)) {
            var source = source(appId);
            var image = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
            image.setRGB(30, 10, 0xff112233);
            var command = new FileParseRegionDetectionCommand(context(appId), source, image, Map.of("rows", 1, "columns", 2));
            var policy = policy(Map.of("detectorCode", "configured.grid", "options", command.options()));
            var crops = cropper.detectAndCrop(command, 9001L, policy);
            assertThat(crops).hasSize(2);
            assertThat(crops.get(1).geometry().sourceArtifactId()).isEqualTo(source.artifactId());
            try {
                var crop = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(crops.get(1).bytes()));
                assertThat(crop.getRGB(10, 10)).isEqualTo(image.getRGB(30, 10));
            } catch (java.io.IOException failure) {
                throw new AssertionError(failure);
            }
        }
    }

    @Test
    void detectorCannotMutateSourcePixelEvidence() throws Exception {
        var detector = new io.saasforge.fileparsing.port.FileParseRegionDetector() {
            @Override
            public String detectorCode() { return "mutating"; }
            @Override
            public List<io.saasforge.fileparsing.core.region.FileParseRegion> detect(FileParseRegionDetectionCommand command) {
                command.sourceImage().setRGB(0, 0, 0xffabcdef);
                return List.of(new io.saasforge.fileparsing.core.region.FileParseRegion("one",
                        new io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle(0, 0, 1, 1)));
            }
        };
        var image = new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB);
        image.setRGB(0, 0, 0xff123456);
        var command = new FileParseRegionDetectionCommand(context(1L), source(1L), image, Map.of());
        image.setRGB(0, 0, 0xff555555);
        var crops = new FileParseRegionCropper(new FileParseRegionDetectorRegistry(List.of(detector)))
                .detectAndCrop(command, 9001L, policy(Map.of("detectorCode", "mutating")));
        var decoded = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(crops.getFirst().bytes()));
        assertThat(decoded.getRGB(0, 0)).isEqualTo(0xff123456);
    }

    @Test
    void refusesDifferentAppTenantRequestAndDimensionsBeforeDetectorRuns() {
        for (var scope : List.of(new long[]{7, 2, 301}, new long[]{8, 1, 301}, new long[]{7, 1, 302})) {
            var context = new FileParseProcessorContext(scope[0], scope[1], scope[2], FileParseStageCode.PREPROCESS, Map.of());
            assertThatThrownBy(() -> new FileParseRegionDetectionCommand(context, source(1L),
                    new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB), Map.of()))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("scope");
        }
        assertThatThrownBy(() -> new FileParseRegionDetectionCommand(context(1L), source(1L),
                new BufferedImage(41, 20, BufferedImage.TYPE_INT_RGB), Map.of()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("dimensions");
    }

    @Test
    void rejectsDuplicateOverlapEmptyAndExcessivePixelOrSourceByteBudgets() {
        var cropper = new FileParseRegionCropper(new FileParseRegionDetectorRegistry(List.of(new ConfiguredGridFileParseRegionDetector(), new ConfiguredRectanglesFileParseRegionDetector())));
        var rectangle = Map.of("regionCode", "one", "x", 0, "y", 0, "width", 0.5, "height", 1);
        for (var rectangles : List.of(List.of(rectangle, rectangle), List.of(rectangle,
                Map.of("regionCode", "two", "x", 0.25, "y", 0, "width", 0.5, "height", 1)), List.of())) {
            var policy = policy(Map.of("detectorCode", "configured.rectangles", "options", Map.of("rectangles", rectangles)));
            assertThatThrownBy(() -> cropper.detectAndCrop(command(policy), 9001L, policy))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        var lowPixels = policy(Map.of("detectorCode", "configured.grid", "maximumTotalPixels", 10,
                "options", Map.of("rows", 1, "columns", 2)));
        assertThatThrownBy(() -> cropper.detectAndCrop(command(lowPixels), 9001L, lowPixels))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("pixel");
        var lowBytes = FileParseRegionPolicy.fromParameters(Map.of("detectorCode", "configured.grid"), 64, 1000, 1, 1000);
        assertThatThrownBy(() -> cropper.detectAndCrop(command(lowBytes), 9001L, lowBytes))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("source");
    }

    @Test
    void boundsSourcePixelsAndEncodedBytesBeforeReturningAnyCrops() {
        var cropper = new FileParseRegionCropper(new FileParseRegionDetectorRegistry(List.of(new ConfiguredGridFileParseRegionDetector())));
        var options = Map.of("rows", 1, "columns", 2);
        var sourcePixels = FileParseRegionPolicy.fromParameters(Map.of("detectorCode", "configured.grid", "options", options),
                64, 1000, 10000, 799);
        assertThatThrownBy(() -> cropper.detectAndCrop(command(sourcePixels), 9001L, sourcePixels))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("source");
        var bytes = policy(Map.of("detectorCode", "configured.grid", "options", options, "maximumTotalBytes", 1));
        assertThatThrownBy(() -> cropper.detectAndCrop(command(bytes), 9001L, bytes))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("byte budget");
    }

    @Test
    void emptyKeepPageAndExplicitOverlapsAreAllowedButDuplicatesStillFail() {
        var cropper = new FileParseRegionCropper(new FileParseRegionDetectorRegistry(List.of(new ConfiguredGridFileParseRegionDetector(), new ConfiguredRectanglesFileParseRegionDetector())));
        var empty = policy(Map.of("detectorCode", "configured.rectangles", "emptyResultPolicy", "KEEP_PAGE",
                "options", Map.of("rectangles", List.of())));
        assertThat(cropper.detectAndCrop(command(empty), 9001L, empty)).isEmpty();
        var overlap = policy(Map.of("detectorCode", "configured.rectangles", "overlapPolicy", "ALLOW", "options", Map.of("rectangles",
                List.of(Map.of("regionCode", "one", "x", 0, "y", 0, "width", 0.5, "height", 1),
                        Map.of("regionCode", "two", "x", 0.25, "y", 0, "width", 0.5, "height", 1)))));
        assertThat(cropper.detectAndCrop(command(overlap), 9001L, overlap)).hasSize(2);
    }

    private static FileParseRegionPolicy policy(Map<String, Object> values) {
        return FileParseRegionPolicy.fromParameters(values, 64, 1000, 10000, 1000);
    }

    private static FileParseRegionDetectionCommand command(FileParseRegionPolicy policy) {
        return new FileParseRegionDetectionCommand(context(1L), source(1L),
                new BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB), policy.options());
    }

    private static FileParseProcessorContext context(Long appId) {
        return new FileParseProcessorContext(7L, appId, 301L, FileParseStageCode.PREPROCESS, Map.of());
    }

    private static FileParseArtifact source(Long appId) {
        return new FileParseArtifact(9002L, 7L, appId, 301L, 8001L, 401L,
                FileParseArtifactRole.PREPROCESS_PAGE, "source", "image/png", 100, "checksum", 0, "page-1", 40, 20,
                true, true, Map.of(), "SYSTEM", null, "test:401", Instant.parse("2026-10-26T00:00:00Z"));
    }
}
