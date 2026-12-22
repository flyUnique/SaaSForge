package io.saasforge.contract.adapter.pdf;

import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.pdf.adapter.pdf.PdfBoxDocumentInspectionAdapter;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.io.ByteArrayOutputStream;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalContractPdfConversionPortTest {
    private final ContractPdfConversionPort converter=new LocalContractPdfConversionPort(new PdfBoxDocumentInspectionAdapter());
    private final SecurityContext executor=SecurityContext.systemExecution(new TenantContext(101L,"tenant","PLATFORM","Tenant",0),
            new AppContext(1L,"app-one","App One",0),"trace","async_job:501");
    @Test void inspectsTheActualPdfWithoutAnExternalSigningProvider() throws Exception {
        byte[] bytes;
        try(var document=new PDDocument();var out=new ByteArrayOutputStream()) {
            document.addPage(new PDPage());document.save(out);bytes=out.toByteArray();
        }
        var result=converter.convert(executor,501L,new ContractPdfConversionPort.SourceDocument("preview.PDF","application/pdf",bytes),List.of());
        assertThat(result.content()).containsExactly(bytes);assertThat(result.pages()).hasSize(1);
        assertThat(result.pages().getFirst().width()).isEqualTo("612");assertThat(result.pages().getFirst().height()).isEqualTo("792");
    }
    @Test void missingExternalDocumentConversionAndKeywordLocationAreExplicitCapabilities() {
        for(var source : List.of(new ContractPdfConversionPort.SourceDocument("source.docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document",new byte[]{1}),
                new ContractPdfConversionPort.SourceDocument("source.pdf","application/pdf",new byte[]{1}))) {
            var keywords=source.filename().endsWith("pdf")?List.of(new ContractPdfConversionPort.KeywordQuery("signature","sign here")):List.<ContractPdfConversionPort.KeywordQuery>of();
            assertThatThrownBy(()->converter.convert(executor,501L,source,keywords)).isInstanceOf(ContractException.class)
                    .extracting(error -> ((ContractException)error).errorCode()).isEqualTo("CONTRACT_PDF_CONVERSION_UNAVAILABLE");
        }
    }
    @Test void malformedDeclaredPdfNeverBecomesPreviewEvidence() {
        assertThatThrownBy(()->converter.convert(executor,501L,new ContractPdfConversionPort.SourceDocument("fake.pdf","application/pdf",new byte[]{1,2,3}),List.of()))
                .isInstanceOf(ContractException.class).extracting(error -> ((ContractException)error).errorCode()).isEqualTo("CONTRACT_PREVIEW_PDF_INVALID");
    }
}
