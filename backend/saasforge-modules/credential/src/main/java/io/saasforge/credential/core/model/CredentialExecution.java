package io.saasforge.credential.core.model;

import io.saasforge.security.ExecutionScope;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Execution proof input. Its owning adapter validates the live session, attempt or registered node. */
public sealed interface CredentialExecution permits CredentialExecution.App, CredentialExecution.Platform {
    ExecutionScope scope();
    Long tenantId();
    Long sourceAppId();
    String reference();

    /** Optional typed provenance interpreted only by the registered owning adapter. */
    interface AppProof { }
    interface PlatformProof { }

    record App(SecurityContext securityContext, String reference, AppProof proof) implements CredentialExecution {
        public App(SecurityContext securityContext, String reference) {
            this(securityContext, reference, null);
        }

        public App {
            Objects.requireNonNull(securityContext);
            ExecutionScope.APP.validate(securityContext.tenantId(), securityContext.appId());
            requireReference(reference);
        }

        @Override public ExecutionScope scope() { return ExecutionScope.APP; }
        @Override public Long tenantId() { return securityContext.tenantId(); }
        @Override public Long sourceAppId() { return securityContext.appId(); }
    }

    record Platform(Long tenantId, String reference, PlatformProof proof) implements CredentialExecution {
        public Platform(Long tenantId, String reference) {
            this(tenantId, reference, null);
        }

        public Platform {
            ExecutionScope.PLATFORM.validate(tenantId, null);
            requireReference(reference);
        }

        @Override public ExecutionScope scope() { return ExecutionScope.PLATFORM; }
        @Override public Long sourceAppId() { return null; }
    }

    private static void requireReference(String reference) {
        CredentialValues.text(reference, 200);
        if (reference.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("CREDENTIAL_EXECUTION_REFERENCE_INVALID");
        }
    }
}
