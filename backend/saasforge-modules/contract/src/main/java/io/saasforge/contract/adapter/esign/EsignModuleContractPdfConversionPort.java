package io.saasforge.contract.adapter.esign;

import io.saasforge.contract.application.ContractException;
import io.saasforge.common.crypto.Sha256Digests;
import static io.saasforge.contract.application.ContractPdfInspectionSupport.decimal;
import static io.saasforge.contract.application.ContractPdfInspectionSupport.isPdf;
import static io.saasforge.contract.application.ContractPdfInspectionSupport.normalizedPages;
import static io.saasforge.contract.application.ContractPdfInspectionSupport.pdfFilename;
import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.esign.application.ConvertedEsignDocument;
import io.saasforge.esign.application.EsignDocumentConversionApplicationService;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.application.command.ConvertEsignDocumentCommand;
import io.saasforge.esign.application.command.EsignKeywordQuery;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import io.saasforge.security.SecurityContext;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class EsignModuleContractPdfConversionPort implements ContractPdfConversionPort {


    private final EsignDocumentConversionApplicationService conversionService;
    private final PdfDocumentInspectionPort inspectionPort;

    public EsignModuleContractPdfConversionPort(
            EsignDocumentConversionApplicationService conversionService,
            PdfDocumentInspectionPort inspectionPort
    ) {
        this.conversionService = Objects.requireNonNull(conversionService, "conversionService must not be null");
        this.inspectionPort = Objects.requireNonNull(inspectionPort, "inspectionPort must not be null");
    }

    @Override
    public ContractPdfDocument convert(
            SecurityContext context,
            Long asyncJobId,
            SourceDocument source,
            List<KeywordQuery> keywords,
            PhaseObserver observer
    ) {
        Objects.requireNonNull(context, "context must not be null");
        if (asyncJobId == null || asyncJobId < 1) {
            throw new IllegalArgumentException("asyncJobId must be positive");
        }
        Objects.requireNonNull(source, "source must not be null");
        List<KeywordQuery> requested = validateQueries(keywords);
        PhaseObserver requiredObserver = Objects.requireNonNull(observer, "observer must not be null");

        if (isPdf(source.contentType()) && requested.isEmpty()) {
            return observe(
                    requiredObserver,
                    ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION,
                    () -> documentFromPdf(source)
            );
        }

        ConvertedEsignDocument converted = invokeEsign(context, asyncJobId, source, requested, requiredObserver);
        if (!isPdf(converted.contentType())) {
            throw ContractException.previewPdfInvalid();
        }
        byte[] pdfContent = converted.pdfContent();
        PdfDocumentInspectionPort.PdfDocumentMetadata metadata = io.saasforge.contract.application.ContractPdfInspectionSupport.inspect(inspectionPort, pdfContent);
        if (converted.pageCount() != metadata.pageCount()) {
            throw ContractException.previewPdfInvalid();
        }
        return documentFrom(source, pdfContent, metadata, requested, converted.keywordMatches());
    }

    private ContractPdfDocument documentFromPdf(SourceDocument source) {
        byte[] pdfContent = source.content();
        PdfDocumentInspectionPort.PdfDocumentMetadata metadata = io.saasforge.contract.application.ContractPdfInspectionSupport.inspect(inspectionPort, pdfContent);
        return documentFrom(source, pdfContent, metadata, List.of(), List.of());
    }

    private ContractPdfDocument documentFrom(
            SourceDocument source,
            byte[] pdfContent,
            PdfDocumentInspectionPort.PdfDocumentMetadata metadata,
            List<KeywordQuery> requested,
            List<ConvertedEsignDocument.KeywordMatch> providerMatches
    ) {
        List<ContractPdfDocument.Page> pages = normalizedPages(metadata);
        List<ContractPdfDocument.FieldKeywordMatches> grouped = groupMatches(
                requested, providerMatches, pages.size());
        try {
            return new ContractPdfDocument(
                    pdfFilename(source.filename()),
                    pdfContent,
                    Sha256Digests.bytes(pdfContent),
                    pages,
                    grouped
            );
        } catch (IllegalArgumentException exception) {
            throw ContractException.previewPdfInvalid();
        }
    }

    private ConvertedEsignDocument invokeEsign(
            SecurityContext context,
            Long asyncJobId,
            SourceDocument source,
            List<KeywordQuery> keywords,
            PhaseObserver observer
    ) {
        try {
            return Objects.requireNonNull(conversionService.convert(
                    new ConvertEsignDocumentCommand(
                            context.tenantId(),
                            context.appId(),
                            asyncJobId,
                            source.filename(),
                            source.contentType(),
                            source.content(),
                            keywords.stream().map(query -> new EsignKeywordQuery(
                                    query.fieldKey(), query.keyword())).toList()
                    ),
                    (phase, outcome, duration) -> observer.record(
                            mapPhase(phase), mapOutcome(outcome), duration
                    )
            ), "eSign conversion result must not be null");
        } catch (EsignException exception) {
            if ("ESIGN_PROVIDER_RESULT_UNKNOWN".equals(exception.errorCode())) {
                throw ContractException.pdfConversionResultUnknown();
            }
            if ("ESIGN_PROVIDER_UNAVAILABLE".equals(exception.errorCode())) {
                throw ContractException.pdfConversionUnavailable();
            }
            if ("ESIGN_DOCUMENT_CONVERSION_TIMEOUT".equals(exception.errorCode())) {
                throw ContractException.pdfConversionTimeout();
            }
            throw ContractException.pdfConversionFailed();
        } catch (RuntimeException exception) {
            throw ContractException.pdfConversionFailed();
        }
    }

    private static ContractPdfWorkflowMetrics.Phase mapPhase(
            EsignDocumentConversionApplicationService.Phase phase
    ) {
        return switch (phase) {
            case DOCUMENT_CONVERSION ->
                    ContractPdfWorkflowMetrics.Phase.DOCUMENT_CONVERSION;
            case KEYWORD_QUERY ->
                    ContractPdfWorkflowMetrics.Phase.KEYWORD_QUERY;
        };
    }

    private static ContractPdfWorkflowMetrics.Outcome mapOutcome(
            EsignDocumentConversionApplicationService.Outcome outcome
    ) {
        return switch (outcome) {
            case SUCCESS -> ContractPdfWorkflowMetrics.Outcome.SUCCESS;
            case FAILURE -> ContractPdfWorkflowMetrics.Outcome.FAILURE;
            case TIMEOUT -> ContractPdfWorkflowMetrics.Outcome.TIMEOUT;
        };
    }

    private static List<ContractPdfDocument.FieldKeywordMatches> groupMatches(
            List<KeywordQuery> requested,
            List<ConvertedEsignDocument.KeywordMatch> providerMatches,
            int pageCount
    ) {
        Map<String, KeywordQuery> queryByField = new LinkedHashMap<>();
        Map<String, List<ContractPdfDocument.KeywordMatch>> matchesByField = new LinkedHashMap<>();
        for (KeywordQuery query : requested) {
            queryByField.put(query.fieldKey(), query);
            matchesByField.put(query.fieldKey(), new ArrayList<>());
        }
        try {
            for (ConvertedEsignDocument.KeywordMatch match : List.copyOf(Objects.requireNonNull(
                    providerMatches, "providerMatches must not be null"))) {
                List<ContractPdfDocument.KeywordMatch> matches = matchesByField.get(match.fieldKey());
                if (matches == null || match.occurrence() != matches.size() + 1
                        || match.pageNo() > pageCount) {
                    throw ContractException.previewPdfInvalid();
                }
                matches.add(new ContractPdfDocument.KeywordMatch(
                        match.occurrence(), match.pageNo(), decimal(match.x()), decimal(match.y())));
            }
            return queryByField.values().stream()
                    .map(query -> new ContractPdfDocument.FieldKeywordMatches(
                            query.fieldKey(), query.keyword(), matchesByField.get(query.fieldKey())))
                    .toList();
        } catch (ContractException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw ContractException.previewPdfInvalid();
        }
    }

    private static List<KeywordQuery> validateQueries(List<KeywordQuery> keywords) {
        List<KeywordQuery> copy = List.copyOf(Objects.requireNonNull(keywords, "keywords must not be null"));
        Set<String> fields = new HashSet<>();
        for (KeywordQuery query : copy) {
            if (!fields.add(query.fieldKey())) {
                throw new IllegalArgumentException("keyword query fieldKey must be unique");
            }
        }
        return copy;
    }

    private static <T> T observe(
            PhaseObserver observer,
            ContractPdfWorkflowMetrics.Phase phase,
            ObservedOperation<T> operation
    ) {
        long startedAt = System.nanoTime();
        try {
            T result = operation.invoke();
            observer.record(phase, ContractPdfWorkflowMetrics.Outcome.SUCCESS,
                    durationSince(startedAt));
            return result;
        } catch (ContractException exception) {
            observer.record(phase, contractOutcome(exception), durationSince(startedAt));
            throw exception;
        } catch (RuntimeException exception) {
            observer.record(phase, ContractPdfWorkflowMetrics.Outcome.FAILURE,
                    durationSince(startedAt));
            throw exception;
        }
    }

    private static Duration durationSince(long startedAt) {
        long elapsed = System.nanoTime() - startedAt;
        return elapsed < 0 ? Duration.ZERO : Duration.ofNanos(elapsed);
    }

    private static ContractPdfWorkflowMetrics.Outcome contractOutcome(
            ContractException exception
    ) {
        return "CONTRACT_PDF_CONVERSION_TIMEOUT".equals(exception.errorCode())
                ? ContractPdfWorkflowMetrics.Outcome.TIMEOUT
                : ContractPdfWorkflowMetrics.Outcome.FAILURE;
    }

    @FunctionalInterface
    private interface ObservedOperation<T> {
        T invoke();
    }
}
