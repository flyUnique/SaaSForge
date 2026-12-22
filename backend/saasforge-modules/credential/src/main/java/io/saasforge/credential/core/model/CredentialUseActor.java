package io.saasforge.credential.core.model;

import io.saasforge.security.PrincipalType;

import java.util.Objects;

/** Subject of a credential use fact, with separate provenance for CUSTOMER sessions and SYSTEM executions. */
public record CredentialUseActor(PrincipalType type, Long id, String executionReference) {
    public CredentialUseActor {
        switch (Objects.requireNonNull(type)) {
            case SYS_USER -> {
                CredentialValues.id(id);
                if (executionReference != null) throw invalid();
            }
            case CUSTOMER -> {
                CredentialValues.id(id);
                requireReference(executionReference);
            }
            case SYSTEM -> {
                if (id != null) throw invalid();
                requireReference(executionReference);
            }
            default -> throw invalid();
        }
    }

    public static CredentialUseActor system(String reference) {
        return new CredentialUseActor(PrincipalType.SYSTEM, null, reference);
    }

    private static void requireReference(String reference) {
        CredentialValues.text(reference, 200);
        if (!reference.equals(reference.trim()) || reference.chars().anyMatch(Character::isISOControl)) throw invalid();
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("CREDENTIAL_USE_ACTOR_INVALID");
    }
}
