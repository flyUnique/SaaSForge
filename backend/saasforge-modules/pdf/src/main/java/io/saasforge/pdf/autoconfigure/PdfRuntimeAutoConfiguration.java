package io.saasforge.pdf.autoconfigure;

import io.saasforge.document.autoconfigure.DocumentRuntimeAutoConfiguration;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocumentTemplateVariableExtractor;
import io.saasforge.pdf.adapter.document.PdfAcroFormTemplateVariableExtractor;
import io.saasforge.pdf.PdfProperties;
import io.saasforge.pdf.adapter.document.PdfAcroFormDocumentTemplateRenderer;
import io.saasforge.pdf.adapter.pdf.PdfBoxDocumentInspectionAdapter;
import io.saasforge.pdf.adapter.pdf.PdfBoxFormFillAdapter;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import io.saasforge.pdf.port.PdfFormFillPort;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(before = DocumentRuntimeAutoConfiguration.class)
@ConditionalOnClass({DocumentTemplateRenderer.class, PdfBoxFormFillAdapter.class})
@EnableConfigurationProperties(PdfProperties.class)
public class PdfRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(PdfDocumentInspectionPort.class)
    public PdfDocumentInspectionPort pdfDocumentInspectionPort() {
        return new PdfBoxDocumentInspectionAdapter();
    }

    @Bean
    @ConditionalOnMissingBean(name="pdfAcroFormDocumentTemplateVariableExtractor")
    public DocumentTemplateVariableExtractor pdfAcroFormDocumentTemplateVariableExtractor() { return new PdfAcroFormTemplateVariableExtractor(); }

    @Bean
    @ConditionalOnMissingBean(PdfFormFillPort.class)
    public PdfFormFillPort pdfFormFillPort(PdfProperties properties) {
        return new PdfBoxFormFillAdapter(
                properties.isStrictUnknownFields(),
                properties.getAppearanceFontPath()
        );
    }

    @Bean
    @ConditionalOnMissingBean(name = "pdfAcroFormDocumentTemplateRenderer")
    public DocumentTemplateRenderer pdfAcroFormDocumentTemplateRenderer(PdfFormFillPort pdfFormFillPort) {
        return new PdfAcroFormDocumentTemplateRenderer(pdfFormFillPort);
    }
}
