package io.saasforge.pdf.adapter.document;

import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.pdf.port.PdfFormFillPort;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PdfAcroFormDocumentTemplateRendererTest {

    @Test
    void delegatesPdfAcroFormRenderingToPdfFormFillPort() {
        RecordingPdfFormFillPort formFillPort = new RecordingPdfFormFillPort();
        PdfAcroFormDocumentTemplateRenderer renderer = new PdfAcroFormDocumentTemplateRenderer(formFillPort);
        byte[] templateBytes = "template".getBytes(StandardCharsets.UTF_8);

        byte[] rendered = renderer.render(template(), templateBytes, Map.of("fill_1", "Platform Console Limited"));

        assertThat(renderer.templateType()).isEqualTo(DocumentTemplateType.PDF_ACROFORM);
        assertThat(formFillPort.templatePdf).containsExactly(templateBytes);
        assertThat(formFillPort.fields).containsEntry("fill_1", "Platform Console Limited");
        assertThat(rendered).isEqualTo("rendered-pdf".getBytes(StandardCharsets.UTF_8));
    }

    private static DocumentTemplate template() {
        return new DocumentTemplate(
                8101L,
                1L,
                "NNC1",
                "v1",
                "NNC1 v1",
                DocumentTemplateType.PDF_ACROFORM,
                DocumentTemplateSource.localPath("/tmp/nnc1.pdf"),
                "application/pdf",
                null,
                DocumentTemplateStatus.ACTIVE,
                Map.of()
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new io.saasforge.metadata.installation.MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }

    private static final class RecordingPdfFormFillPort implements PdfFormFillPort {

        private byte[] templatePdf;
        private Map<String, String> fields;

        @Override
        public byte[] fill(byte[] templatePdf, Map<String, String> fields) {
            this.templatePdf = templatePdf.clone();
            this.fields = Map.copyOf(fields);
            return "rendered-pdf".getBytes(StandardCharsets.UTF_8);
        }
    }
}
