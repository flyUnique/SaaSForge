package io.saasforge.document.adapter.docx;

import io.saasforge.document.domain.DocumentTemplateView;
import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.document.port.DocumentTemplateRenderer;
import io.saasforge.document.port.DocxTextTemplateRenderPort;

import java.util.Map;
import java.util.Objects;

public class DocxTextDocumentTemplateRenderer implements DocumentTemplateRenderer {

    private final DocxTextTemplateRenderPort docxTextTemplateRenderPort;

    public DocxTextDocumentTemplateRenderer(DocxTextTemplateRenderPort docxTextTemplateRenderPort) {
        this.docxTextTemplateRenderPort = Objects.requireNonNull(
                docxTextTemplateRenderPort,
                "docxTextTemplateRenderPort must not be null"
        );
    }

    @Override
    public DocumentTemplateType templateType() {
        return DocumentTemplateType.DOCX_TEXT;
    }

    @Override
    public byte[] render(DocumentTemplateView template, byte[] templateBytes, Map<String, String> fields) {
        Objects.requireNonNull(template, "template must not be null");
        return docxTextTemplateRenderPort.render(templateBytes, fields);
    }
}
