package io.saasforge.fileparsing.core.toolflow.plan;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;

import java.util.Map;
import java.util.Objects;

public record FileParseFlowExpressionPlan(PublishedExpressionPlan expression, Identity identity,
        Map<String, FileParseFlowPortSchema> inputs, String bindingDigest, String capabilityDigest) {
    public FileParseFlowExpressionPlan {
        Objects.requireNonNull(expression); Objects.requireNonNull(identity);
        inputs = Map.copyOf(Objects.requireNonNull(inputs));
        bindingDigest = FileParseFlowContracts.digest(bindingDigest);
        if (capabilityDigest == null || !capabilityDigest.matches("sha256:[a-f0-9]{64}"))
            throw new IllegalArgumentException("shared expression capability digest required");
    }
    @JsonIgnore public ExpressionPlanIdentity nativeIdentity() { return identity.nativeIdentity(); }
    public record Identity(Long appId, Long tenantId, String resourceId, long resourceVersion, String nodePath, String slot) {
        public Identity {
            appId = FileParseFlowContracts.positiveId(appId);
            if (tenantId != null) tenantId = FileParseFlowContracts.positiveId(tenantId);
            resourceId = FileParseFlowContracts.text(resourceId, "profile identity");
            nodePath = FileParseFlowContracts.text(nodePath, "expression node path");
            slot = FileParseFlowContracts.text(slot, "expression slot");
            if (resourceVersion < 1) throw new IllegalArgumentException("positive content version required");
        }
        @JsonIgnore public ExpressionPlanIdentity nativeIdentity() {
            return new ExpressionPlanIdentity(tenantId == null ? ExpressionScopeKey.app(appId) : ExpressionScopeKey.tenant(appId, tenantId),
                    "file-parse-profile", resourceId, resourceVersion, nodePath, slot);
        }
        public static Identity of(ExpressionPlanIdentity nativeIdentity) {
            if (!"file-parse-profile".equals(nativeIdentity.resourceNamespace())) throw new IllegalArgumentException("invalid flow expression namespace");
            Long appId = switch (nativeIdentity.scope()) {
                case ExpressionScopeKey.App app -> app.appId();
                case ExpressionScopeKey.Tenant tenant -> tenant.appId();
                case ExpressionScopeKey.Global ignored -> throw new IllegalArgumentException("App scope required");
            };
            Long tenantId = nativeIdentity.scope() instanceof ExpressionScopeKey.Tenant tenant ? tenant.tenantId() : null;
            return new Identity(appId, tenantId, nativeIdentity.resourceId(), nativeIdentity.resourceVersion(), nativeIdentity.componentKey(), nativeIdentity.expressionKey());
        }
    }
}
