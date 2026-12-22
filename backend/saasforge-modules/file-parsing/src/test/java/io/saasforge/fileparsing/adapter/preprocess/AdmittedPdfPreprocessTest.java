package io.saasforge.fileparsing.adapter.preprocess;

import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AdmittedPdfPreprocessTest {
    @Test void admittedPageRenderingUsesTheCurrentLaneWithoutAcquiringAnotherPermit() throws Exception {
        var guard=mock(FileParseWorkloadGuard.class);var thread=new AtomicReference<Thread>();
        var operation=new PdfBoxPreprocessOperation(false,guard,document -> {
            thread.set(Thread.currentThread());return new org.apache.pdfbox.rendering.PDFRenderer(document);
        });
        var result=operation.executeAdmitted(new FileParsePreprocessOperation.Input(pdf("first","second"),"application/pdf",1),Map.of("dpi",72));
        assertThat(thread.get()).isSameAs(Thread.currentThread());assertThat(result.metadata()).containsEntry("pdfPageIndex",1);
        assertThat(result.geometry().outputWidth()).isPositive();verifyNoInteractions(guard);
    }
    @Test void nativeTextUsesExactlyTheRequestedPageAndRejectsAnInvalidPage() throws Exception {
        var operation=new PdfBoxNativeTextPreprocessOperation();var bytes=pdf("first","second");
        var result=operation.executeAdmitted(new FileParsePreprocessOperation.Input(bytes,"application/pdf",1),Map.of());
        assertThat(new String(result.bytes(),StandardCharsets.UTF_8)).isEqualTo("second");
        assertThatThrownBy(() -> operation.executeAdmitted(new FileParsePreprocessOperation.Input(bytes,"application/pdf",2),Map.of()))
                .hasMessageContaining("FILE_PARSE_PDF_PAGE_INVALID");
    }
    @Test void aScannedPageReturnsAnExplicitZeroLengthObservationForConditionalOcr() throws Exception {
        var result=new PdfBoxNativeTextPreprocessOperation().executeAdmitted(new FileParsePreprocessOperation.Input(pdf(""),"application/pdf",0),Map.of());
        assertThat(result.metadata()).containsEntry("textLength",0).containsEntry("emptyNativeText",true);
        assertThat(new String(result.bytes(),StandardCharsets.UTF_8)).isBlank();assertThat(result.bytes()).isNotEmpty();
    }
    private static byte[] pdf(String... texts) throws Exception {
        try(var document=new PDDocument();var bytes=new ByteArrayOutputStream()) {
            for(String text:texts) {
                var page=new PDPage();document.addPage(page);
                if(!text.isEmpty())try(var content=new PDPageContentStream(document,page)) {
                    content.beginText();content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA),12);content.newLineAtOffset(20,700);content.showText(text);content.endText();
                }
            }
            document.save(bytes);return bytes.toByteArray();
        }
    }
}
