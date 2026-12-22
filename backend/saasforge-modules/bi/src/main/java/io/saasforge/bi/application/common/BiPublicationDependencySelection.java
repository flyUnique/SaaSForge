package io.saasforge.bi.application.common;

import io.saasforge.bi.domain.version.BiVersionStatus;

import java.util.Objects;

/**
 * A disabled consumer can retain published content without becoming executable.
 * Exact version roles and native revocation checks still apply. Runtime access
 * always uses BiDependencySelection with enabled providers.
 */
public record BiPublicationDependencySelection(BiDependencySelection selection, boolean consumerEnabled)
        implements BiDependencyAdmission {
    public BiPublicationDependencySelection {
        Objects.requireNonNull(selection, "selection");
        if (selection == BiDependencySelection.INSTALLATION) {
            throw new IllegalArgumentException("BI_PUBLICATION_REQUIRES_NATIVE_DEPENDENCIES");
        }
    }

    @Override
    public boolean accepts(boolean enabled, Long currentVersionId, Long selectedVersionId, BiVersionStatus status) {
        return selection.accepts(!consumerEnabled || enabled, currentVersionId, selectedVersionId, status);
    }
}
