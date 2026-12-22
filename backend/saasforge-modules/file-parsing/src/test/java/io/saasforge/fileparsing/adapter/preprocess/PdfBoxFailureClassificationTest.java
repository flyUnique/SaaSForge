package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfBoxFailureClassificationTest {
    @Test void actualRendererIOExceptionBecomesTypedRenderFailure() throws Exception {
        var operation = new PdfBoxPreprocessOperation(false, FileParseWorkloadGuard.unlimited(), document -> new PDFRenderer(document) {
            @Override public java.awt.image.BufferedImage renderImageWithDPI(int page, float dpi, ImageType type) throws IOException {
                throw new IOException("injected renderer font/resource failure");
            }
        });
        assertThatThrownBy(() -> operation.execute(input(), Map.of())).isInstanceOfSatisfying(FileParsePreprocessFailure.class, failure -> {
            assertThat(failure.kind()).isEqualTo(FileParsePreprocessFailure.Kind.FONT_RENDER);
            assertThat(failure.code()).isEqualTo("FILE_PARSE_PDF_RENDER_FAILED");
        });
    }
    @Test void typedHardFailuresAndUnknownRuntimeFailuresAreNeverRetaggedAsRenderFailures() throws Exception {
        for (var kind : java.util.List.of(FileParsePreprocessFailure.Kind.AUTHORIZATION, FileParsePreprocessFailure.Kind.BUDGET,
                FileParsePreprocessFailure.Kind.SOURCE, FileParsePreprocessFailure.Kind.GEOMETRY)) {
            var denied = new FileParsePreprocessFailure(kind, "HARD_FAILURE", null);
            var operation = new PdfBoxPreprocessOperation(false, FileParseWorkloadGuard.unlimited(), document -> { throw denied; });
            assertThatThrownBy(() -> operation.execute(input(), Map.of())).isSameAs(denied);
        }
        var unknown = new IllegalArgumentException("malformed source object");
        var operation = new PdfBoxPreprocessOperation(false, FileParseWorkloadGuard.unlimited(), document -> { throw unknown; });
        assertThatThrownBy(() -> operation.execute(input(), Map.of())).isSameAs(unknown);
        assertThatThrownBy(() -> operation.execute(new FileParsePreprocessOperation.Input(new byte[]{1, 2}, "application/pdf", 0), Map.of()))
                .isInstanceOfSatisfying(FileParsePreprocessFailure.class, failure -> assertThat(failure.kind()).isEqualTo(FileParsePreprocessFailure.Kind.STRUCTURE));
    }
    private FileParsePreprocessOperation.Input input() throws IOException {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            document.addPage(new PDPage()); document.save(output);
            return new FileParsePreprocessOperation.Input(output.toByteArray(), "application/pdf", 0);
        }
    }
}
