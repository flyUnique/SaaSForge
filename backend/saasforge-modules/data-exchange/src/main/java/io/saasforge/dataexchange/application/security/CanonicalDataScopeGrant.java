package io.saasforge.dataexchange.application.security;

import io.saasforge.security.DataScopeType;

import java.util.Comparator;
import java.util.Objects;

public record CanonicalDataScopeGrant(
        DataScopeType scopeType,
        String bindingId
) implements Comparable<CanonicalDataScopeGrant> {

    private static final Comparator<CanonicalDataScopeGrant> ORDER = Comparator
            .comparing((CanonicalDataScopeGrant grant) -> grant.scopeType().name())
            .thenComparing(CanonicalDataScopeGrant::bindingId, Comparator.nullsFirst(String::compareTo));

    public CanonicalDataScopeGrant {
        Objects.requireNonNull(scopeType, "scopeType must not be null");
        if (bindingId != null && bindingId.isBlank()) {
            throw new IllegalArgumentException("bindingId must not be blank");
        }
    }

    @Override
    public int compareTo(CanonicalDataScopeGrant other) {
        return ORDER.compare(this, Objects.requireNonNull(other, "other"));
    }
}
