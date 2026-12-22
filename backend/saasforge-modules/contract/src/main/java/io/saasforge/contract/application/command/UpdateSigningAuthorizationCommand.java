package io.saasforge.contract.application.command;

import io.saasforge.contract.domain.ContractSigningCapacity;

import java.time.Instant;

public record UpdateSigningAuthorizationCommand(
        Long authorizationId,
        ContractSigningCapacity capacity,
        Instant effectiveFrom,
        Instant effectiveTo,
        long versionNo
) {
}
