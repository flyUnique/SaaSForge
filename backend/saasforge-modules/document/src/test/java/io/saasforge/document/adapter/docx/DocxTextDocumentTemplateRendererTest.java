package io.saasforge.document.adapter.docx;

import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.document.domain.DocumentTemplate;
import io.saasforge.document.domain.DocumentTemplateSource;
import io.saasforge.document.domain.DocumentTemplateStatus;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocxTextTemplateRenderPort;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DocxTextDocumentTemplateRendererTest {

    @Test
    void delegatesDocxTextRenderingToDocxPort() {
        RecordingDocxPort docxPort = new RecordingDocxPort();
        DocxTextDocumentTemplateRenderer renderer = new DocxTextDocumentTemplateRenderer(docxPort);
        byte[] templateBytes = "template".getBytes(StandardCharsets.UTF_8);

        byte[] rendered = renderer.render(template(), templateBytes, Map.of("company_name", "Platform Console Limited"));

        assertThat(renderer.templateType()).isEqualTo(DocumentTemplateType.DOCX_TEXT);
        assertThat(docxPort.templateDocx).containsExactly(templateBytes);
        assertThat(docxPort.variables).containsEntry("company_name", "Platform Console Limited");
        assertThat(rendered).isEqualTo("rendered".getBytes(StandardCharsets.UTF_8));
    }

    private static DocumentTemplate template() {
        return new DocumentTemplate(
                8101L,
                1L,
                "AGREEMENT",
                "v1",
                "Agreement v1",
                DocumentTemplateType.DOCX_TEXT,
                DocumentTemplateSource.localPath("/tmp/agreement.docx"),
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                null,
                DocumentTemplateStatus.ACTIVE,
                Map.of()
        , 0L, io.saasforge.document.domain.DocumentTemplateAudit.created(new MetadataMaintenanceActor(io.saasforge.security.PrincipalType.SYS_USER, 71L, null), java.time.Instant.EPOCH));
    }

    private static final class RecordingDocxPort implements DocxTextTemplateRenderPort {

        private byte[] templateDocx;
        private Map<String, String> variables;

        @Override
        public byte[] render(byte[] templateDocx, Map<String, String> variables) {
            this.templateDocx = templateDocx.clone();
            this.variables = Map.copyOf(variables);
            return "rendered".getBytes(StandardCharsets.UTF_8);
        }
    }
}
