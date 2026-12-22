package io.saasforge.retention.application;

import io.saasforge.retention.core.RetentionTargetView;
import io.saasforge.security.SecurityContext;

import java.util.List;
import java.util.Objects;

public final class RetentionTargetCatalog {

    private final RetentionPolicyRegistry registry;

    public RetentionTargetCatalog(RetentionPolicyRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

    public List<RetentionTargetView> listTargets() {
        return registry.targets();
    }

    public List<RetentionTargetView> listTargets(SecurityContext context) {
        DataRetentionAccess.requireRead(context);
        return listTargets();
    }

    public RetentionTargetView getTarget(String targetCode) {
        return registry.target(targetCode);
    }
}
