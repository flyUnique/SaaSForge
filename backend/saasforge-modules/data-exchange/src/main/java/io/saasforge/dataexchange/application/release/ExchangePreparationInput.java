package io.saasforge.dataexchange.application.release;

import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

/** Immutable, credential-free owned input, used to distinguish exact retries from a changed preparation command. */
public record ExchangePreparationInput(ExchangeCandidateRef ref, String inputJson, String inputDigest) {
    public ExchangePreparationInput {
        Objects.requireNonNull(ref, "ref");
        inputJson = ExchangeJsonCanonicalizer.canonicalObject(inputJson, "inputJson");
        if (inputJson.getBytes(StandardCharsets.UTF_8).length > 262144)
            throw new IllegalArgumentException("EXCHANGE_INSTALLATION_INPUT_LIMIT_EXCEEDED");
        ExchangeContentDigest.requireMatches(inputDigest, inputJson);
    }

    public static ExchangePreparationInput create(ExchangeCandidateRef ref, String inputJson) {
        String canonical = ExchangeJsonCanonicalizer.canonicalObject(inputJson, "inputJson");
        return new ExchangePreparationInput(ref, canonical, ExchangeContentDigest.sha256(canonical));
    }

    public String preparationKey() {
        return key(ref.owner(), ref.type(), ref.preparation(), ref.operationTenantId(), ref.stepKey());
    }

    public static String key(io.saasforge.metadata.installation.NativeMetadataOwner owner,
            io.saasforge.dataexchange.application.common.ExchangeResourceType type,
            io.saasforge.metadata.installation.NativeInstallationReference preparation, Long operationTenantId, String stepKey) {
        return ExchangeContentDigest.sha256(owner.scope(), owner.appId(), owner.tenantId(), type, preparation.installationId(),
                preparation.planRevision(), preparation.materialDigest(), operationTenantId, stepKey);
    }
}
