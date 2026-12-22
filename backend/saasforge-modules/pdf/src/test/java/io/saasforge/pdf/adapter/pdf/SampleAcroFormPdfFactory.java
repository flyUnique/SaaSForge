package io.saasforge.pdf.adapter.pdf;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

public final class SampleAcroFormPdfFactory {

    private SampleAcroFormPdfFactory() {
    }

    public static byte[] create(String... fieldNames) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            PDAcroForm acroForm = new PDAcroForm(document);
            document.getDocumentCatalog().setAcroForm(acroForm);
            float y = 750f;
            for (String fieldName : fieldNames) {
                PDTextField textField = new PDTextField(acroForm);
                textField.setPartialName(fieldName);
                acroForm.getFields().add(textField);
                PDAnnotationWidget widget = textField.getWidgets().getFirst();
                widget.setRectangle(new PDRectangle(50, y, 300, 20));
                widget.setPage(page);
                page.getAnnotations().add(widget);
                y -= 30f;
            }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            document.save(output);
            return output.toByteArray();
        }
    }
}
