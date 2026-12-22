package io.saasforge.bi.application.port;

import java.util.Optional;

/** Deployed frontend program contracts, supplied by trusted application code. */
public interface BiDashboardRendererCatalogPort {
    Optional<BiDashboardRendererDefinition> find(String rendererKey);
}
