package io.saasforge.pdf.adapter.document;

import io.saasforge.document.domain.DocumentTemplateType;
import io.saasforge.pdf.adapter.pdf.SampleAcroFormPdfFactory;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PdfAcroFormTemplateVariableExtractorTest {
    private final PdfAcroFormTemplateVariableExtractor extractor=new PdfAcroFormTemplateVariableExtractor();
    @Test void extractsActualNativeAcroFormFieldNames() throws Exception {
        assertThat(extractor.supports(DocumentTemplateType.PDF_ACROFORM)).isTrue();
        assertThat(extractor.supports(DocumentTemplateType.DOCX_TEXT)).isFalse();
        assertThat(extractor.extract(SampleAcroFormPdfFactory.create("reference","name"))).containsExactly("name","reference");
    }
    @Test void malformedInputIsAnExplicitFailure() {
        assertThatThrownBy(()->extractor.extract(new byte[]{1,2,3})).isInstanceOf(IllegalArgumentException.class);
    }
}
