package io.saasforge.contract.application.command;

import io.saasforge.contract.domain.ContractSigningCapacity;

import java.time.Instant;

public record AuthorizeSignerCommand(
        Long signingEntityId,
        Long signerProfileId,
        ContractSigningCapacity capacity,
        Instant effectiveFrom,
        Instant effectiveTo
) {
}
