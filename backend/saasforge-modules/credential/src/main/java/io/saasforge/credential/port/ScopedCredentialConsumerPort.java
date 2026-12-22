package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterialFacts;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialUseContext;
import io.saasforge.credential.core.service.BindCredentialCommand;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;

import java.time.Instant;
import java.util.Objects;

/**
 * Owned by the resource adapter. Runs in the vault transaction before credential and binding row locks.
 * The adapter participates in the owning module's execution, resource and tenant lifecycle lock protocol.
 * For an execution refusal, use {@link ApplicationException} with UNAUTHORIZED, FORBIDDEN, NOT_FOUND or CONFLICT.
 * Credential-specific invalid requests may use {@link CredentialException} with BAD_REQUEST.
 * A refusal during dispatch records a redacted denial and propagates the original exception.
 * Operational failures retain their own error types.
 */
public interface ScopedCredentialConsumerPort {
    String consumerType();

    /** Opt in only when the owner validates a typed proof, the live CUSTOMER session and exact resource access. */
    default boolean supportsCustomerSessionUse() { return false; }

    /** Lock the owning resource and verify its owner, maintenance authority, purpose and material scheme. */
    CredentialConsumerPolicy lockForBinding(SecurityContext context, BindCredentialCommand command);

    /** Pure validation under the vault root lock. It must not query or lock an owning resource. */
    default void validateSigningMaterial(String purpose, CredentialAuthenticationScheme scheme, CredentialMaterialFacts material) { }

    /** Verify maintenance authority and that the binding's original resource revision has no remaining execution rights. */
    void lockForUnbinding(SecurityContext context, CredentialBinding binding);

    /** Lock and verify the persisted session or exact business attempt, its access, and the live resource association. */
    CredentialConsumerPolicy lockForAppUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution);

    /**
     * Return the hard cutoff observed while holding the owner's live execution locks.
     * The vault rechecks it after acquiring credential locks and caps the outbound permit.
     */
    default AppAdmission lockForAppAdmission(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) {
        return new AppAdmission(lockForAppUse(context, binding, execution), context.deadline());
    }

    record AppAdmission(CredentialConsumerPolicy policy, Instant deadline) {
        public AppAdmission {
            Objects.requireNonNull(policy);
            Objects.requireNonNull(deadline);
        }
    }

    /** Persist a single-use owner dispatch admission after credential checks and in the same transaction. */
    default void confirmAppDispatch(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.App execution) { }

    /** Schedules cleanup of this binding generation after commit, without taking owning resource locks. */
    default void bindingInvalidated(CredentialBinding binding) { }

    /** Platform access requires explicit verification of the infrastructure resource and execution reference. */
    default CredentialConsumerPolicy lockForPlatformUse(CredentialUseContext context, CredentialBinding binding,
            CredentialExecution.Platform execution) {
        throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_PLATFORM_EXECUTION_UNREGISTERED");
    }
}
