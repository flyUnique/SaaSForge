package io.saasforge.esign.application;

import io.saasforge.esign.domain.EsignSubjectRef;

import java.util.List;
import java.util.Objects;

public record EsignProviderReadiness(boolean ready, List<Error> errors) {

    public EsignProviderReadiness {
        errors = List.copyOf(Objects.requireNonNull(errors, "errors must not be null"));
        if (ready == !errors.isEmpty()) {
            throw new IllegalArgumentException("ready must match errors");
        }
    }

    public record Error(String slot, EsignSubjectRef subjectRef, String message) {
        public Error {
            if (slot == null || slot.isBlank()) {
                throw new IllegalArgumentException("slot must not be blank");
            }
            Objects.requireNonNull(subjectRef, "subjectRef must not be null");
            if (message == null || message.isBlank()) {
                throw new IllegalArgumentException("message must not be blank");
            }
        }
    }
}
