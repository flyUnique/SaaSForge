package io.saasforge.ai.application;

import io.saasforge.ai.port.AiGatewayModelSource;
import io.saasforge.security.SecurityContext;

public final class AiGatewayModelSyncService {
    private final AiModelCatalogApplicationService catalog;
    private final AiGatewayModelSource gateway;

    public AiGatewayModelSyncService(AiModelCatalogApplicationService catalog, AiGatewayModelSource gateway) {
        this.catalog = catalog;
        this.gateway = gateway;
    }

    public AiModelCatalogApplicationService.GatewaySyncResult sync(SecurityContext context) {
        AiModelCatalogApplicationService.requireGatewaySyncAccess(context);
        return catalog.importGatewayModels(context, gateway.readCatalog(context));
    }
}
