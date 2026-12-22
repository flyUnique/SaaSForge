package io.saasforge.bi.application.common;

import io.saasforge.bi.domain.version.BiVersionStatus;

/** Validation of exact dependency facts; it does not authorize execution. */
public sealed interface BiDependencyAdmission permits BiDependencySelection, BiPublicationDependencySelection {
    boolean accepts(boolean enabled, Long currentVersionId, Long selectedVersionId, BiVersionStatus status);
}
