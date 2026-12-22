package io.saasforge.contract.application;

import java.time.Duration;
import java.util.Objects;

public interface ContractPdfWorkflowMetrics {

    void recordDuration(Flow flow, Phase phase, Outcome outcome, Duration duration);

    void recordKeywordOutcome(Flow flow, KeywordOutcome outcome);

    static ContractPdfWorkflowMetrics noop() {
        return Noop.INSTANCE;
    }

    enum Flow {
        PREVIEW,
        FORMAL
    }

    enum Phase {
        DOCUMENT_CONVERSION,
        KEYWORD_QUERY,
        LAYOUT_VALIDATION,
        FILE_SAVE
    }

    enum Outcome {
        SUCCESS,
        FAILURE,
        TIMEOUT
    }

    enum KeywordOutcome {
        NOT_FOUND,
        AMBIGUOUS,
        SELECTED
    }

    final class Noop implements ContractPdfWorkflowMetrics {

        private static final Noop INSTANCE = new Noop();

        private Noop() {
        }

        @Override
        public void recordDuration(Flow flow, Phase phase, Outcome outcome, Duration duration) {
            Objects.requireNonNull(flow, "flow must not be null");
            Objects.requireNonNull(phase, "phase must not be null");
            Objects.requireNonNull(outcome, "outcome must not be null");
            Objects.requireNonNull(duration, "duration must not be null");
        }

        @Override
        public void recordKeywordOutcome(Flow flow, KeywordOutcome outcome) {
            Objects.requireNonNull(flow, "flow must not be null");
            Objects.requireNonNull(outcome, "outcome must not be null");
        }
    }
}
