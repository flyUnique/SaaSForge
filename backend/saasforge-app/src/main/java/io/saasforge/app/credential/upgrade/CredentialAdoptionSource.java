package io.saasforge.app.credential.upgrade;

import io.saasforge.credential.core.model.CredentialAuthenticationScheme;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerPolicy;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialScope;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** Offline contract implemented by the app composition of the legacy resource's owning module. */
public interface CredentialAdoptionSource {
    String batchCode();

    /** Stable owner protocol label written into the per-batch receipt. */
    String stageVersion();

    /** Gather any bounded external eligibility evidence before opening the owner transaction. */
    default InventoryPreparation prepareInventory(JdbcTemplate jdbc) { return () -> { }; }

    interface InventoryPreparation extends AutoCloseable {
        @Override void close();
    }

    /** Complete eligible inventory, including still-eligible revisions whose material is missing. Safe metadata only. */
    List<InventoryItem> inventory(JdbcTemplate jdbc);

    /** Fence inventory and every admission or writer that can change it, including new eligible rows. */
    void lockInventory(JdbcTemplate jdbc);

    /** Check native jobs, sessions, leases and other live references under the same owner fence. */
    boolean quiescent(JdbcTemplate jdbc);

    /** Read only the explicitly authorized revision, after the inventory and quiescence checks. */
    CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization);

    /** Resolve the current immutable runtime resource identity without preparing or writing a replacement. */
    CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization);

    /** Prepare the immutable runtime resource identity only during the authorized import. */
    default CredentialConsumerRef prepareConsumer(JdbcTemplate jdbc, Authorization authorization) {
        return consumer(jdbc, authorization);
    }

    default CredentialConsumerRef prepareConsumer(JdbcTemplate jdbc, Authorization authorization, String executionReference) {
        return prepareConsumer(jdbc, authorization);
    }

    void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding);

    boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding);

    /**
     * Detach the exact staged link under the owner fence. Prove that no live native reference needs the link,
     * including when its old source revision disappeared. Keep legacy material and any other links intact.
     */
    boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding);

    /** Owner updates commit with the gate. Keep the fenced legacy source and native drain checks usable until commit. */
    default void finishCutover(JdbcTemplate jdbc) { }

    default void finishCutover(JdbcTemplate jdbc, String executionReference) {
        finishCutover(jdbc);
    }

    default void finishCutover(JdbcTemplate jdbc, long adoptionAttempt, String executionReference) {
        finishCutover(jdbc, executionReference);
    }

    /** Registered through the standalone launcher ServiceLoader. Factories do not start runtime Providers. */
    interface Factory {
        String batchCode();

        /** Load safe configuration here. Read material only in the owner's readMaterial implementation. */
        CredentialAdoptionSource create(Function<String, String> environment);
    }

    enum MaterialOrigin { ENCRYPTED_RECORD, CONTROLLED_FILE, DEPLOYMENT_VARIABLE }

    record SourceCoordinate(String kind, CredentialScope owner, Long resourceId, String namespace, String code,
            String revision) {
        public SourceCoordinate {
            CredentialConsumerRef.requireType(kind);
            Objects.requireNonNull(owner);
            if (resourceId == null) {
                requireToken(namespace);
                requireToken(code);
            } else if (resourceId <= 0 || namespace != null || code != null) {
                throw new IllegalArgumentException("SOURCE_COORDINATE_INVALID");
            }
            requireToken(revision);
        }
    }

    /** All strings and both digests inside the policy derive only from approved non-secret metadata. */
    record BindingPlan(CredentialScope consumerScope, String consumerType, String purpose,
            CredentialConsumerPolicy policy, CredentialAuthenticationScheme scheme, long materialVersion, boolean pinVersion) {
        public BindingPlan {
            Objects.requireNonNull(consumerScope);
            CredentialConsumerRef.requireType(consumerType);
            if (purpose == null || !purpose.matches("[A-Z][A-Z0-9_]{0,31}") || materialVersion < 1) {
                throw new IllegalArgumentException("BINDING_PLAN_INVALID");
            }
            Objects.requireNonNull(policy);
            Objects.requireNonNull(scheme);
        }
    }

    record Authorization(SourceCoordinate source, MaterialOrigin origin, CredentialScope targetScope, BindingPlan binding) {
        public Authorization {
            Objects.requireNonNull(source);
            Objects.requireNonNull(origin);
            Objects.requireNonNull(targetScope);
            Objects.requireNonNull(binding);
        }
    }

    record InventoryItem(Authorization authorization, boolean materialAvailable) {
        public InventoryItem {
            Objects.requireNonNull(authorization);
        }
    }

    private static void requireToken(String value) {
        if (value == null || !value.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
            throw new IllegalArgumentException("SOURCE_COORDINATE_INVALID");
        }
    }
}
