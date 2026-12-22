package io.saasforge.contract.port;

import io.saasforge.contract.application.ContractPdfDocument;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.security.SecurityContext;

import java.time.Duration;
import java.util.Objects;

public interface ContractPdfConversionPort {

    default ContractPdfDocument convert(
            SecurityContext context,
            Long asyncJobId,
            SourceDocument source,
            java.util.List<KeywordQuery> keywords
    ) {
        return convert(context, asyncJobId, source, keywords, PhaseObserver.noop());
    }

    ContractPdfDocument convert(
            SecurityContext context,
            Long asyncJobId,
            SourceDocument source,
            java.util.List<KeywordQuery> keywords,
            PhaseObserver observer
    );

    @FunctionalInterface
    interface PhaseObserver {

        void record(
                ContractPdfWorkflowMetrics.Phase phase,
                ContractPdfWorkflowMetrics.Outcome outcome,
                Duration duration
        );

        static PhaseObserver noop() {
            return (phase, outcome, duration) -> {
                Objects.requireNonNull(phase, "phase must not be null");
                Objects.requireNonNull(outcome, "outcome must not be null");
                Objects.requireNonNull(duration, "duration must not be null");
            };
        }
    }

    record SourceDocument(String filename, String contentType, byte[] content) {

        public SourceDocument {
            filename = requireText(filename, "filename");
            contentType = requireText(contentType, "contentType");
            content = Objects.requireNonNull(content, "content must not be null").clone();
            if (content.length == 0) {
                throw new IllegalArgumentException("content must not be empty");
            }
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public String toString() {
            return "SourceDocument[filename=" + filename + ", contentType=" + contentType
                    + ", content=<redacted>]";
        }
    }

    record KeywordQuery(String fieldKey, String keyword) {

        public KeywordQuery {
            fieldKey = requireText(fieldKey, "fieldKey");
            keyword = requireText(keyword, "keyword");
        }

        @Override
        public String toString() {
            return "KeywordQuery[fieldKey=" + fieldKey + ", keyword=<redacted>]";
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
