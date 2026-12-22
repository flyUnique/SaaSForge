package io.saasforge.contract.adapter.pdf;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.application.ContractPdfInspectionSupport;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import io.saasforge.security.SecurityContext;
import java.time.Duration;
import java.util.List;
import java.util.Objects;

/** Native PDFs need inspection only; external document conversion and keyword capabilities remain explicit. */
public final class LocalContractPdfConversionPort implements ContractPdfConversionPort {
    private final PdfDocumentInspectionPort inspection;
    public LocalContractPdfConversionPort(PdfDocumentInspectionPort inspection) { this.inspection=Objects.requireNonNull(inspection); }
    @Override public ContractPdfDocument convert(SecurityContext context,Long asyncJobId,SourceDocument source,List<KeywordQuery> keywords,PhaseObserver observer) {
        Objects.requireNonNull(context);Objects.requireNonNull(source);Objects.requireNonNull(keywords);Objects.requireNonNull(observer);
        if (asyncJobId==null || asyncJobId<=0) throw new IllegalArgumentException("Actual native async job required");
        if (!ContractPdfInspectionSupport.isPdf(source.contentType()) || !keywords.isEmpty()) throw ContractException.pdfConversionUnavailable();
        var started=System.nanoTime();
        try {
            var bytes=source.content();var metadata=ContractPdfInspectionSupport.inspect(inspection,bytes);
            var result=new ContractPdfDocument(ContractPdfInspectionSupport.pdfFilename(source.filename()),bytes,Sha256Digests.bytes(bytes),
                    ContractPdfInspectionSupport.normalizedPages(metadata),List.of());
            observer.record(ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION,ContractPdfWorkflowMetrics.Outcome.SUCCESS,Duration.ofNanos(System.nanoTime()-started));
            return result;
        } catch (RuntimeException failure) {
            observer.record(ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION,ContractPdfWorkflowMetrics.Outcome.FAILURE,Duration.ofNanos(System.nanoTime()-started));
            throw failure;
        }
    }
}
