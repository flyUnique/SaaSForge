package io.saasforge.ai.port;

import io.saasforge.security.SecurityContext;

import java.util.List;

/** Reads model IDs from the deployment-selected gateway using the current operator's authority. */
@FunctionalInterface
public interface AiGatewayModelSource {
    record Catalog(String gatewayKey, List<String> modelIds) {
        public Catalog {
            modelIds = List.copyOf(modelIds);
        }
    }

    Catalog readCatalog(SecurityContext context);
}
