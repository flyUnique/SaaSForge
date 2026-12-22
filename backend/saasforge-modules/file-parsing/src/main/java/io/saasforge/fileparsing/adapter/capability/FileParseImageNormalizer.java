package io.saasforge.fileparsing.adapter.capability;

import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Objects;

public class FileParseImageNormalizer {

    public static final long DEFAULT_MAX_SOURCE_PIXELS = 40_000_000L;
    private static final float[] JPEG_QUALITIES = {0.92f, 0.85f, 0.75f, 0.65f, 0.55f};
    private static final int MIN_REDUCED_DIMENSION = 512;

    public java.util.Map<String, Object> quality(byte[] normalizedBytes) {
        if (normalizedBytes == null || normalizedBytes.length > 64L * 1024 * 1024) {
            throw new IllegalArgumentException("image quality byte budget exceeded");
        }
        Dimensions dimensions = readDimensions(normalizedBytes);
        if ((long) dimensions.width() * dimensions.height() > DEFAULT_MAX_SOURCE_PIXELS) {
            throw new IllegalArgumentException("image quality pixel budget exceeded");
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(normalizedBytes));
            double sum = 0, squares = 0, laplacianSquares = 0;
            long count = (long) image.getWidth() * image.getHeight();
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                double value = luminance(image.getRGB(x, y));
                sum += value; squares += value * value;
                if (x > 0 && y > 0 && x + 1 < image.getWidth() && y + 1 < image.getHeight()) {
                    double laplacian = 4 * value - luminance(image.getRGB(x - 1, y)) - luminance(image.getRGB(x + 1, y))
                            - luminance(image.getRGB(x, y - 1)) - luminance(image.getRGB(x, y + 1));
                    laplacianSquares += laplacian * laplacian;
                }
            }
            double mean = sum / count;
            double contrast = Math.sqrt(Math.max(0, squares / count - mean * mean));
            double sharpness = laplacianSquares / Math.max(1L, (long) (image.getWidth() - 2) * (image.getHeight() - 2));
            return java.util.Map.of("brightness", mean, "contrast", contrast, "sharpness", sharpness,
                    "blurScore", 1.0 / (1.0 + 1000.0 * sharpness));
        } catch (IOException invalid) {
            throw rejected("FILE_PARSE_IMAGE_DAMAGED", "image quality cannot decode input");
        }
    }

    private static double luminance(int rgb) {
        return (0.2126 * ((rgb >>> 16) & 255) + 0.7152 * ((rgb >>> 8) & 255) + 0.0722 * (rgb & 255)) / 255.0;
    }

    public NormalizedImage normalize(byte[] bytes, Policy policy) {
        return normalize(bytes, policy, java.util.Map.of());
    }

    public NormalizedImage normalize(byte[] bytes, Policy policy, java.util.Map<String, Object> enhancement) {
        java.util.Map<String, Object> requiredEnhancement = java.util.Map.copyOf(Objects.requireNonNull(enhancement));
        double contrast = enhancementNumber(requiredEnhancement, "contrast", 1, 0.5, 2);
        double sharpen = enhancementNumber(requiredEnhancement, "sharpen", 0, 0, 1);
        Object denoiseValue = requiredEnhancement.getOrDefault("denoise", false);
        if (!(denoiseValue instanceof Boolean denoise)) throw new IllegalArgumentException("image denoise must be boolean");
        if (!java.util.Set.of("contrast", "sharpen", "denoise", "removeHsv").containsAll(requiredEnhancement.keySet())) {
            throw new IllegalArgumentException("unknown image enhancement parameter");
        }
        if (bytes == null) {
            throw new IllegalArgumentException("bytes must not be null");
        }
        Policy requiredPolicy = Objects.requireNonNull(policy, "policy must not be null");
        Dimensions sourceDimensions = readDimensions(bytes);
        requireSourcePixelsWithinPolicy(sourceDimensions, requiredPolicy);
        try {
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
            if (source == null) {
                throw rejected("FILE_PARSE_IMAGE_DAMAGED", "image cannot be decoded");
            }
            int orientation = readExifOrientation(bytes);
            BufferedImage oriented = applyExifOrientation(source, orientation);
            oriented = removeHsv(oriented, requiredEnhancement.get("removeHsv"));
            BufferedImage scaled = scale(oriented, requiredPolicy);
            scaled = enhance(scaled, denoise, contrast, sharpen);
            EncodedImage encoded = encodeWithinBudget(scaled, requiredPolicy.maxOutputBytes());
            return new NormalizedImage(
                    encoded.contentType(),
                    encoded.width(),
                    encoded.height(),
                    encoded.bytes().length,
                    FileParseContentDigests.sha256Hex(encoded.bytes()),
                    encoded.bytes(),
                    geometry(source.getWidth(), source.getHeight(), encoded.width(), encoded.height(), orientation)
            );
        } catch (FileParseInputRejectedException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw rejected("FILE_PARSE_IMAGE_NORMALIZE_FAILED", "image normalization failed", exception);
        }
    }

    private static BufferedImage removeHsv(BufferedImage source, Object configured) {
        if (configured == null) return source;
        if (!(configured instanceof java.util.Map<?, ?> values)
                || !java.util.Set.of("hueMin", "hueMax", "saturationMin", "valueMin").containsAll(values.keySet()))
            throw new IllegalArgumentException("invalid HSV removal parameters");
        java.util.Map<String, Object> parameters = new java.util.LinkedHashMap<>();
        values.forEach((key, value) -> parameters.put((String) key, value));
        double h0 = enhancementNumber(parameters, "hueMin", 0, 0, 1);
        double h1 = enhancementNumber(parameters, "hueMax", 0, 0, 1);
        double s0 = enhancementNumber(parameters, "saturationMin", .5, 0, 1);
        double v0 = enhancementNumber(parameters, "valueMin", .5, 0, 1);
        BufferedImage result = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < source.getHeight(); y++) for (int x = 0; x < source.getWidth(); x++) {
            int rgb = source.getRGB(x, y);
            float[] hsv = java.awt.Color.RGBtoHSB((rgb >>> 16) & 255, (rgb >>> 8) & 255, rgb & 255, null);
            boolean hue = h0 <= h1 ? hsv[0] >= h0 && hsv[0] <= h1 : hsv[0] >= h0 || hsv[0] <= h1;
            result.setRGB(x, y, hue && hsv[1] >= s0 && hsv[2] >= v0 ? 0xffffff : rgb);
        }
        return result;
    }

    private static io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry geometry(
            int sw, int sh, int ow, int oh, int orientation) {
        var original = switch (orientation) {
            case 3 -> new io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry(sw, sh, sw, sh, -1, 0, 0, -1, sw, sh);
            case 6 -> new io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry(sw, sh, sh, sw, 0, -1, 1, 0, 0, sh);
            case 8 -> new io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry(sw, sh, sh, sw, 0, 1, -1, 0, sw, 0);
            default -> io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(sw, sh, sw, sh);
        };
        return original.compose(io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry.scale(
                original.outputWidth(), original.outputHeight(), ow, oh));
    }

    private static double enhancementNumber(java.util.Map<String, Object> parameters, String key,
            double fallback, double minimum, double maximum) {
        Object value = parameters.get(key);
        if (value == null) return fallback;
        if (!(value instanceof Number number) || !Double.isFinite(number.doubleValue())
                || number.doubleValue() < minimum || number.doubleValue() > maximum) {
            throw new IllegalArgumentException("image enhancement parameter exceeds limits: " + key);
        }
        return number.doubleValue();
    }

    private static BufferedImage enhance(BufferedImage image, boolean denoise, double contrast, double sharpen) {
        if (!denoise && contrast == 1 && sharpen == 0) return image;
        BufferedImage current = image;
        if (denoise) {
            BufferedImage target = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                int rgb = 0;
                for (int shift : new int[]{16, 8, 0}) {
                    int[] window = new int[9]; int count = 0;
                    for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                        int sampleX = Math.max(0, Math.min(image.getWidth() - 1, x + dx));
                        int sampleY = Math.max(0, Math.min(image.getHeight() - 1, y + dy));
                        window[count++] = (image.getRGB(sampleX, sampleY) >>> shift) & 255;
                    }
                    Arrays.sort(window); rgb |= window[4] << shift;
                }
                target.setRGB(x, y, rgb);
            }
            current = target;
        }
        BufferedImage target = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            int rgb = 0;
            for (int shift : new int[]{16, 8, 0}) {
                double value = (current.getRGB(x, y) >>> shift) & 255;
                if (sharpen > 0 && x > 0 && y > 0 && x + 1 < image.getWidth() && y + 1 < image.getHeight()) {
                    double neighbors = ((current.getRGB(x - 1, y) >>> shift) & 255) + ((current.getRGB(x + 1, y) >>> shift) & 255)
                            + ((current.getRGB(x, y - 1) >>> shift) & 255) + ((current.getRGB(x, y + 1) >>> shift) & 255);
                    value += sharpen * (4 * value - neighbors);
                }
                value = 127.5 + contrast * (value - 127.5);
                rgb |= Math.max(0, Math.min(255, (int) Math.round(value))) << shift;
            }
            target.setRGB(x, y, rgb);
        }
        return target;
    }

    private static Dimensions readDimensions(byte[] bytes) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            if (input == null) {
                throw rejected("FILE_PARSE_IMAGE_DAMAGED", "image cannot be decoded");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw rejected("FILE_PARSE_IMAGE_DAMAGED", "image cannot be decoded");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1) {
                    throw rejected("FILE_PARSE_IMAGE_DAMAGED", "image dimensions are invalid");
                }
                return new Dimensions(width, height);
            } finally {
                reader.dispose();
            }
        } catch (FileParseInputRejectedException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw rejected("FILE_PARSE_IMAGE_DAMAGED", "image cannot be decoded", exception);
        }
    }

    private static void requireSourcePixelsWithinPolicy(Dimensions dimensions, Policy policy) {
        long pixels;
        try {
            pixels = Math.multiplyExact((long) dimensions.width(), (long) dimensions.height());
        } catch (ArithmeticException exception) {
            throw rejected(
                    "FILE_PARSE_IMAGE_SOURCE_PIXEL_LIMIT_EXCEEDED",
                    "source image pixel count exceeds policy",
                    exception
            );
        }
        if (pixels > policy.maxSourcePixels()) {
            throw rejected(
                    "FILE_PARSE_IMAGE_SOURCE_PIXEL_LIMIT_EXCEEDED",
                    "source image pixel count exceeds policy"
            );
        }
    }

    private static BufferedImage scale(BufferedImage source, Policy policy) {
        long sourcePixels = Math.multiplyExact((long) source.getWidth(), (long) source.getHeight());
        double scale = Math.min(1.0d, Math.min(
                Math.min(
                        (double) policy.maxWidth() / (double) source.getWidth(),
                        (double) policy.maxHeight() / (double) source.getHeight()
                ),
                Math.sqrt((double) policy.maxPixels() / (double) sourcePixels)
        ));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        while (Math.multiplyExact((long) width, (long) height) > policy.maxPixels()) {
            if (width >= height && width > 1) {
                width--;
            } else if (height > 1) {
                height--;
            } else {
                throw rejected("FILE_PARSE_IMAGE_PIXEL_LIMIT_EXCEEDED", "normalized image pixel count exceeds policy");
            }
        }
        if (width == source.getWidth() && height == source.getHeight()) {
            return ensureRgb(source);
        }
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    private static BufferedImage ensureRgb(BufferedImage source) {
        if (source.getType() == BufferedImage.TYPE_INT_RGB) {
            return source;
        }
        BufferedImage target = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    private static byte[] pngBytes(BufferedImage image) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", output)) {
            throw new IOException("PNG writer is unavailable");
        }
        return output.toByteArray();
    }

    private static EncodedImage encodeWithinBudget(BufferedImage image, long maxOutputBytes) throws IOException {
        byte[] png = pngBytes(image);
        if (png.length <= maxOutputBytes) {
            return new EncodedImage("image/png", image.getWidth(), image.getHeight(), png);
        }
        BufferedImage current = ensureRgb(image);
        while (true) {
            for (float quality : JPEG_QUALITIES) {
                byte[] jpeg = jpegBytes(current, quality);
                if (jpeg.length <= maxOutputBytes) {
                    return new EncodedImage("image/jpeg", current.getWidth(), current.getHeight(), jpeg);
                }
            }
            if (current.getWidth() <= MIN_REDUCED_DIMENSION || current.getHeight() <= MIN_REDUCED_DIMENSION) {
                throw rejected("FILE_PARSE_IMAGE_BYTE_LIMIT_EXCEEDED", "normalized image byte size exceeds policy");
            }
            current = resize(current,
                    Math.max(MIN_REDUCED_DIMENSION, (int) Math.floor(current.getWidth() * 0.85d)),
                    Math.max(MIN_REDUCED_DIMENSION, (int) Math.floor(current.getHeight() * 0.85d)));
        }
    }

    private static byte[] jpegBytes(BufferedImage image, float quality) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IOException("JPEG writer is unavailable");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ImageOutputStream imageOutput = ImageIO.createImageOutputStream(output)) {
            writer.setOutput(imageOutput);
            ImageWriteParam parameters = writer.getDefaultWriteParam();
            parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            parameters.setCompressionQuality(quality);
            writer.write(null, new javax.imageio.IIOImage(image, null, null), parameters);
        } finally {
            writer.dispose();
        }
        return output.toByteArray();
    }

    private static BufferedImage resize(BufferedImage source, int width, int height) {
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    private static BufferedImage applyExifOrientation(BufferedImage image, int orientation) {
        return switch (orientation) {
            case 3 -> rotate(image, Math.PI, image.getWidth(), image.getHeight());
            case 6 -> rotate(image, Math.PI / 2.0d, image.getHeight(), image.getWidth());
            case 8 -> rotate(image, -Math.PI / 2.0d, image.getHeight(), image.getWidth());
            default -> image;
        };
    }

    private static BufferedImage rotate(
            BufferedImage image,
            double radians,
            int targetWidth,
            int targetHeight
    ) {
        BufferedImage target = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
        AffineTransform transform = new AffineTransform();
        transform.translate((double) targetWidth / 2.0d, (double) targetHeight / 2.0d);
        transform.rotate(radians);
        transform.translate((double) -image.getWidth() / 2.0d, (double) -image.getHeight() / 2.0d);
        AffineTransformOp op = new AffineTransformOp(transform, AffineTransformOp.TYPE_BILINEAR);
        op.filter(ensureRgb(image), target);
        return target;
    }

    private static int readExifOrientation(byte[] bytes) {
        if (bytes.length < 4 || (bytes[0] & 0xFF) != 0xFF || (bytes[1] & 0xFF) != 0xD8) {
            return 1;
        }
        int offset = 2;
        while (offset + 4 < bytes.length && (bytes[offset] & 0xFF) == 0xFF) {
            int marker = bytes[offset + 1] & 0xFF;
            offset += 2;
            if (marker == 0xD9 || marker == 0xDA) {
                return 1;
            }
            if (offset + 2 > bytes.length) {
                return 1;
            }
            int length = readUnsignedShort(bytes, offset);
            if (length < 2 || offset + length > bytes.length) {
                return 1;
            }
            if (marker == 0xE1 && length >= 8 && hasExifHeader(bytes, offset + 2)) {
                return tiffOrientation(bytes, offset + 8, length - 8);
            }
            offset += length;
        }
        return 1;
    }

    private static boolean hasExifHeader(byte[] bytes, int offset) {
        return offset + 6 <= bytes.length
                && bytes[offset] == 'E'
                && bytes[offset + 1] == 'x'
                && bytes[offset + 2] == 'i'
                && bytes[offset + 3] == 'f'
                && bytes[offset + 4] == 0
                && bytes[offset + 5] == 0;
    }

    private static int tiffOrientation(byte[] bytes, int tiffOffset, int tiffLength) {
        if (tiffOffset + 8 > bytes.length || tiffLength < 8) {
            return 1;
        }
        boolean littleEndian;
        if (bytes[tiffOffset] == 'I' && bytes[tiffOffset + 1] == 'I') {
            littleEndian = true;
        } else if (bytes[tiffOffset] == 'M' && bytes[tiffOffset + 1] == 'M') {
            littleEndian = false;
        } else {
            return 1;
        }
        int firstIfdOffset = readInt(bytes, tiffOffset + 4, littleEndian);
        int ifdOffset = tiffOffset + firstIfdOffset;
        if (firstIfdOffset < 8 || ifdOffset + 2 > bytes.length || ifdOffset >= tiffOffset + tiffLength) {
            return 1;
        }
        int entryCount = readUnsignedShort(bytes, ifdOffset, littleEndian);
        int entryOffset = ifdOffset + 2;
        for (int i = 0; i < entryCount; i++) {
            int current = entryOffset + i * 12;
            if (current + 12 > bytes.length || current + 12 > tiffOffset + tiffLength) {
                return 1;
            }
            int tag = readUnsignedShort(bytes, current, littleEndian);
            if (tag == 0x0112) {
                return readUnsignedShort(bytes, current + 8, littleEndian);
            }
        }
        return 1;
    }

    private static int readUnsignedShort(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 8) | (bytes[offset + 1] & 0xFF);
    }

    private static int readUnsignedShort(byte[] bytes, int offset, boolean littleEndian) {
        if (littleEndian) {
            return (bytes[offset] & 0xFF) | ((bytes[offset + 1] & 0xFF) << 8);
        }
        return readUnsignedShort(bytes, offset);
    }

    private static int readInt(byte[] bytes, int offset, boolean littleEndian) {
        if (littleEndian) {
            return (bytes[offset] & 0xFF)
                    | ((bytes[offset + 1] & 0xFF) << 8)
                    | ((bytes[offset + 2] & 0xFF) << 16)
                    | ((bytes[offset + 3] & 0xFF) << 24);
        }
        return ((bytes[offset] & 0xFF) << 24)
                | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8)
                | (bytes[offset + 3] & 0xFF);
    }

    private static FileParseInputRejectedException rejected(String code, String message) {
        return new FileParseInputRejectedException(code, message);
    }

    private static FileParseInputRejectedException rejected(String code, String message, Throwable cause) {
        return new FileParseInputRejectedException(code, message, cause);
    }

    private record Dimensions(int width, int height) {
    }

    private record EncodedImage(String contentType, int width, int height, byte[] bytes) {
    }

    public record Policy(int maxWidth, int maxHeight, long maxPixels, long maxSourcePixels, long maxOutputBytes) {

        public Policy(int maxWidth, int maxHeight, long maxPixels) {
            this(maxWidth, maxHeight, maxPixels, DEFAULT_MAX_SOURCE_PIXELS, Long.MAX_VALUE);
        }

        public Policy(int maxWidth, int maxHeight, long maxPixels, long maxSourcePixels) {
            this(maxWidth, maxHeight, maxPixels, maxSourcePixels, Long.MAX_VALUE);
        }

        public Policy {
            if (maxWidth < 1 || maxHeight < 1 || maxPixels < 1 || maxSourcePixels < 1 || maxOutputBytes < 1) {
                throw new IllegalArgumentException("image policy limits must be positive");
            }
        }
    }

    public record NormalizedImage(
            String contentType,
            int width,
            int height,
            long sizeBytes,
            String checksumSha256,
            byte[] bytes,
            io.saasforge.fileparsing.core.preprocess.FileParseAffineGeometry geometry
    ) {

        public NormalizedImage {
            if (!"image/png".equals(contentType) && !"image/jpeg".equals(contentType)) {
                throw new IllegalArgumentException("normalized contentType must be image/png or image/jpeg");
            }
            if (width < 1 || height < 1 || sizeBytes < 0) {
                throw new IllegalArgumentException("normalized image dimensions and size must be valid");
            }
            checksumSha256 = requireText(checksumSha256, "checksumSha256");
            bytes = Arrays.copyOf(requireBytes(bytes), bytes.length);
        }

        @Override
        public byte[] bytes() {
            return Arrays.copyOf(bytes, bytes.length);
        }
    }

    private static byte[] requireBytes(byte[] value) {
        if (value == null) {
            throw new IllegalArgumentException("bytes must not be null");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
