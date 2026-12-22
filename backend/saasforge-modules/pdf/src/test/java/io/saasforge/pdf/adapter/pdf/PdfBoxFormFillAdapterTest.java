package io.saasforge.pdf.adapter.pdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfBoxFormFillAdapterTest {

    @Test
    void fillsKnownAcroFormFields() throws Exception {
        byte[] template = SampleAcroFormPdfFactory.create("CompanyName", "BRNo");
        PdfBoxFormFillAdapter adapter = new PdfBoxFormFillAdapter();

        byte[] filled = adapter.fill(template, Map.of(
                "CompanyName", "Platform Console Limited",
                "BRNo", "12345678"
        ));

        try (PDDocument document = Loader.loadPDF(filled)) {
            PDAcroForm form = document.getDocumentCatalog().getAcroForm();
            assertThat(form.getField("CompanyName").getValueAsString()).isEqualTo("Platform Console Limited");
            assertThat(form.getField("BRNo").getValueAsString()).isEqualTo("12345678");
        }
    }

    @Test
    void usesPortableAppearanceForTextFields() throws Exception {
        byte[] template = SampleAcroFormPdfFactory.create("CompanyName");
        PdfBoxFormFillAdapter adapter = new PdfBoxFormFillAdapter();

        byte[] filled = adapter.fill(template, Map.of("CompanyName", "Platform Console Limited"));

        try (PDDocument document = Loader.loadPDF(filled)) {
            PDAcroForm form = document.getDocumentCatalog().getAcroForm();
            PDAnnotationWidget widget = form.getField("CompanyName").getWidgets().getFirst();
            PDAppearanceStream appearance = widget.getAppearance().getNormalAppearance().getAppearanceStream();
            String appearanceContent;
            try (InputStream input = appearance.getCOSObject().createInputStream()) {
                appearanceContent = new String(input.readAllBytes(), StandardCharsets.ISO_8859_1);
            }

            assertThat(form.getNeedAppearances()).isFalse();
            assertThat(appearanceContent).contains("/SaaSForgeAppearance");
            assertThat(appearance.getResources().getFont(COSName.getPDFName("SaaSForgeAppearance"))).isNotNull();
        }
    }

    @Test
    void skipsUnknownFieldsByDefault() throws Exception {
        byte[] template = SampleAcroFormPdfFactory.create("CompanyName");
        PdfBoxFormFillAdapter adapter = new PdfBoxFormFillAdapter();

        byte[] filled = adapter.fill(template, Map.of(
                "CompanyName", "Platform Console Limited",
                "UnknownField", "x"
        ));

        try (PDDocument document = Loader.loadPDF(filled)) {
            assertThat(document.getDocumentCatalog().getAcroForm().getField("CompanyName").getValueAsString())
                    .isEqualTo("Platform Console Limited");
        }
    }

    @Test
    void failsUnknownFieldsInStrictMode() throws Exception {
        byte[] template = SampleAcroFormPdfFactory.create("CompanyName");
        PdfBoxFormFillAdapter adapter = new PdfBoxFormFillAdapter(true);

        assertThatThrownBy(() -> adapter.fill(template, Map.of("UnknownField", "x")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unknown AcroForm field");
    }
}
