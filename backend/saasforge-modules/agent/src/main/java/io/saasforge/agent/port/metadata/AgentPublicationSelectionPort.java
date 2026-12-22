package io.saasforge.agent.port.metadata;

import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.security.SecurityContext;
import java.util.Objects;
import java.util.Optional;

/** Agent-owned selection process and immutable installation coordinates; native content remains in native history. */
public interface AgentPublicationSelectionPort {
    record Publication(Long parentId, Long versionId, AgentPublicationDisposition disposition,
            Long previousSelectedVersionId, boolean previousAuthorAbsent, String versionDigest, long installationActionId) {
        public Publication {
            if (parentId == null || parentId <= 0 || versionId == null || versionId <= 0 || installationActionId <= 0
                    || previousSelectedVersionId != null && previousSelectedVersionId <= 0
                    || versionDigest == null || !versionDigest.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Invalid Agent publication coordinates");
            Objects.requireNonNull(disposition);
        }
    }
    void lock(NativeInstallationJournal.Key key);
    boolean authorAbsent(NativeInstallationJournal.Key key, Long parentId);
    void select(SecurityContext original, NativeInstallationJournal.Key key, Long parentId, Long versionId, boolean authorAbsent);
    /** Retiring current clears selection. It never promotes an arbitrary retained PINNED version. */
    void clearIfSelected(SecurityContext original, NativeInstallationJournal.Key key, Long parentId, Long retiredId);
    void recordPublication(NativeInstallationJournal.Key key, NativeInstallationReference reference, Publication publication);
    /** A real same-material native compensation action that explains the current full state in this package. */
    boolean qualifiesWithdrawalState(NativeInstallationJournal.Key key, NativeInstallationReference reference, String stateDigest);
    Optional<Publication> publication(NativeInstallationJournal.Key key, NativeInstallationReference reference, Long versionId);
}
