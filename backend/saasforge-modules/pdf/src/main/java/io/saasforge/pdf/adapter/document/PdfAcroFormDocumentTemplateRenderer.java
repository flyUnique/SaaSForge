package io.saasforge.pdf.adapter.document;

import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.pdf.port.PdfFormFillPort;

import java.util.Map;
import java.util.Objects;

public class PdfAcroFormDocumentTemplateRenderer implements DocumentTemplateRenderer {

    private final PdfFormFillPort pdfFormFillPort;

    public PdfAcroFormDocumentTemplateRenderer(PdfFormFillPort pdfFormFillPort) {
        this.pdfFormFillPort = Objects.requireNonNull(pdfFormFillPort, "pdfFormFillPort must not be null");
    }

    @Override
    public DocumentTemplateType templateType() {
        return DocumentTemplateType.PDF_ACROFORM;
    }

    @Override
    public byte[] render(DocumentTemplateView template, byte[] templateBytes, Map<String, String> fields) {
        Objects.requireNonNull(template, "template must not be null");
        return pdfFormFillPort.fill(templateBytes, fields);
    }
}
