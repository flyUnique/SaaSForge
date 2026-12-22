package io.saasforge.agent.application.catalog;


import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.definition.AgentDefinitionViews;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.runtime.CapabilityExecutor;
import io.saasforge.security.SecurityContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class AgentCapabilityCatalogQueryService {

    private static final int MAX_PAGE_SIZE = 500;

    private final AgentCapabilityRepository capabilities;
    private final List<CapabilityExecutor> executors;

    public AgentCapabilityCatalogQueryService(
            AgentCapabilityRepository capabilities,
            List<CapabilityExecutor> executors
    ) {
        this.capabilities = Objects.requireNonNull(capabilities, "capabilities must not be null");
        this.executors = List.copyOf(Objects.requireNonNull(executors, "executors must not be null"));
    }

    public AgentDefinitionViews.CapabilityPage listAvailable(
            SecurityContext context,
            io.saasforge.metadata.MetadataScope scope,
            int pageSize,
            Long afterCapabilityVersionId
    ) {
        Objects.requireNonNull(context, "context must not be null");
        io.saasforge.agent.core.scope.AgentMetadataOwners.requireScope(scope);
        MetadataOwner accessScope;
        if (scope == io.saasforge.metadata.MetadataScope.APP) {
            AgentDefinitionService.requirePlatformAdministrator(context);
            accessScope = MetadataOwner.app(context.appId());
        } else {
            accessScope = MetadataOwner.tenant(context.appId(), context.tenantId());
        }
        int limit = pageSize(pageSize);
        List<AgentDefinitionViews.CapabilityView> items = new ArrayList<>();
        long cursor = afterCapabilityVersionId == null ? 0L : Math.max(0L, afterCapabilityVersionId);
        Long next = null;
        while (items.size() <= limit) {
            List<AgentCapabilityVersion> page = capabilities.listVisiblePublishedVersions(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(accessScope), cursor, MAX_PAGE_SIZE);
            if (page.isEmpty()) {
                break;
            }
            for (AgentCapabilityVersion version : page) {
                cursor = Math.max(cursor, version.id());
                if (version.status() == AgentCapabilityVersionStatus.ACTIVE && hasExecutor(version)) {
                    items.add(view(version));
                    if (items.size() > limit) {
                        next = items.get(limit - 1).capabilityVersionId();
                        break;
                    }
                }
            }
            if (next != null || page.size() < MAX_PAGE_SIZE) {
                break;
            }
        }
        return new AgentDefinitionViews.CapabilityPage(items.stream().limit(limit).toList(), next);
    }

    private boolean hasExecutor(AgentCapabilityVersion version) {
        return executors.stream()
                .anyMatch(executor -> executor.executionTarget() == version.executionTarget() && executor.supports(version));
    }

    private static AgentDefinitionViews.CapabilityView view(AgentCapabilityVersion version) {
        return new AgentDefinitionViews.CapabilityView(
                version.id(),
                AgentDefinitionService.scopeName(version.scope()),
                version.ref().capabilityCode(),
                version.ref().capabilityVersion(),
                version.executionTarget(),
                version.status(),
                version.dataClassification(),
                version.requiredPermissions(),
                version.allowedPrincipalTypes(),
                version.allowedAuthenticationMethods(),
                version.audiences(),
                version.riskLevel(),
                version.minimumApprovalMode(),
                version.idempotencyMode(),
                version.timeoutMillis(),
                version.maxInputBytes(),
                version.maxOutputBytes(),
                version.contentHash(),
                version.publishedAt()
        );
    }

    private static int pageSize(int requested) {
        if (requested <= 0) {
            return 20;
        }
        return Math.min(requested, MAX_PAGE_SIZE);
    }
}
