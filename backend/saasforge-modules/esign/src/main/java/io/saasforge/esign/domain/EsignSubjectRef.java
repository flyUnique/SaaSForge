package io.saasforge.esign.domain;

import java.util.Objects;

public record EsignSubjectRef(EsignSubjectRefType type, String id) {

    public EsignSubjectRef {
        Objects.requireNonNull(type, "type must not be null");
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
        id = id.trim();
    }
}
