package io.saasforge.pdf.adapter.pdf;

import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSInteger;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfBoxDocumentInspectionAdapterTest {

    private final PdfBoxDocumentInspectionAdapter adapter = new PdfBoxDocumentInspectionAdapter();

    @Test
    void reportsOneBasedPageNumbersCropBoxPointDimensionsAndNormalizedRotations() throws Exception {
        byte[] pdfBytes = createDocument(
                new PageSpec("210.50", "297.25", 0),
                new PageSpec("72", "144", 90),
                new PageSpec("210.50", "297.25", 180),
                new PageSpec("72", "144", 270)
        );
        byte[] originalBytes = Arrays.copyOf(pdfBytes, pdfBytes.length);

        PdfDocumentInspectionPort.PdfDocumentMetadata metadata = adapter.inspect(pdfBytes);

        assertThat(pdfBytes).containsExactly(originalBytes);
        assertThat(metadata.pageCount()).isEqualTo(4);
        assertThat(metadata.pages()).containsExactly(
                new PdfDocumentInspectionPort.PdfPageMetadata(1,
                        new BigDecimal("210.5"), new BigDecimal("297.25"), 0),
                new PdfDocumentInspectionPort.PdfPageMetadata(2,
                        new BigDecimal("72.0"), new BigDecimal("144.0"), 90),
                new PdfDocumentInspectionPort.PdfPageMetadata(3,
                        new BigDecimal("210.5"), new BigDecimal("297.25"), 180),
                new PdfDocumentInspectionPort.PdfPageMetadata(4,
                        new BigDecimal("72.0"), new BigDecimal("144.0"), 270)
        );
        assertThatThrownBy(() -> metadata.pages().add(metadata.pages().getFirst()))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsEmptyAndCorruptPdfBytes() {
        assertThatThrownBy(() -> adapter.inspect(new byte[0]))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PDF");
        assertThatThrownBy(() -> adapter.inspect("not a PDF".getBytes()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("PDF");
    }

    @Test
    void rejectsEncryptedPdfBytesThatPdfBoxCannotOpenWithoutAPassword() throws Exception {
        byte[] encryptedPdf = createEncryptedDocument();

        assertThatThrownBy(() -> Loader.loadPDF(encryptedPdf))
                .isInstanceOf(InvalidPasswordException.class);
        assertThatThrownBy(() -> adapter.inspect(encryptedPdf))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("encrypted");
    }

    @Test
    void rejectsDocumentWithoutPages() throws Exception {
        assertThatThrownBy(() -> adapter.inspect(createEmptyDocument()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("page");
    }

    @Test
    void rejectsNonRightAngleRotation() throws Exception {
        assertThatThrownBy(() -> adapter.inspect(createDocument(new PageSpec("72", "144", 45))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rotation");
    }

    @Test
    void rejectsMissingOrNonPositivePageGeometry() throws Exception {
        assertInvalidGeometry(createDocumentWithCropBox(rectangle(0, 0, 0, 144)));
        assertInvalidGeometry(createDocumentWithCropBox(rectangle(0, 0, -72, 144)));
        assertInvalidGeometry(createDocumentWithCropBox(rectangle(0, 0, 72, 0)));
        assertInvalidGeometry(createDocumentWithCropBox(rectangle(0, 0, 72, -144)));
        assertInvalidGeometry(createDocument(new PDPage(new COSDictionary())));
    }

    @Test
    void rejectsNonFinitePageGeometry() throws Exception {
        assertInvalidGeometry(createDocumentWithCropBox(rectangle(0, 0, Float.NaN, 144)));
        assertInvalidGeometry(createDocumentWithCropBox(rectangle(0, 0, Float.POSITIVE_INFINITY, 144)));
    }

    @Test
    void rejectsFractionalAndNonNumericRawRotationValues() throws Exception {
        assertInvalidRotation(createDocumentWithRawRotation(new COSFloat(90.5f)));
        assertInvalidRotation(createDocumentWithRawRotation(new COSString("90")));
        assertInvalidRotation(createDocumentWithRawRotation(COSName.getPDFName("90")));
    }

    @Test
    void defaultsMissingRotationAndNormalizesSignedRightAngleValues() throws Exception {
        assertThat(adapter.inspect(createDocumentWithRawRotation(null)).pages().getFirst().rotation()).isZero();
        assertThat(adapter.inspect(createDocumentWithRawRotation(COSInteger.get(-90))).pages().getFirst().rotation())
                .isEqualTo(270);
        assertThat(adapter.inspect(createDocumentWithRawRotation(COSInteger.get(450))).pages().getFirst().rotation())
                .isEqualTo(90);
    }

    private static byte[] createDocument(PageSpec... pageSpecs) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            for (PageSpec pageSpec : pageSpecs) {
                PDPage page = new PDPage();
                page.setCropBox(new PDRectangle(
                        new BigDecimal(pageSpec.width()).floatValue(),
                        new BigDecimal(pageSpec.height()).floatValue()
                ));
                page.getCOSObject().setInt(COSName.ROTATE, pageSpec.rotation());
                document.addPage(page);
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private static byte[] createDocument(PDPage page) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.addPage(page);
            document.save(output);
            return output.toByteArray();
        }
    }

    private static byte[] createDocumentWithCropBox(COSArray cropBox) throws IOException {
        PDPage page = new PDPage();
        page.getCOSObject().setItem(COSName.CROP_BOX, cropBox);
        return createDocument(page);
    }

    private static byte[] createDocumentWithRawRotation(COSBase rotation) throws IOException {
        PDPage page = new PDPage(new PDRectangle(72, 144));
        if (rotation != null) {
            page.getCOSObject().setItem(COSName.ROTATE, rotation);
        }
        return createDocument(page);
    }

    private static COSArray rectangle(float lowerLeftX, float lowerLeftY, float upperRightX, float upperRightY) {
        COSArray rectangle = new COSArray();
        rectangle.add(new COSFloat(lowerLeftX));
        rectangle.add(new COSFloat(lowerLeftY));
        rectangle.add(new COSFloat(upperRightX));
        rectangle.add(new COSFloat(upperRightY));
        return rectangle;
    }

    private void assertInvalidGeometry(byte[] pdfBytes) {
        assertThatThrownBy(() -> adapter.inspect(pdfBytes))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("geometry");
    }

    private void assertInvalidRotation(byte[] pdfBytes) {
        assertThatThrownBy(() -> adapter.inspect(pdfBytes))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("rotation");
    }

    private static byte[] createEncryptedDocument() throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.protect(new StandardProtectionPolicy(
                    "owner-password", "user-password", new AccessPermission()
            ));
            document.save(output);
            return output.toByteArray();
        }
    }

    private static byte[] createEmptyDocument() throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            document.save(output);
            return output.toByteArray();
        }
    }

    private record PageSpec(String width, String height, int rotation) {
    }
}
