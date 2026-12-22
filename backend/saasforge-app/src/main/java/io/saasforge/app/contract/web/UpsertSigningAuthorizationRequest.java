package io.saasforge.app.contract.web;

import io.saasforge.contract.domain.ContractSigningCapacity;

import java.time.Instant;

public record UpsertSigningAuthorizationRequest(
        String id,
        String signingEntityId,
        String signerProfileId,
        ContractSigningCapacity capacity,
        Instant effectiveFrom,
        Instant effectiveTo,
        String versionNo
) {
}
