package io.saasforge.contract.application.command;

public record UpdateSealProfileCommand(
        Long sealProfileId,
        String sealCode,
        String sealName,
        String purpose,
        long versionNo
) {
}
