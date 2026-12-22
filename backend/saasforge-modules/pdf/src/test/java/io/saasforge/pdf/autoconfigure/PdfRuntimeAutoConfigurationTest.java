package io.saasforge.pdf.autoconfigure;

import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.pdf.adapter.document.PdfAcroFormDocumentTemplateRenderer;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import io.saasforge.pdf.port.PdfFormFillPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PdfRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PdfRuntimeAutoConfiguration.class));

    @Test
    void registersOnlyPdfDocumentRenderingCapability() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(PdfFormFillPort.class);
            assertThat(context).hasSingleBean(PdfDocumentInspectionPort.class);
            assertThat(context).hasSingleBean(io.saasforge.document.port.DocumentTemplateVariableExtractor.class);
            assertThat(context.getBean(io.saasforge.document.port.DocumentTemplateVariableExtractor.class))
                    .isInstanceOf(io.saasforge.pdf.adapter.document.PdfAcroFormTemplateVariableExtractor.class);
            assertThat(context).hasBean("pdfAcroFormDocumentTemplateRenderer");
            assertThat(context).getBean("pdfAcroFormDocumentTemplateRenderer", DocumentTemplateRenderer.class)
                    .isInstanceOf(PdfAcroFormDocumentTemplateRenderer.class);
            assertThat(context).hasSingleBean(DocumentTemplateRenderer.class);
        });
    }

    @Test
    void backsOffInspectionPortWhenApplicationProvidesOne() {
        PdfDocumentInspectionPort customPort = pdfBytes -> new PdfDocumentInspectionPort.PdfDocumentMetadata(1, List.of());

        contextRunner.withBean(PdfDocumentInspectionPort.class, () -> customPort).run(context -> {
            assertThat(context).hasSingleBean(PdfDocumentInspectionPort.class);
            assertThat(context).getBean(PdfDocumentInspectionPort.class).isSameAs(customPort);
        });
    }
}
