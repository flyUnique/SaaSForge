package io.saasforge.bi.application.common;

import io.saasforge.bi.domain.version.BiVersionStatus;

import java.util.Objects;

/** Explicit dependency contracts; none grants access or substitutes for exact owned seal checks. */
public enum BiDependencySelection implements BiDependencyAdmission {
    CURRENT,
    PINNED,
    INSTALLATION;

    public boolean accepts(boolean enabled, Long currentVersionId, Long selectedVersionId, BiVersionStatus status) {
        Objects.requireNonNull(selectedVersionId, "selectedVersionId");
        Objects.requireNonNull(status, "status");
        return switch (this) {
            case CURRENT -> enabled && selectedVersionId.equals(currentVersionId) && status == BiVersionStatus.PUBLISHED;
            case PINNED -> enabled && (status == BiVersionStatus.PUBLISHED || status == BiVersionStatus.ARCHIVED);
            case INSTALLATION -> status == BiVersionStatus.SEALED || status == BiVersionStatus.PUBLISHED
                    || status == BiVersionStatus.ARCHIVED;
        };
    }
}
