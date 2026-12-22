package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ImageFileParseInputAdapterTest {

    private final ImageFileParseInputAdapter adapter = new ImageFileParseInputAdapter();

    @Test void sharedDimensionsPreserveExactPngAndWebpFrames() {
        byte[] png = new byte[24];
        byte[] signature={(byte)0x89,0x50,0x4e,0x47,0x0d,0x0a,0x1a,0x0a};
        System.arraycopy(signature,0,png,0,signature.length);png[19]=2;png[23]=3;
        var dimensions=ImageFileParseInputAdapter.inspectDimensions("image/png",png);
        assertThat(dimensions.width()).isEqualTo(2);assertThat(dimensions.height()).isEqualTo(3);
        var webp=ImageFileParseInputAdapter.inspectDimensions("image/webp",lossyWebpHeader(800,600));
        assertThat(webp.width()).isEqualTo(800);assertThat(webp.height()).isEqualTo(600);
        assertThatThrownBy(() -> ImageFileParseInputAdapter.inspectDimensions("image/webp",png)).hasMessage("content type magic mismatch");
    }

    @Test
    void inspectsPngHeaderDimensionsAndMarksItLocallyProcessable() {
        FileParseInputInspection inspection = adapter.inspect("image/png", pngHeader(640, 480));

        assertThat(inspection.canonicalContentType()).isEqualTo("image/png");
        assertThat(inspection.pageCount()).isEqualTo(1);
        assertThat(inspection.maxPixelsPerPage()).isEqualTo(307_200);
        assertThat(inspection.locallyProcessable()).isTrue();
    }

    @Test
    void inspectsJpegStartOfFrameDimensionsAndMarksItLocallyProcessable() {
        FileParseInputInspection inspection = adapter.inspect("image/jpeg", jpegHeader(1024, 768));

        assertThat(inspection.canonicalContentType()).isEqualTo("image/jpeg");
        assertThat(inspection.pageCount()).isEqualTo(1);
        assertThat(inspection.maxPixelsPerPage()).isEqualTo(786_432);
        assertThat(inspection.locallyProcessable()).isTrue();
    }

    @Test
    void inspectsLossyWebpHeaderDimensionsAndMarksItLocallyProcessable() {
        FileParseInputInspection inspection = adapter.inspect("image/webp", lossyWebpHeader(800, 600));

        assertThat(inspection.canonicalContentType()).isEqualTo("image/webp");
        assertThat(inspection.pageCount()).isEqualTo(1);
        assertThat(inspection.maxPixelsPerPage()).isEqualTo(480_000);
        assertThat(inspection.locallyProcessable()).isTrue();
    }

    @Test
    void rejectsContentTypeThatDoesNotMatchMagicBytes() {
        assertThatThrownBy(() -> adapter.inspect("image/png", jpegHeader(320, 240)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("magic");
    }

    private static byte[] pngHeader(int width, int height) {
        byte[] bytes = new byte[33];
        bytes[0] = (byte) 0x89;
        bytes[1] = 0x50;
        bytes[2] = 0x4E;
        bytes[3] = 0x47;
        bytes[4] = 0x0D;
        bytes[5] = 0x0A;
        bytes[6] = 0x1A;
        bytes[7] = 0x0A;
        writeInt(bytes, 16, width);
        writeInt(bytes, 20, height);
        return bytes;
    }

    private static byte[] jpegHeader(int width, int height) {
        return new byte[]{
                (byte) 0xFF, (byte) 0xD8,
                (byte) 0xFF, (byte) 0xE0, 0x00, 0x10,
                'J', 'F', 'I', 'F', 0x00,
                0x01, 0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
                (byte) 0xFF, (byte) 0xC0, 0x00, 0x11,
                0x08,
                (byte) ((height >>> 8) & 0xFF), (byte) (height & 0xFF),
                (byte) ((width >>> 8) & 0xFF), (byte) (width & 0xFF),
                0x03
        };
    }

    private static byte[] lossyWebpHeader(int width, int height) {
        byte[] bytes = new byte[30];
        bytes[0] = 'R';
        bytes[1] = 'I';
        bytes[2] = 'F';
        bytes[3] = 'F';
        bytes[8] = 'W';
        bytes[9] = 'E';
        bytes[10] = 'B';
        bytes[11] = 'P';
        bytes[12] = 'V';
        bytes[13] = 'P';
        bytes[14] = '8';
        bytes[15] = ' ';
        bytes[23] = (byte) 0x9D;
        bytes[24] = 0x01;
        bytes[25] = 0x2A;
        bytes[26] = (byte) (width & 0xFF);
        bytes[27] = (byte) ((width >>> 8) & 0x3F);
        bytes[28] = (byte) (height & 0xFF);
        bytes[29] = (byte) ((height >>> 8) & 0x3F);
        return bytes;
    }

    private static void writeInt(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) ((value >>> 24) & 0xFF);
        bytes[offset + 1] = (byte) ((value >>> 16) & 0xFF);
        bytes[offset + 2] = (byte) ((value >>> 8) & 0xFF);
        bytes[offset + 3] = (byte) (value & 0xFF);
    }
}
