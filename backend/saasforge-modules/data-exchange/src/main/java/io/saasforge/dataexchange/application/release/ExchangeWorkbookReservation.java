package io.saasforge.dataexchange.application.release;

import io.saasforge.dataexchange.application.common.ExchangeResourceType;

import java.time.Instant;
import java.util.Objects;

/** Technical file allocation; it is never an authored version or a runtime-selectable candidate. */
public record ExchangeWorkbookReservation(ExchangeCandidateRef ref, Long reservedBy, Instant reservedAt, Instant expiresAt) {
    public ExchangeWorkbookReservation {
        Objects.requireNonNull(ref);
        if (ref.type() != ExchangeResourceType.TEMPLATE) throw new IllegalArgumentException("EXCHANGE_INSTALLATION_FILE_RESERVATION_TYPE_INVALID");
        ExchangeCandidateRef.positive(reservedBy, "reservedBy");
        Objects.requireNonNull(reservedAt); Objects.requireNonNull(expiresAt);
        if (!expiresAt.isAfter(reservedAt) || expiresAt.isAfter(reservedAt.plusSeconds(600)))
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_FILE_RESERVATION_EXPIRY_INVALID");
    }

    public Long fileTenantId() { return ref.owner().tenantId() == null ? ref.operationTenantId() : ref.owner().tenantId(); }
}
