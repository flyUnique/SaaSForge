package io.saasforge.app.contract.web;

public record UpsertSealProfileRequest(
        String id,
        String signingEntityId,
        String sealCode,
        String sealName,
        String purpose,
        String versionNo
) {
}
