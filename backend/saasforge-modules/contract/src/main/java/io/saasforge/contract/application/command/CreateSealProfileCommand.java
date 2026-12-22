package io.saasforge.contract.application.command;

public record CreateSealProfileCommand(
        Long signingEntityId,
        String sealCode,
        String sealName,
        String purpose
) {
}
