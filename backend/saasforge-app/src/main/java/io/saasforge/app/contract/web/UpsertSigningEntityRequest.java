package io.saasforge.app.contract.web;

public record UpsertSigningEntityRequest(
        String id,
        String entityCode,
        String entityName,
        String registrationNo,
        String jurisdiction,
        String registeredAddress,
        String versionNo
) {
}
