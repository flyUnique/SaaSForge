package io.saasforge.bi.application.dashboard;

import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface BiDatasetLoader {

    BiDatasetLoadResult load(SecurityContext context, BiDatasetPlan plan, boolean forceRefresh);
}
