package io.saasforge.contract.adapter.esign;

import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.esign.application.ConvertedEsignDocument;
import io.saasforge.esign.application.EsignDocumentConversionApplicationService;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.command.ConvertEsignDocumentCommand;
import io.saasforge.pdf.adapter.pdf.PdfBoxDocumentInspectionAdapter;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EsignModuleContractPdfConversionPortTest {

    private final EsignDocumentConversionApplicationService esign =
            mock(EsignDocumentConversionApplicationService.class);
    private final PdfDocumentInspectionPort inspection = mock(PdfDocumentInspectionPort.class);
    private final EsignModuleContractPdfConversionPort adapter =
            new EsignModuleContractPdfConversionPort(esign, inspection);

    @Test
    void pdfWithoutKeywordsBypassesEsignAndUsesActualPdfBytesForChecksumAndPages() throws Exception {
        byte[] pdf = pdf(new PageSpec(595, 842, 0), new PageSpec(400, 600, 90));
        PdfDocumentInspectionPort realInspection = new PdfBoxDocumentInspectionAdapter();
        EsignModuleContractPdfConversionPort realAdapter =
                new EsignModuleContractPdfConversionPort(esign, realInspection);

        ContractPdfDocument result = realAdapter.convert(
                context(),
                91L,
                new ContractPdfConversionPort.SourceDocument("agreement.PDF", "application/pdf; charset=binary", pdf),
                List.of()
        );

        assertThat(result.filename()).isEqualTo("agreement.pdf");
        assertThat(result.content()).containsExactly(pdf);
        assertThat(result.checksumSha256()).isEqualTo(checksum(pdf));
        assertThat(result.pages()).containsExactly(
                new ContractPdfDocument.Page(1, "595", "842", 0),
                new ContractPdfDocument.Page(2, "400", "600", 90)
        );
        assertThat(result.keywordMatches()).isEmpty();
        verify(esign, never()).convert(any(), any());
    }

    @Test
    void pdfBypassObservesInspectionFailureAsDocumentConversionFailure() {
        byte[] pdf = {1, 2, 3};
        List<ObservedPhase> observed = new ArrayList<>();
        when(inspection.inspect(any())).thenThrow(new IllegalArgumentException("broken pdf"));

        assertCode(() -> adapter.convert(
                        context(),
                        91L,
                        new ContractPdfConversionPort.SourceDocument("broken.pdf", "application/pdf", pdf),
                        List.of(),
                        (phase, outcome, duration) -> observed.add(new ObservedPhase(phase, outcome, duration))
                ),
                "CONTRACT_PREVIEW_PDF_INVALID");

        assertThat(observed).singleElement().satisfies(phase -> {
            assertThat(phase.phase()).isEqualTo(ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION);
            assertThat(phase.outcome()).isEqualTo(ContractPdfWorkflowMetrics.Outcome.FAILURE);
            assertThat(phase.duration()).isGreaterThanOrEqualTo(Duration.ZERO);
        });
        verify(esign, never()).convert(any(), any());
    }

    @Test
    void docxAndPdfWithKeywordsUseTrustedContextAndReinspectReturnedBytes() {
        byte[] source = {1, 2, 3};
        byte[] convertedBytes = {7, 8, 9};
        when(esign.convert(any(), any())).thenReturn(converted(
                convertedBytes,
                2,
                List.of(new ConvertedEsignDocument.KeywordMatch("seal", 1, 2, "10.00", "20.0"))
        ));
        when(inspection.inspect(convertedBytes)).thenReturn(metadata(
                new PdfDocumentInspectionPort.PdfPageMetadata(1, decimal("595"), decimal("842"), 180),
                new PdfDocumentInspectionPort.PdfPageMetadata(2, decimal("612"), decimal("792"), 270)
        ));

        ContractPdfDocument result = adapter.convert(
                context(),
                91L,
                new ContractPdfConversionPort.SourceDocument(
                        "agreement.docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        source
                ),
                List.of(new ContractPdfConversionPort.KeywordQuery("seal", "Company Seal"))
        );

        ArgumentCaptor<ConvertEsignDocumentCommand> command =
                ArgumentCaptor.forClass(ConvertEsignDocumentCommand.class);
        verify(esign).convert(command.capture(),
                any(EsignDocumentConversionApplicationService.PhaseObserver.class));
        assertThat(command.getValue().tenantId()).isEqualTo(101L);
        assertThat(command.getValue().sourceAppId()).isEqualTo(1L);
        assertThat(command.getValue().asyncJobId()).isEqualTo(91L);
        assertThat(command.getValue().content()).containsExactly(source);
        assertThat(command.getValue().keywords()).singleElement().satisfies(query -> {
            assertThat(query.fieldKey()).isEqualTo("seal");
            assertThat(query.keyword()).isEqualTo("Company Seal");
        });
        assertThat(result.filename()).isEqualTo("agreement.pdf");
        assertThat(result.content()).containsExactly(convertedBytes);
        assertThat(result.checksumSha256()).isEqualTo(checksum(convertedBytes));
        assertThat(result.pages()).extracting(ContractPdfDocument.Page::rotation).containsExactly(180, 270);
        assertThat(result.keywordMatches()).singleElement().satisfies(group -> {
            assertThat(group.fieldKey()).isEqualTo("seal");
            assertThat(group.keyword()).isEqualTo("Company Seal");
            assertThat(group.matches()).containsExactly(new ContractPdfDocument.KeywordMatch(1, 2, "10", "20"));
        });
    }

    @Test
    void uncertainProviderEffectRemainsAnUncertainContractConversion() {
        when(esign.convert(any(), any())).thenThrow(EsignException.providerResultUnknown());
        assertCode(() -> adapter.convert(context(), 91L,
                new ContractPdfConversionPort.SourceDocument("pending.docx",
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", new byte[]{1, 2, 3}),
                List.of()), "CONTRACT_PDF_CONVERSION_RESULT_UNKNOWN");
    }

    @Test
    void pdfWithKeywordUsesEsignInsteadOfBypass() {
        byte[] convertedBytes = {4, 5, 6};
        when(esign.convert(any(), any())).thenReturn(converted(convertedBytes, 1, List.of()));
        when(inspection.inspect(convertedBytes)).thenReturn(metadata(
                new PdfDocumentInspectionPort.PdfPageMetadata(1, decimal("595"), decimal("842"), 0)
        ));

        adapter.convert(context(), 91L,
                new ContractPdfConversionPort.SourceDocument("a.pdf", "application/pdf", new byte[] {1}),
                List.of(new ContractPdfConversionPort.KeywordQuery("seal", "Seal")));

        verify(esign).convert(any(), any());
    }

    @Test
    void emitsRequestedGroupsInOrderIncludingZeroMatches() {
        byte[] bytes = {4, 5, 6};
        when(esign.convert(any(), any())).thenReturn(converted(bytes, 1, List.of(
                new ConvertedEsignDocument.KeywordMatch("second", 1, 1, "30", "40"),
                new ConvertedEsignDocument.KeywordMatch("second", 2, 1, "10", "20")
        )));
        when(inspection.inspect(bytes)).thenReturn(metadata(
                new PdfDocumentInspectionPort.PdfPageMetadata(1, decimal("595"), decimal("842"), 0)
        ));

        ContractPdfDocument result = adapter.convert(context(), 91L,
                new ContractPdfConversionPort.SourceDocument("a.docx", "docx/type", new byte[] {1}),
                List.of(
                        new ContractPdfConversionPort.KeywordQuery("first", "First"),
                        new ContractPdfConversionPort.KeywordQuery("second", "Second")
                ));

        assertThat(result.keywordMatches()).extracting(ContractPdfDocument.FieldKeywordMatches::fieldKey)
                .containsExactly("first", "second");
        assertThat(result.keywordMatches().getFirst().matches()).isEmpty();
        assertThat(result.keywordMatches().get(1).matches())
                .extracting(ContractPdfDocument.KeywordMatch::occurrence)
                .containsExactly(1, 2);
    }

    @Test
    void rejectsUnknownDuplicateOrBrokenProviderOccurrences() {
        assertInvalidMatches(List.of(
                new ConvertedEsignDocument.KeywordMatch("unknown", 1, 1, "10", "20")
        ));
        assertInvalidMatches(List.of(
                new ConvertedEsignDocument.KeywordMatch("seal", 1, 1, "10", "20"),
                new ConvertedEsignDocument.KeywordMatch("seal", 1, 1, "30", "40")
        ));
        assertInvalidMatches(List.of(
                new ConvertedEsignDocument.KeywordMatch("seal", 2, 1, "10", "20")
        ));
    }

    @Test
    void rejectsProviderPageCountMismatchAndInvalidInspection() {
        byte[] bytes = {1, 2};
        when(esign.convert(any(), any())).thenReturn(converted(bytes, 2, List.of()));
        when(inspection.inspect(bytes)).thenReturn(metadata(
                new PdfDocumentInspectionPort.PdfPageMetadata(1, decimal("595"), decimal("842"), 0)
        ));

        assertCode(() -> adapter.convert(context(), 91L,
                new ContractPdfConversionPort.SourceDocument("a.docx", "docx/type", bytes), List.of()),
                "CONTRACT_PREVIEW_PDF_INVALID");

        when(inspection.inspect(bytes)).thenThrow(new IllegalArgumentException("corrupt provider bytes"));
        assertCode(() -> adapter.convert(context(), 91L,
                new ContractPdfConversionPort.SourceDocument("a.pdf", "application/pdf", bytes), List.of()),
                "CONTRACT_PREVIEW_PDF_INVALID");
    }

    @Test
    void mapsEsignFailuresToStableContractCodesWithoutProviderDetails() {
        assertMappedEsignFailure("ESIGN_PROVIDER_UNAVAILABLE", "CONTRACT_PDF_CONVERSION_UNAVAILABLE");
        assertMappedEsignFailure("ESIGN_DOCUMENT_CONVERSION_TIMEOUT", "CONTRACT_PDF_CONVERSION_TIMEOUT");
        assertMappedEsignFailure("ESIGN_PROVIDER_REJECTED", "CONTRACT_PDF_CONVERSION_FAILED");
        assertMappedEsignFailure("ESIGN_DOCUMENT_JOB_INVALID", "CONTRACT_PDF_CONVERSION_FAILED");
    }

    @Test
    void valueObjectsDefensivelyCopyArraysAndRedactBytesAndKeywords() {
        byte[] sourceBytes = {1, 2, 3};
        ContractPdfConversionPort.SourceDocument source =
                new ContractPdfConversionPort.SourceDocument("secret.docx", "docx/type", sourceBytes);
        sourceBytes[0] = 9;
        byte[] read = source.content();
        read[1] = 9;
        assertThat(source.content()).containsExactly(1, 2, 3);
        assertThat(source.toString()).doesNotContain("[1, 2, 3]").contains("<redacted>");

        ContractPdfConversionPort.KeywordQuery query =
                new ContractPdfConversionPort.KeywordQuery("seal", "TOP SECRET KEYWORD");
        assertThat(query.toString()).doesNotContain("TOP SECRET KEYWORD").contains("<redacted>");

        byte[] pdf = {4, 5, 6};
        ContractPdfDocument document = new ContractPdfDocument(
                "secret.pdf", pdf, checksum(pdf),
                List.of(new ContractPdfDocument.Page(1, "595", "842", 0)),
                List.of(new ContractPdfDocument.FieldKeywordMatches(
                        "seal", "TOP SECRET KEYWORD",
                        List.of(new ContractPdfDocument.KeywordMatch(1, 1, "10", "20"))))
        );
        pdf[0] = 0;
        byte[] documentRead = document.content();
        documentRead[1] = 0;
        assertThat(document.content()).containsExactly(4, 5, 6);
        assertThat(document.toString()).doesNotContain("TOP SECRET KEYWORD", "[4, 5, 6]")
                .contains("<redacted>");
        assertThat(document.keywordMatches().toString()).doesNotContain("TOP SECRET KEYWORD");
    }

    @Test
    void rejectsDuplicateKeywordQueriesBeforeCallingEsign() {
        assertThatThrownBy(() -> adapter.convert(context(), 91L,
                new ContractPdfConversionPort.SourceDocument("a.pdf", "application/pdf", new byte[] {1}),
                List.of(
                        new ContractPdfConversionPort.KeywordQuery("seal", "One"),
                        new ContractPdfConversionPort.KeywordQuery("seal", "Two")
                )))
                .isInstanceOf(IllegalArgumentException.class);
        verify(esign, never()).convert(any(), any());
    }

    @Test
    void pdfValueObjectsRejectDecimalsOutsideInputLengthScaleOrPrecisionLimits() {
        for (String value : List.of(
                "1e129",
                "1e-129",
                "1".repeat(129),
                "0".repeat(256) + "1"
        )) {
            assertThatThrownBy(() -> new ContractPdfDocument.Page(1, value, "842", 0))
                    .as("page decimal length=%s", value.length())
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ContractPdfDocument.Page(1, "595", value, 0))
                    .as("page height decimal length=%s", value.length())
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ContractPdfDocument.KeywordMatch(1, 1, value, "20"))
                    .as("match decimal length=%s", value.length())
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ContractPdfDocument.KeywordMatch(1, 1, "10", value))
                    .as("match y decimal length=%s", value.length())
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsOutOfPolicySupplierPageAndMatchDecimalsAtContractBoundary() {
        byte[] bytes = {7, 8, 9};
        when(esign.convert(any(), any())).thenReturn(converted(bytes, 1, List.of()));
        for (String value : List.of("1e129", "1e-129")) {
            when(inspection.inspect(bytes)).thenReturn(metadata(
                    new PdfDocumentInspectionPort.PdfPageMetadata(1, decimal(value), decimal("842"), 0)
            ));
            assertCode(() -> adapter.convert(context(), 91L,
                    new ContractPdfConversionPort.SourceDocument("a.docx", "docx/type", bytes), List.of()),
                    "CONTRACT_PREVIEW_PDF_INVALID");
            when(inspection.inspect(bytes)).thenReturn(metadata(
                    new PdfDocumentInspectionPort.PdfPageMetadata(1, decimal("595"), decimal(value), 0)
            ));
            assertCode(() -> adapter.convert(context(), 91L,
                    new ContractPdfConversionPort.SourceDocument("a.docx", "docx/type", bytes), List.of()),
                    "CONTRACT_PREVIEW_PDF_INVALID");
        }

        when(inspection.inspect(bytes)).thenReturn(metadata(
                new PdfDocumentInspectionPort.PdfPageMetadata(1, decimal("595"), decimal("842"), 0)
        ));
        for (String value : List.of("1e129", "1e-129")) {
            when(esign.convert(any(), any())).thenReturn(converted(bytes, 1, List.of(
                    new ConvertedEsignDocument.KeywordMatch("seal", 1, 1, value, "20")
            )));
            assertCode(() -> adapter.convert(context(), 91L,
                    new ContractPdfConversionPort.SourceDocument("a.docx", "docx/type", bytes),
                    List.of(new ContractPdfConversionPort.KeywordQuery("seal", "Seal"))),
                    "CONTRACT_PREVIEW_PDF_INVALID");
            when(esign.convert(any(), any())).thenReturn(converted(bytes, 1, List.of(
                    new ConvertedEsignDocument.KeywordMatch("seal", 1, 1, "10", value)
            )));
            assertCode(() -> adapter.convert(context(), 91L,
                    new ContractPdfConversionPort.SourceDocument("a.docx", "docx/type", bytes),
                    List.of(new ContractPdfConversionPort.KeywordQuery("seal", "Seal"))),
                    "CONTRACT_PREVIEW_PDF_INVALID");
        }
    }

    private void assertInvalidMatches(List<ConvertedEsignDocument.KeywordMatch> matches) {
        byte[] bytes = {7, 8, 9};
        when(esign.convert(any(), any())).thenReturn(converted(bytes, 1, matches));
        when(inspection.inspect(bytes)).thenReturn(metadata(
                new PdfDocumentInspectionPort.PdfPageMetadata(1, decimal("595"), decimal("842"), 0)
        ));
        assertCode(() -> adapter.convert(context(), 91L,
                new ContractPdfConversionPort.SourceDocument("a.docx", "docx/type", bytes),
                List.of(new ContractPdfConversionPort.KeywordQuery("seal", "Seal"))),
                "CONTRACT_PREVIEW_PDF_INVALID");
    }

    private void assertMappedEsignFailure(String esignCode, String contractCode) {
        doThrow(new EsignException(
                io.saasforge.error.ErrorType.BUSINESS,
                esignCode,
                "providerFileId=file-secret https://provider.example/download"
        )).when(esign).convert(any(), any());
        assertThatThrownBy(() -> adapter.convert(context(), 91L,
                new ContractPdfConversionPort.SourceDocument("a.docx", "docx/type", new byte[] {1}), List.of()))
                .isInstanceOfSatisfying(ContractException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo(contractCode);
                    assertThat(error.getMessage()).doesNotContain("file-secret", "provider.example");
                });
    }

    private static void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable, String code) {
        assertThatThrownBy(callable)
                .isInstanceOfSatisfying(ContractException.class,
                        error -> assertThat(error.errorCode()).isEqualTo(code));
    }

    private static ConvertedEsignDocument converted(
            byte[] content,
            int pageCount,
            List<ConvertedEsignDocument.KeywordMatch> matches
    ) {
        return new ConvertedEsignDocument(
                "provider-output.pdf", "application/pdf", content, pageCount, checksum(content), matches);
    }

    private static PdfDocumentInspectionPort.PdfDocumentMetadata metadata(
            PdfDocumentInspectionPort.PdfPageMetadata... pages
    ) {
        return new PdfDocumentInspectionPort.PdfDocumentMetadata(pages.length, List.of(pages));
    }

    private static java.math.BigDecimal decimal(String value) {
        return new java.math.BigDecimal(value);
    }

    private static byte[] pdf(PageSpec... specs) throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            for (PageSpec spec : specs) {
                PDPage page = new PDPage(new PDRectangle(spec.width(), spec.height()));
                page.setRotation(spec.rotation());
                document.addPage(page);
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private static String checksum(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    private static SecurityContext context() {
        return io.saasforge.security.SecurityContext.systemExecution(new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0), new AppContext(1L, "platform", "Platform Console", 0), "trace-contract-pdf", "test:EsignModuleContractPdfConversionPortTest:execution", Set.of(), List.of());
    }

    private record PageSpec(float width, float height, int rotation) {
    }

    private record ObservedPhase(
            ContractPdfWorkflowMetrics.Phase phase,
            ContractPdfWorkflowMetrics.Outcome outcome,
            Duration duration
    ) {
    }
}
