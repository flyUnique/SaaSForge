package io.saasforge.metadata.installation;

import io.saasforge.security.SecurityContext;
import java.util.Objects;
import java.util.Optional;

/** Module-neutral immutable native actions; selectors and lifecycle checks remain with the owning module. */
public interface NativeInstallationJournal {
    enum Action { PREPARE, INSTALL, RESTORE, WITHDRAW }
    record Key(String resourceType, NativeMetadataOwner owner, String resourceCode) {
        public Key {
            resourceType = NativeMetadataRules.text(resourceType, "resourceType");
            if (!resourceType.matches("[A-Z][A-Z0-9_]{0,79}")) throw new IllegalArgumentException("Invalid native type");
            Objects.requireNonNull(owner);
            resourceCode = NativeMetadataRules.text(resourceCode, "resourceCode");
        }
    }
    record Fact(Key key, NativeInstallationReference reference, Long versionId, Action action,
            String beforeProjectionJson, String afterProjectionJson, String afterStateDigest) {
        public Fact {
            Objects.requireNonNull(key); Objects.requireNonNull(reference); Objects.requireNonNull(action);
            versionId = NativeMetadataRules.positive(versionId, "versionId");
            for (String projection : new String[]{beforeProjectionJson, afterProjectionJson}) {
                if (projection == null || projection.isBlank() || projection.length() > 1_048_576)
                    throw new IllegalArgumentException("Invalid native projection");
            }
            if (afterStateDigest == null || !afterStateDigest.matches("(?:sha256:)?[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid native state digest");
        }
    }
    /** Exact owner/resource lock; no fallback to the entry tenant or a default App. Requires a write transaction. */
    void lock(Key key);
    /** Returns the actual persisted action identity for native action references; no identity on failed writes. */
    long append(SecurityContext original, Fact fact);
    /** A genuine restoration qualified by the exact current native state, including its identity and counter. */
    Optional<Fact> findRestorationByState(Key key, String nativeStateDigest);
    Optional<Fact> findPreparation(Key key, NativeInstallationReference reference);
    /** Returns only a genuine installation that has not already been restored or withdrawn. */
    Optional<Fact> findInstallation(Key key, NativeInstallationReference reference, Long versionId);
}
