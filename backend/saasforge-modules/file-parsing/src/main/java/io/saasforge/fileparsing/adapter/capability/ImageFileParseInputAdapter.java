package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import io.saasforge.fileparsing.port.FileParseInputAdapter;

import java.util.Locale;
import java.util.Set;

public class ImageFileParseInputAdapter implements FileParseInputAdapter {

    private static final Set<String> SUPPORTED_CONTENT_TYPES = Set.of(
            "image/jpeg",
            "image/png",
            "image/webp"
    );

    @Override
    public String adapterCode() {
        return "builtin.image-input";
    }

    @Override
    public Set<String> supportedContentTypes() {
        return SUPPORTED_CONTENT_TYPES;
    }

    @Override
    public FileParseInputInspection inspect(String contentType, byte[] header) {
        String canonicalContentType = canonicalContentType(contentType);
        if (!SUPPORTED_CONTENT_TYPES.contains(canonicalContentType)) {
            throw new IllegalArgumentException("unsupported image content type");
        }
        ImageHeader imageHeader = inspectHeader(header);
        if (!canonicalContentType.equals(imageHeader.contentType())) {
            throw new IllegalArgumentException("content type magic mismatch");
        }
        return new FileParseInputInspection(
                canonicalContentType,
                1,
                imageHeader.pixels(),
                true
        );
    }

    public static Dimensions inspectDimensions(String contentType,byte[] header) {
        var actual=inspectHeader(header);
        if(!canonicalContentType(contentType).equals(actual.contentType()))throw new IllegalArgumentException("content type magic mismatch");
        return actual.dimensions();
    }

    private static ImageHeader inspectHeader(byte[] header) {
        requireHeader(header, 12);
        if (isPng(header)) {
            return new ImageHeader("image/png", new Dimensions(readInt(header,16),readInt(header,20)));
        }
        if (isJpeg(header)) {
            Dimensions dimensions = jpegDimensions(header);
            return new ImageHeader("image/jpeg",dimensions);
        }
        if (isWebp(header)) {
            Dimensions dimensions = webpDimensions(header);
            return new ImageHeader("image/webp",dimensions);
        }
        throw new IllegalArgumentException("image magic bytes are not supported");
    }

    private static Dimensions jpegDimensions(byte[] header) {
        int offset = 2;
        while (offset + 8 < header.length) {
            if ((header[offset] & 0xFF) != 0xFF) {
                offset++;
                continue;
            }
            int marker = header[offset + 1] & 0xFF;
            offset += 2;
            if (marker == 0xD8 || marker == 0xD9 || (marker >= 0xD0 && marker <= 0xD7)) {
                continue;
            }
            if (offset + 2 > header.length) {
                break;
            }
            int segmentLength = readUnsignedShort(header, offset);
            if (segmentLength < 2) {
                break;
            }
            if (isStartOfFrame(marker)) {
                if (offset + 7 > header.length) {
                    break;
                }
                int height = readUnsignedShort(header, offset + 3);
                int width = readUnsignedShort(header, offset + 5);
                return new Dimensions(width, height);
            }
            if (offset + segmentLength > header.length) {
                break;
            }
            offset += segmentLength;
        }
        throw new IllegalArgumentException("jpeg dimensions are unavailable");
    }

    private static Dimensions webpDimensions(byte[] header) {
        if (header.length >= 30 && header[12] == 'V' && header[13] == 'P'
                && header[14] == '8' && header[15] == 'X') {
            int width = 1 + readLittleEndian24(header, 24);
            int height = 1 + readLittleEndian24(header, 27);
            return new Dimensions(width, height);
        }
        if (header.length >= 30 && header[12] == 'V' && header[13] == 'P'
                && header[14] == '8' && header[15] == ' '
                && (header[23] & 0xFF) == 0x9D
                && header[24] == 0x01
                && header[25] == 0x2A) {
            int width = readLittleEndian14(header, 26);
            int height = readLittleEndian14(header, 28);
            return new Dimensions(width, height);
        }
        throw new IllegalArgumentException("webp dimensions are unavailable");
    }

    private static boolean isPng(byte[] header) {
        return header.length >= 24
                && (header[0] & 0xFF) == 0x89
                && header[1] == 0x50
                && header[2] == 0x4E
                && header[3] == 0x47
                && header[4] == 0x0D
                && header[5] == 0x0A
                && header[6] == 0x1A
                && header[7] == 0x0A;
    }

    private static boolean isJpeg(byte[] header) {
        return header.length >= 4
                && (header[0] & 0xFF) == 0xFF
                && (header[1] & 0xFF) == 0xD8;
    }

    private static boolean isWebp(byte[] header) {
        return header.length >= 16
                && header[0] == 'R'
                && header[1] == 'I'
                && header[2] == 'F'
                && header[3] == 'F'
                && header[8] == 'W'
                && header[9] == 'E'
                && header[10] == 'B'
                && header[11] == 'P';
    }

    private static boolean isStartOfFrame(int marker) {
        return marker == 0xC0
                || marker == 0xC1
                || marker == 0xC2
                || marker == 0xC3
                || marker == 0xC5
                || marker == 0xC6
                || marker == 0xC7
                || marker == 0xC9
                || marker == 0xCA
                || marker == 0xCB
                || marker == 0xCD
                || marker == 0xCE
                || marker == 0xCF;
    }

    private static long pixels(int width, int height) {
        if (width < 1 || height < 1) {
            throw new IllegalArgumentException("image dimensions must be positive");
        }
        return Math.multiplyExact((long) width, (long) height);
    }

    private static int readInt(byte[] bytes, int offset) {
        requireHeader(bytes, offset + 4);
        return ((bytes[offset] & 0xFF) << 24)
                | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8)
                | (bytes[offset + 3] & 0xFF);
    }

    private static int readUnsignedShort(byte[] bytes, int offset) {
        requireHeader(bytes, offset + 2);
        return ((bytes[offset] & 0xFF) << 8) | (bytes[offset + 1] & 0xFF);
    }

    private static int readLittleEndian24(byte[] bytes, int offset) {
        requireHeader(bytes, offset + 3);
        return (bytes[offset] & 0xFF)
                | ((bytes[offset + 1] & 0xFF) << 8)
                | ((bytes[offset + 2] & 0xFF) << 16);
    }

    private static int readLittleEndian14(byte[] bytes, int offset) {
        requireHeader(bytes, offset + 2);
        return ((bytes[offset] & 0xFF) | ((bytes[offset + 1] & 0x3F) << 8));
    }

    private static String canonicalContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        return contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }

    private static void requireHeader(byte[] header, int minimumLength) {
        if (header == null || header.length < minimumLength) {
            throw new IllegalArgumentException("file header is too short for image inspection");
        }
    }

    private record ImageHeader(String contentType,Dimensions dimensions) {
        long pixels() {return ImageFileParseInputAdapter.pixels(dimensions.width(),dimensions.height());}
    }

    public record Dimensions(int width,int height) {
        public Dimensions {pixels(width,height);}
    }
}
