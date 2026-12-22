package io.saasforge.pdf.adapter.pdf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDFormContentStream;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class PdfBoxPageLayoutTest {

    @Test
    void keepsDistantColumnsAndLabelValuesInSeparateBlocksInVisualRowOrder() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(400, 500));
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                writeText(stream, "Right lower", 230, 430);
                writeText(stream, "Right upper", 230, 450);
                writeText(stream, "Left lower", 30, 430);
                writeText(stream, "Left upper", 30, 450);
                writeText(stream, "Reference", 30, 350);
                writeText(stream, "42", 110, 350);
            }
            try (var document = reload(source)) {
                var blocks = PdfBoxPageLayout.extract(document, 0).blocks();
                assertThat(blocks).extracting(PdfBoxPageLayout.Block::text)
                        .containsExactly("Left upper", "Right upper", "Left lower", "Right lower", "Reference", "42");
                assertThat(blocks.get(0).right()).isLessThan(blocks.get(1).left());
                assertThat(blocks.get(0).bottom()).isLessThan(blocks.get(2).top());
                assertThat(blocks.get(4).right()).isLessThan(blocks.get(5).left());
            }
        }
    }

    @Test
    void separatesTightLabelValueGuttersAndPreservesOrdinaryWordSpaces() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(200, 200));
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
                float valueX = 20 + font.getStringWidth("Reference") * 12 / 1000 + 16;
                writeText(stream, "Reference", 20, 150, 12);
                writeText(stream, "16", valueX, 150, 12);
                writeText(stream, "Ordinary spaced phrase", 20, 120, 12);
            }
            try (var document = reload(source)) {
                assertThat(PdfBoxPageLayout.extract(document, 0).blocks())
                        .extracting(PdfBoxPageLayout.Block::text)
                        .containsExactly("Reference", "16", "Ordinary spaced phrase");
            }
        }
    }

    @ParameterizedTest
    @CsvSource({
        "0,   0.15, 0.50, 0.184, 0.57",
        "90,  0.43, 0.15, 0.50,  0.184",
        "180, 0.816, 0.43, 0.85, 0.50",
        "270, 0.50, 0.816, 0.57, 0.85"
    })
    void mapsTextToDisplayedCropWithNonZeroOrigin(
            int rotation, double left, double top, double right, double bottom) throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(-80, -50, 400, 350));
            page.setCropBox(new PDRectangle(40, 60, 200, 100));
            page.setRotation(rotation);
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                // Crop-relative baseline (30, 43). A 10-point Helvetica H is about 7 points high and wide.
                writeText(stream, "H", 70, 103);
                writeText(stream, "Outside", 5, 125);
            }
            try (var document = reload(source)) {
                var blocks = PdfBoxPageLayout.extract(document, 0).blocks();
                assertThat(blocks).extracting(PdfBoxPageLayout.Block::text).containsExactly("H");
                var block = blocks.getFirst();
                assertThat(block.left()).isCloseTo(left, within(0.022));
                assertThat(block.top()).isCloseTo(top, within(0.022));
                assertThat(block.right()).isCloseTo(right, within(0.022));
                assertThat(block.bottom()).isCloseTo(bottom, within(0.022));
            }
        }
    }

    @Test
    void clipsPartialTextToEffectiveIntersectionOfCropAndMediaBox() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(100, 100));
            page.setCropBox(new PDRectangle(40, 20, 100, 60));
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                writeText(stream, "H", 96, 50);
                writeText(stream, "Outside", 110, 50);
            }
            try (var document = reload(source)) {
                var blocks = PdfBoxPageLayout.extract(document, 0).blocks();
                assertThat(blocks).extracting(PdfBoxPageLayout.Block::text).containsExactly("H");
                assertThat(blocks.getFirst().right()).isEqualTo(1.0);
                assertThat(blocks.getFirst().left()).isBetween(0.93, 0.96);
            }
        }
    }

    @Test
    void appliesTransformedClippingAndRestoresThePreviousClip() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(200, 200));
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                stream.saveGraphicsState();
                stream.addRect(0, 0, 20, 20);
                stream.clip();
                writeText(stream, "Clipped hidden text", 50, 150);
                stream.restoreGraphicsState();

                stream.saveGraphicsState();
                stream.transform(Matrix.getTranslateInstance(50, 0));
                stream.addRect(0, 130, 4, 20);
                stream.clip();
                writeText(stream, "H", 0, 140);
                stream.restoreGraphicsState();

                writeText(stream, "Visible after restore", 50, 100);
            }
            try (var document = reload(source)) {
                var blocks = PdfBoxPageLayout.extract(document, 0).blocks();
                assertThat(blocks).extracting(PdfBoxPageLayout.Block::text)
                        .containsExactly("H", "Visible after restore");
                assertThat(blocks.getFirst().right()).isCloseTo(0.27, within(0.0001));
                assertThat(blocks.getFirst().left()).isBetween(0.25, 0.26);
            }
        }
    }

    @Test
    void excludesGlyphsInsideEvenOddClipHoles() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(200, 200));
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                stream.addRect(0, 0, 200, 200);
                stream.addRect(40, 80, 40, 40);
                stream.clipEvenOdd();
                writeText(stream, "Hidden", 45, 100);
                writeText(stream, "Visible", 90, 100);
            }
            try (var document = reload(source)) {
                assertThat(PdfBoxPageLayout.extract(document, 0).blocks())
                        .extracting(PdfBoxPageLayout.Block::text).containsExactly("Visible");
            }
        }
    }

    @Test
    void rejectsTextClippingInsteadOfExtractingTheHiddenText() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(200, 200));
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                stream.setRenderingMode(RenderingMode.NEITHER_CLIP);
                writeText(stream, "H", 5, 10);
                stream.setRenderingMode(RenderingMode.FILL);
                writeText(stream, "Hidden outside the glyph clip", 50, 150);
            }
            try (var document = reload(source)) {
                var rendered = new PDFRenderer(document).renderImage(0);
                int[] pixels = rendered.getRGB(0, 0, 200, 200, null, 0, 200);
                assertThat(Arrays.stream(pixels).allMatch(pixel -> (pixel & 0xffffff) == 0xffffff)).isTrue();
                assertThatThrownBy(() -> PdfBoxPageLayout.extract(document, 0))
                        .isInstanceOf(PdfBoxPageLayout.TextClipUnsupportedException.class);
            }
        }
    }

    @Test
    void keepsValidFormTextAndAppliesTheFormsOwnClip() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(200, 200));
            source.addPage(page);
            var form = new PDFormXObject(source);
            form.setResources(new PDResources());
            form.setBBox(new PDRectangle(100, 100));
            try (var stream = new PDFormContentStream(form)) {
                stream.addRect(10, 50, 55, 30);
                stream.clip();
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
                stream.newLineAtOffset(12, 62);
                stream.showText("Visible");
                stream.newLineAtOffset(0, -25);
                stream.showText("Hidden");
                stream.endText();
            }
            try (var stream = new PDPageContentStream(source, page)) {
                stream.saveGraphicsState();
                stream.transform(Matrix.getTranslateInstance(100, 50));
                stream.drawForm(form);
                stream.restoreGraphicsState();
                writeText(stream, "Outside form", 15, 30);
            }
            try (var document = reload(source)) {
                var blocks = PdfBoxPageLayout.extract(document, 0).blocks();
                assertThat(blocks).extracting(PdfBoxPageLayout.Block::text)
                        .containsExactly("Visible", "Outside form");
                assertThat(blocks.getFirst().left()).isBetween(0.56, 0.57);
            }
        }
    }

    @Test
    void rejectsMissingDrawObjectInsteadOfReportingAnEmptyPage() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(200, 200));
            page.setResources(new PDResources());
            source.addPage(page);
            writeRawContents(source, page, "q /MissingForm Do Q\n");
            try (var document = reload(source)) {
                assertThatThrownBy(() -> PdfBoxPageLayout.extract(document, 0))
                        .isInstanceOf(IOException.class).hasMessage("PDF_LAYOUT_XOBJECT_INVALID");
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "BT /MissingFont 12 Tf 20 50 Td (Text) Tj ET",
        "/MissingGraphicsState gs"
    })
    void rejectsOtherMissingReferencedResources(String commands) throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage();
            page.setResources(new PDResources());
            source.addPage(page);
            writeRawContents(source, page, commands);
            try (var document = reload(source)) {
                assertThatThrownBy(() -> PdfBoxPageLayout.extract(document, 0))
                        .isInstanceOf(IOException.class).hasMessage("PDF_LAYOUT_RESOURCE_INVALID");
            }
        }
    }

    @Test
    void matchesDisplayedWidthOfAnExplicitlyRescaledSubstituteGlyph() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage(new PDRectangle(200, 200));
            var font = new COSDictionary();
            font.setItem(COSName.TYPE, COSName.FONT);
            font.setItem(COSName.SUBTYPE, COSName.TYPE1);
            font.setName(COSName.BASE_FONT, "LayoutFixtureUnavailableFont");
            font.setInt(COSName.FIRST_CHAR, 72);
            font.setInt(COSName.LAST_CHAR, 72);
            var widths = new COSArray();
            widths.add(COSInteger.get(8000));
            font.setItem(COSName.WIDTHS, widths);
            var resources = new PDResources();
            resources.put(COSName.getPDFName("FixtureFont"), new PDType1Font(font));
            page.setResources(resources);
            source.addPage(page);
            writeRawContents(source, page, "BT /FixtureFont 16 Tf 10 100 Td (H) Tj ET\n");
            try (var document = reload(source)) {
                var rendered = new PDFRenderer(document).renderImage(0);
                int rightmostInk = -1;
                for (int y = 0; y < rendered.getHeight(); y++) {
                    for (int x = 0; x < rendered.getWidth(); x++) {
                        if ((rendered.getRGB(x, y) & 0xffffff) != 0xffffff) {
                            rightmostInk = Math.max(rightmostInk, x);
                        }
                    }
                }
                assertThat(rightmostInk).isGreaterThan(90);
                var blocks = PdfBoxPageLayout.extract(document, 0).blocks();
                assertThat(blocks).extracting(PdfBoxPageLayout.Block::text).containsExactly("H");
                assertThat(blocks.getFirst().right() * rendered.getWidth())
                        .isCloseTo(rightmostInk, within(2.0));
            }
        }
    }

    @Test
    void usesPhysicalPageIndexForNativeImageOnlyAndMixedPages() throws IOException {
        try (var source = new PDDocument()) {
            var nativePage = new PDPage();
            var scannedPage = new PDPage();
            var mixedPage = new PDPage();
            source.addPage(nativePage);
            source.addPage(scannedPage);
            source.addPage(mixedPage);
            var image = new BufferedImage(10, 10, BufferedImage.TYPE_BYTE_GRAY);
            var pdfImage = LosslessFactory.createFromImage(source, image);
            try (var stream = new PDPageContentStream(source, nativePage)) {
                writeText(stream, "Native", 35, 670);
            }
            try (var stream = new PDPageContentStream(source, scannedPage)) {
                stream.drawImage(pdfImage, 0, 0, 500, 700);
                stream.setRenderingMode(RenderingMode.NEITHER);
                writeText(stream, "Hidden scan layer", 35, 670);
            }
            try (var stream = new PDPageContentStream(source, mixedPage)) {
                stream.drawImage(pdfImage, 10, 20, 500, 600);
                writeText(stream, "Caption", 35, 670);
            }
            try (var document = reload(source)) {
                assertThat(PdfBoxPageLayout.extract(document, 0).blocks())
                        .extracting(PdfBoxPageLayout.Block::text).containsExactly("Native");
                assertThat(PdfBoxPageLayout.extract(document, 1).blocks()).isEmpty();
                assertThat(PdfBoxPageLayout.extract(document, 2).blocks())
                        .extracting(PdfBoxPageLayout.Block::text).containsExactly("Caption");
                assertThatThrownBy(() -> PdfBoxPageLayout.extract(document, 3))
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void honorsContentExtractionPermissionOnReadableEncryptedPages(boolean canExtract) throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage();
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                writeText(stream, "Protected native text", 35, 670);
            }
            var permission = new AccessPermission();
            permission.setCanExtractContent(canExtract);
            source.protect(new StandardProtectionPolicy("fixture-owner", "", permission));
            try (var document = reload(source)) {
                assertThat(document.isEncrypted()).isTrue();
                assertThat(document.getCurrentAccessPermission().canExtractContent()).isEqualTo(canExtract);
                if (canExtract) {
                    assertThat(PdfBoxPageLayout.extract(document, 0).blocks())
                            .extracting(PdfBoxPageLayout.Block::text).containsExactly("Protected native text");
                } else {
                    assertThatThrownBy(() -> PdfBoxPageLayout.extract(document, 0))
                            .isInstanceOf(IllegalArgumentException.class).hasMessage("PDF_EXTRACTION_DENIED");
                }
            }
        }
    }

    @Test
    void rejectsAPathologicallyDensePageBeforeReturningPartialBlocks() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage();
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                writeText(stream, "H".repeat(200_000), 35, 670);
            }
            try (var document = reload(source)) {
                assertThatThrownBy(() -> PdfBoxPageLayout.extract(document, 0))
                        .isInstanceOf(IllegalArgumentException.class);
            }
        }
    }

    @Test
    void rejectsExcessiveContentOperatorsEvenOnPagesWithNoGlyphs() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage();
            source.addPage(page);
            writeRawContents(source, page, "q Q\n".repeat(200_001));
            try (var document = reload(source)) {
                assertThatThrownBy(() -> PdfBoxPageLayout.extract(document, 0))
                        .isInstanceOf(IllegalArgumentException.class).hasMessage("PDF_NATIVE_LAYOUT_LIMIT");
            }
        }
    }

    @Test
    void honorsInterruptionWithoutClearingTheThreadFlag() throws IOException {
        try (var source = new PDDocument()) {
            var page = new PDPage();
            source.addPage(page);
            try (var stream = new PDPageContentStream(source, page)) {
                writeText(stream, "Native text", 35, 670);
            }
            try (var document = reload(source)) {
                Thread.currentThread().interrupt();
                try {
                    assertThatThrownBy(() -> PdfBoxPageLayout.extract(document, 0))
                            .isInstanceOf(IOException.class).hasMessage("PDF_NATIVE_LAYOUT_INTERRUPTED");
                    assertThat(Thread.currentThread().isInterrupted()).isTrue();
                } finally {
                    Thread.interrupted();
                }
            }
        }
    }

    private static void writeText(PDPageContentStream stream, String text, int x, int y) throws IOException {
        writeText(stream, text, x, y, 10);
    }

    private static void writeText(PDPageContentStream stream, String text, float x, float y, int fontSize)
            throws IOException {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), fontSize);
        stream.newLineAtOffset(x, y);
        stream.showText(text);
        stream.endText();
    }

    private static void writeRawContents(PDDocument document, PDPage page, String contents) throws IOException {
        var pdfStream = new PDStream(document);
        try (var stream = pdfStream.createOutputStream(COSName.FLATE_DECODE)) {
            stream.write(contents.getBytes(StandardCharsets.US_ASCII));
        }
        page.setContents(pdfStream);
    }

    private static PDDocument reload(PDDocument source) throws IOException {
        var bytes = new ByteArrayOutputStream();
        source.save(bytes);
        return Loader.loadPDF(bytes.toByteArray());
    }
}
