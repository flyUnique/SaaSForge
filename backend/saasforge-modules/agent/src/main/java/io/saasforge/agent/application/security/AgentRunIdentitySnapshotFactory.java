package io.saasforge.agent.application.security;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;

import java.util.Comparator;
import java.util.Objects;

public final class AgentRunIdentitySnapshotFactory {

    public AgentRunIdentitySnapshot snapshot(SecurityContext context) {
        SecurityContext requiredContext = Objects.requireNonNull(context, "context must not be null");
        return new AgentRunIdentitySnapshot(
                requiredContext.appId(),
                requiredContext.appCode(),
                requiredContext.appContext().appName(),
                requiredContext.appContext().appVersion(),
                requiredContext.tenantId(),
                requiredContext.actor().actorType(),
                requiredContext.actor().actorId(),
                requiredContext.authMethod(),
                requiredContext.sessionId(),
                requiredContext.traceId(),
                digestStrings(requiredContext.roleCodes()),
                digestStrings(requiredContext.permissionCodes()),
                digestDataScopes(requiredContext),
                digestOrgContext(requiredContext)
        );
    }

    private String digestStrings(Iterable<String> values) {
        ArrayNode node = AgentCanonicalJsonNodeFactory.arrayNode();
        values.forEach(node::add);
        sortTextArray(node);
        return AgentCanonicalJson.sha256Hex(node);
    }

    private String digestDataScopes(SecurityContext context) {
        ArrayNode node = AgentCanonicalJsonNodeFactory.arrayNode();
        context.dataScopes().stream()
                .sorted(Comparator.comparing(SecurityDataScope::resourceCode)
                        .thenComparing(scope -> scope.scopeType().name())
                        .thenComparing(scope -> scope.bindingId() == null ? "" : scope.bindingId()))
                .forEach(scope -> {
                    ObjectNode item = AgentCanonicalJsonNodeFactory.objectNode();
                    item.put("resourceCode", scope.resourceCode());
                    item.put("scopeType", scope.scopeType().name());
                    if (scope.bindingId() != null) {
                        item.put("bindingId", scope.bindingId());
                    }
                    node.add(item);
                });
        return AgentCanonicalJson.sha256Hex(node);
    }

    private String digestOrgContext(SecurityContext context) {
        ObjectNode node = AgentCanonicalJsonNodeFactory.objectNode();
        if (context.primaryOrgId() != null) {
            node.put("primaryOrgId", context.primaryOrgId());
        }
        ArrayNode orgIds = AgentCanonicalJsonNodeFactory.arrayNode();
        context.orgIds().stream().sorted().forEach(orgIds::add);
        node.set("orgIds", orgIds);
        ArrayNode positionIds = AgentCanonicalJsonNodeFactory.arrayNode();
        context.positionIds().stream().sorted().forEach(positionIds::add);
        node.set("positionIds", positionIds);
        return AgentCanonicalJson.sha256Hex(node);
    }

    private void sortTextArray(ArrayNode node) {
        java.util.List<String> values = new java.util.ArrayList<>();
        node.forEach(value -> values.add(value.asText()));
        values.sort(String::compareTo);
        node.removeAll();
        values.forEach(node::add);
    }
}
