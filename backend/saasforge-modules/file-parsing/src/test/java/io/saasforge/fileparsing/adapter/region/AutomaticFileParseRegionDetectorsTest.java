package io.saasforge.fileparsing.adapter.region;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import io.saasforge.fileparsing.adapter.capability.OcrParsingTestFixture;
import io.saasforge.fileparsing.core.region.FileParseRegionDetectorRegistry;
import io.saasforge.fileparsing.core.region.FileParseRegionPolicy;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AutomaticFileParseRegionDetectorsTest {
    @Test void blankPageDoesNotInventRegion() {
        assertThat(detector("WhitespaceFileParseRegionDetector").detect(command(image(), Map.of("axis", "Y")))).isEmpty();
    }

    @Test void separatedContentProducesActualPixelCrops() throws Exception {
        var image = image();
        var graphics = image.createGraphics();
        graphics.setColor(Color.BLACK);
        graphics.fillRect(20, 20, 60, 20);
        graphics.fillRect(20, 110, 60, 30);
        graphics.dispose();
        var detector = detector("WhitespaceFileParseRegionDetector");
        var command = command(image, Map.of("axis", "Y", "minimumGapPixels", 20, "minimumContentPixels", 10));
        var regions = detector.detect(command);
        assertThat(regions).hasSize(2);
        assertThat(regions.getFirst().rectangle().y()).isEqualTo(.1);
        var policy = FileParseRegionPolicy.fromParameters(Map.of("detectorCode", detector.detectorCode(),
                "options", command.options()), 64, 40000, 1000000, 40000);
        var crops = new FileParseRegionCropper(new FileParseRegionDetectorRegistry(List.of(detector)))
                .detectAndCrop(command, 99L, policy);
        assertThat(crops).hasSize(2);
        var cropped = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(crops.getFirst().bytes()));
        assertThat(cropped.getRGB(30, 5) & 0xffffff).isZero();
        assertThat(crops.getFirst().geometry().sourceArtifactId()).isEqualTo(100L);
    }

    @Test void whitespaceRejectsWrongAxisAndFractionalOrExcessiveBudget() {
        var d = detector("WhitespaceFileParseRegionDetector");
        for (var options : List.of(Map.<String, Object>of("axis", "Z"), Map.<String, Object>of("axis", "Y", "sampleStep", 1.5),
                Map.<String, Object>of("axis", "Y", "maximumSamples", 5))) {
            assertThatThrownBy(() -> d.detect(command(image(), options))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void twoRealQrSymbolsYieldPolicyBandsAndNeverJustSymbolBounds() throws Exception {
        var image = image();
        qr(image, 10, 10); qr(image, 10, 110);
        var regions = detector("QrAnchorFileParseRegionDetector").detect(command(image, Map.of("axis", "Y", "policy", "BANDS")));
        assertThat(regions).hasSize(2);
        assertThat(regions.getFirst().rectangle().width()).isEqualTo(1);
        assertThat(regions.getFirst().rectangle().y()).isZero();
        assertThat(regions.getLast().rectangle().y() + regions.getLast().rectangle().height()).isEqualTo(1);
        assertThat(regions.toString()).doesNotContain("private-qr-body");
    }

    @Test void qrRequiresExplicitDocumentPolicyAndRejectsOffsetsOutsideSource() throws Exception {
        var image = image(); qr(image, 10, 10);
        var d = detector("QrAnchorFileParseRegionDetector");
        assertThatThrownBy(() -> d.detect(command(image, Map.of("axis", "Y")))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> d.detect(command(image, Map.of("axis", "Y", "policy", "OFFSET",
                "offset", Map.of("x", -1, "y", 0, "width", .5, "height", .5)))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(d.detect(command(image(), Map.of("axis", "Y", "policy", "BANDS")))).isEmpty();
    }

    @Test void contentProjectionRetainsExactOriginalPixelEdges() {
        var image = image();
        var graphics = image.createGraphics(); graphics.setColor(Color.BLACK); graphics.fillRect(10, 58, 60, 12); graphics.dispose();
        var regions = detector("WhitespaceFileParseRegionDetector").detect(command(image, Map.of("axis", "Y")));
        assertThat(regions).hasSize(1);
        assertThat(regions.getFirst().rectangle().toPixels(100, 200).y()).isEqualTo(58);
        assertThat(regions.getFirst().rectangle().toPixels(100, 200).height()).isEqualTo(12);
    }

    @Test void explicitXAxisFindsSingleContentAndCountBudgetRejectsTooManyBands() {
        var image = image();
        var graphics = image.createGraphics(); graphics.setColor(Color.BLACK); graphics.fillRect(20, 20, 10, 150); graphics.dispose();
        var d = detector("WhitespaceFileParseRegionDetector");
        var regions = d.detect(command(image, Map.of("axis", "X")));
        assertThat(regions).hasSize(1);
        assertThat(regions.getFirst().rectangle().toPixels(100, 200).width()).isEqualTo(10);
        var striped = image();
        graphics = striped.createGraphics(); graphics.setColor(Color.BLACK);
        for (int row = 0; row < 200; row += 2) graphics.fillRect(0, row, 100, 1);
        graphics.dispose();
        assertThatThrownBy(() -> d.detect(command(striped, Map.of("axis", "Y", "minimumGapPixels", 1))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("count budget");
    }

    @Test void invalidOffsetConfigurationRejectsEvenWhenThereAreNoQrSymbols() {
        assertThatThrownBy(() -> detector("QrAnchorFileParseRegionDetector").detect(command(image(), Map.of("axis", "Y", "policy", "OFFSET",
                "offset", Map.of("x", 0, "y", 0, "width", "invalid", "height", .5)))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static FileParseRegionDetector detector(String name) {
        Class<?> type = null;
        try { type = Class.forName("io.saasforge.fileparsing.adapter.region." + name); }
        catch (ClassNotFoundException ignored) { }
        assertThat(type).as("automatic detector implementation %s", name).isNotNull();
        try { return (FileParseRegionDetector) type.getConstructor().newInstance(); }
        catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    static FileParseRegionDetectionCommand command(BufferedImage image, Map<String, Object> options) {
        var fixture = new OcrParsingTestFixture();
        return new FileParseRegionDetectionCommand(fixture.context(FileParseStageCode.PREPROCESS, Map.of()),
                OcrParsingTestFixture.page(100L, 1L, 0, image.getWidth(), image.getHeight(), Map.of()), image, options);
    }

    static BufferedImage image() {
        var image = new BufferedImage(100, 200, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics(); graphics.setColor(Color.WHITE); graphics.fillRect(0, 0, 100, 200); graphics.dispose();
        return image;
    }

    private static void qr(BufferedImage image, int left, int top) throws Exception {
        var matrix = new QRCodeWriter().encode("private-qr-body", BarcodeFormat.QR_CODE, 80, 80);
        for (int y = 0; y < 80; y++) for (int x = 0; x < 80; x++) image.setRGB(left + x, top + y, matrix.get(x, y) ? 0 : 0xffffff);
    }
}
