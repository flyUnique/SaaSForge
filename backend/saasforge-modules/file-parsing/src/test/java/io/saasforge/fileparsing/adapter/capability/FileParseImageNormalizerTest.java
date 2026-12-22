package io.saasforge.fileparsing.adapter.capability;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseImageNormalizerTest {

    private final FileParseImageNormalizer normalizer = new FileParseImageNormalizer();

    @Test
    void hsvRemovalAndResizePreserveOriginalBytesAndBlackText() throws Exception {
        var source = new java.awt.image.BufferedImage(40, 20, java.awt.image.BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 20; y++) for (int x = 0; x < 40; x++) source.setRGB(x, y, x < 20 ? 0xff0000 : 0);
        var output = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(source, "png", output);
        byte[] original = output.toByteArray();
        byte[] unchanged = original.clone();
        var result = new FileParseImageNormalizer().normalize(original,
                new FileParseImageNormalizer.Policy(20, 10, 200),
                java.util.Map.of("removeHsv", java.util.Map.of("hueMin", 0.0, "hueMax", 0.05,
                        "saturationMin", 0.5, "valueMin", 0.5)));
        var decoded = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(result.bytes()));
        assertThat(original).isEqualTo(unchanged);
        assertThat(result.width()).isEqualTo(20);
        assertThat(result.height()).isEqualTo(10);
        assertThat(decoded.getRGB(2, 2) & 0xffffff).isEqualTo(0xffffff);
        assertThat(decoded.getRGB(18, 2) & 0xffffff).isZero();
    }

    @Test
    void decodesRealWebpAndStillEnforcesSourcePixelBudget() throws Exception {
        byte[] webp = java.util.Base64.getDecoder().decode("UklGRjYAAABXRUJQVlA4TCkAAAAvJ8AEALkyRPQ/dhHR/wCRts3YXNy/1sEjAgHKVGGCoY0J2DNVAap/BgA=");
        var normalized = normalizer.normalize(webp, new FileParseImageNormalizer.Policy(40, 20, 800));
        assertThat(normalized.width()).isEqualTo(40);
        assertThat(normalized.height()).isEqualTo(20);
        assertThat(ImageIO.read(new ByteArrayInputStream(normalized.bytes())).getWidth()).isEqualTo(40);
        assertThatThrownBy(() -> normalizer.normalize(webp, new FileParseImageNormalizer.Policy(40, 20, 800, 799)))
                .isInstanceOf(FileParseInputRejectedException.class).hasMessageContaining("SOURCE_PIXEL_LIMIT_EXCEEDED");
    }

    @Test
    void measuresBrightnessContrastSharpnessAndAppliesOnlyExplicitEnhancement() throws Exception {
        BufferedImage image = new BufferedImage(40, 40, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 40; y++) for (int x = 0; x < 40; x++) {
            int value = x < 20 ? 80 : 160;
            image.setRGB(x, y, (value << 16) | (value << 8) | value);
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        byte[] original = output.toByteArray();
        var policy = new FileParseImageNormalizer.Policy(40, 40, 1600);
        var unchanged = normalizer.normalize(original, policy);
        var quality = normalizer.quality(unchanged.bytes());
        assertThat(((Number) quality.get("brightness")).doubleValue()).isBetween(0.45, 0.49);
        assertThat(((Number) quality.get("contrast")).doubleValue()).isGreaterThan(0.1);
        assertThat(((Number) quality.get("sharpness")).doubleValue()).isGreaterThan(0);
        assertThat(quality).containsKey("blurScore");
        var enhanced = normalizer.normalize(original, policy, java.util.Map.of("contrast", 1.5, "sharpen", 0.4, "denoise", true));
        assertThat(enhanced.bytes()).isNotEqualTo(unchanged.bytes());
        assertThat(original).isEqualTo(output.toByteArray());
        assertThatThrownBy(() -> normalizer.normalize(original, policy, java.util.Map.of("contrast", 100)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void normalizesImageToPngAndScalesToPixelLimit() throws Exception {
        FileParseImageNormalizer.NormalizedImage normalized = normalizer.normalize(
                jpegBytes(4000, 2400),
                new FileParseImageNormalizer.Policy(2000, 2400, 5_000_000L)
        );

        assertThat(normalized.contentType()).isEqualTo("image/png");
        assertThat(normalized.width()).isLessThanOrEqualTo(2000);
        assertThat(normalized.height()).isLessThanOrEqualTo(2400);
        assertThat(normalized.sizeBytes()).isEqualTo(normalized.bytes().length);
        assertThat(normalized.checksumSha256()).hasSize(64);
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(normalized.bytes()));
        assertThat(decoded.getWidth()).isEqualTo(normalized.width());
        assertThat(decoded.getHeight()).isEqualTo(normalized.height());

        FileParseImageNormalizer.NormalizedImage pixelLimited = normalizer.normalize(
                pngBytes(100, 100),
                new FileParseImageNormalizer.Policy(200, 200, 9_999L)
        );
        assertThat((long) pixelLimited.width() * pixelLimited.height()).isLessThanOrEqualTo(9_999L);
    }

    @Test
    void keepsInlineImageWithinByteBudgetWithoutLosingReadableDimensions() throws Exception {
        FileParseImageNormalizer.NormalizedImage normalized = normalizer.normalize(
                noisyJpegBytes(1600, 1200),
                new FileParseImageNormalizer.Policy(2000, 2000, 4_000_000L, 40_000_000L, 800_000L)
        );

        assertThat(normalized.contentType()).isEqualTo("image/jpeg");
        assertThat(normalized.sizeBytes()).isLessThanOrEqualTo(800_000L);
        assertThat(normalized.width()).isGreaterThanOrEqualTo(1200);
        assertThat(normalized.height()).isGreaterThanOrEqualTo(900);
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(normalized.bytes()));
        assertThat(decoded.getWidth()).isEqualTo(normalized.width());
        assertThat(decoded.getHeight()).isEqualTo(normalized.height());
    }

    @Test
    void rejectsDamagedImage() {
        assertThatThrownBy(() -> normalizer.normalize(
                "not-image".getBytes(),
                new FileParseImageNormalizer.Policy(200, 200, 40_000L)
        ))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_IMAGE_DAMAGED");
    }

    @Test
    void rejectsOversizedSourceImageBeforeDecodingRaster() throws Exception {
        assertThatThrownBy(() -> normalizer.normalize(
                oversizedPngHeader(50_000, 50_000),
                new FileParseImageNormalizer.Policy(1_000, 1_000, 1_000_000L, 40_000_000L)
        ))
                .isInstanceOf(FileParseInputRejectedException.class)
                .hasMessageContaining("FILE_PARSE_IMAGE_SOURCE_PIXEL_LIMIT_EXCEEDED");
    }

    private static byte[] jpegBytes(int width, int height) throws IOException {
        return imageBytes(width, height, "jpg");
    }

    private static byte[] pngBytes(int width, int height) throws IOException {
        return imageBytes(width, height, "png");
    }

    private static byte[] noisyJpegBytes(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(42L);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", output);
        return output.toByteArray();
    }

    private static byte[] imageBytes(int width, int height, String format) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);
        return output.toByteArray();
    }

    private static byte[] oversizedPngHeader(int width, int height) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(new byte[]{
                (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A
        });
        ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(ihdr);
        data.writeInt(width);
        data.writeInt(height);
        data.writeByte(8);
        data.writeByte(2);
        data.writeByte(0);
        data.writeByte(0);
        data.writeByte(0);
        writePngChunk(output, "IHDR", ihdr.toByteArray());
        writePngChunk(output, "IEND", new byte[0]);
        return output.toByteArray();
    }

    private static void writePngChunk(ByteArrayOutputStream output, String type, byte[] data) throws IOException {
        DataOutputStream stream = new DataOutputStream(output);
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        stream.writeInt(data.length);
        stream.write(typeBytes);
        stream.write(data);
        CRC32 crc32 = new CRC32();
        crc32.update(typeBytes);
        crc32.update(data);
        stream.writeInt((int) crc32.getValue());
    }
}
