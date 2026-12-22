package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfPageBoxSerializationTest {
    private static final JsonMapper JSON = new JsonMapper();

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void fractionalPageBoxesKeepTheSameProofBeforeAndAfterJsonPersistence(boolean normalize) throws Exception {
        byte[] bytes = fractionalPdf();
        var operation = new PdfBoxPreprocessOperation(normalize, FileParseWorkloadGuard.unlimited());
        var output = operation.executeAdmitted(new FileParsePreprocessOperation.Input(bytes, "application/pdf", 0), Map.of("dpi", 96));
        var tree = JSON.valueToTree(output.metadata());
        var box = normalize ? tree.path("pageBoxes").get(0) : tree.path("pdfPageBox");
        assertThat(CanonicalJson.toCanonicalString(box)).isEqualTo("[0,0,576,364.8,0,0,576,364.8,0,1]");
        assertThat(CanonicalJson.toCanonicalString(tree))
                .isEqualTo(CanonicalJson.toCanonicalString(JSON.readTree(JSON.writeValueAsString(output.metadata()))));
        if (normalize) {
            try (var document = Loader.loadPDF(output.bytes())) {
                assertThat(document.getNumberOfPages()).isEqualTo(2);
                assertThat(document.getPage(1).getCropBox().getHeight()).isEqualTo(364.8f);
            }
        } else {
            assertThat(output.geometry().outputWidth()).isEqualTo(768);
            assertThat(output.geometry().outputHeight()).isEqualTo(486);
        }
    }

    @Test
    void fractionalNormalizeStillPreservesNonzeroCropRotationAndUserUnit() throws Exception {
        byte[] bytes;
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var page = new PDPage(new PDRectangle(576, 364.8f));
            page.setCropBox(new PDRectangle(10.2f, 20.4f, 300.6f, 200.8f));
            page.setRotation(90);
            page.setUserUnit(1.2f);
            document.addPage(page);
            document.save(output);
            bytes = output.toByteArray();
        }
        var output = new PdfBoxPreprocessOperation(true, FileParseWorkloadGuard.unlimited())
                .executeAdmitted(new FileParsePreprocessOperation.Input(bytes, "application/pdf", null), Map.of());
        assertThat(CanonicalJson.toCanonicalString(JSON.valueToTree(output.metadata()).path("pageBoxes").get(0)))
                .isEqualTo("[10.2,20.4,300.6,200.8,0,0,576,364.8,90,1.2]");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nonfinitePageDimensionsRemainRejected(boolean normalize) throws Exception {
        String bound = "300000000000000000000000000000000000000.0";
        byte[] malformed = ("%PDF-1.4\n1 0 obj <</Type /Catalog /Pages 2 0 R>> endobj\n"
                + "2 0 obj <</Type /Pages /Kids [3 0 R] /Count 1>> endobj\n"
                + "3 0 obj <</Type /Page /Parent 2 0 R /MediaBox [-" + bound + " 0 " + bound + " 100]>> endobj\n"
                + "trailer <</Root 1 0 R>>\n%%EOF").getBytes(StandardCharsets.US_ASCII);
        try (var document = Loader.loadPDF(malformed)) {
            assertThat(Float.isFinite(document.getPage(0).getCropBox().getWidth())).isFalse();
        }
        assertThatThrownBy(() -> new PdfBoxPreprocessOperation(normalize, FileParseWorkloadGuard.unlimited())
                .executeAdmitted(new FileParsePreprocessOperation.Input(malformed, "application/pdf", 0), Map.of("dpi", 96)))
                .isInstanceOf(FileParsePreprocessFailure.class);
    }

    @Test
    void decimalMetadataDoesNotRelaxPagePixelAndInputBudgets() throws Exception {
        byte[] bytes = fractionalPdf();
        var operation = new PdfBoxPreprocessOperation(false, FileParseWorkloadGuard.unlimited());
        var input = new FileParsePreprocessOperation.Input(bytes, "application/pdf", 0);
        assertThatThrownBy(() -> operation.executeAdmitted(input, Map.of("maxPages", 1)))
                .hasMessage("FILE_PARSE_PDF_PAGE_LIMIT_EXCEEDED");
        assertThatThrownBy(() -> operation.executeAdmitted(input, Map.of("maxPixels", 100)))
                .hasMessage("FILE_PARSE_PDF_PIXEL_LIMIT");
        assertThatThrownBy(() -> operation.executeAdmitted(new FileParsePreprocessOperation.Input(bytes, "image/png", 0), Map.of()))
                .hasMessage("FILE_PARSE_PDF_INPUT_LIMIT");
    }

    private static byte[] fractionalPdf() throws Exception {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            document.addPage(new PDPage(new PDRectangle(576, 364.8f)));
            document.addPage(new PDPage(new PDRectangle(576, 364.8f)));
            document.save(output);
            return output.toByteArray();
        }
    }
}
