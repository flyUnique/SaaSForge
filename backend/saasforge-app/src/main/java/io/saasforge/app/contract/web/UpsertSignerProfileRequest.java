package io.saasforge.app.contract.web;

public record UpsertSignerProfileRequest(
        String id,
        String signerCode,
        String signerName,
        String mobile,
        String email,
        String versionNo
) {
}
