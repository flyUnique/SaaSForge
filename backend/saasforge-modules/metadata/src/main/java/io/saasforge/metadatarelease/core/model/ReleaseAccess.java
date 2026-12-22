package io.saasforge.metadatarelease.core.model;

import io.saasforge.security.SecurityContext;
import com.fasterxml.jackson.annotation.JsonIgnore;
import io.saasforge.metadata.installation.NativeExecutionFence;

import java.util.Objects;

public record ReleaseAccess(
        Long appId,
        String appCode,
        Long operationTenantId,
        ReleaseActor actor,
        SecurityContext securityContext,
        @JsonIgnore NativeExecutionFence executionFence
) {
    public ReleaseAccess {
        appId = ReleaseModelRules.positive(appId, "appId");
        appCode = ReleaseModelRules.required(appCode, "appCode");
        operationTenantId = ReleaseModelRules.positive(operationTenantId, "operationTenantId");
        Objects.requireNonNull(actor, "actor must not be null");
        Objects.requireNonNull(securityContext, "securityContext must not be null");
        if (!appId.equals(securityContext.appId()) || !appCode.equals(securityContext.appCode())) {
            throw new IllegalArgumentException("release access App does not match security context");
        }
        if (!operationTenantId.equals(securityContext.tenantId())) {
            throw new IllegalArgumentException("release access tenant does not match security context");
        }
        if (actor.type() != securityContext.actor().actorType()
                || !Objects.equals(actor.id(), securityContext.actor().actorId())) {
            throw new IllegalArgumentException("release actor does not match security context");
        }
    }

    public ReleaseAccess(Long appId, String appCode, Long operationTenantId, ReleaseActor actor, SecurityContext securityContext) {
        this(appId, appCode, operationTenantId, actor, securityContext, null);
    }

    public ReleaseAccess withExecutionFence(NativeExecutionFence fence) {
        return new ReleaseAccess(appId, appCode, operationTenantId, actor, securityContext, Objects.requireNonNull(fence));
    }

    public NativeExecutionFence requireExecutionFence() {
        if (executionFence == null) throw new IllegalStateException("METADATA_RELEASE_LIVE_EXECUTION_FENCE_REQUIRED");
        return executionFence;
    }

    /** The live callback is an execution mechanism, never part of the immutable original authority identity. */
    @Override public boolean equals(Object other) {
        return other instanceof ReleaseAccess value && appId.equals(value.appId) && appCode.equals(value.appCode)
                && operationTenantId.equals(value.operationTenantId) && actor.equals(value.actor) && securityContext.equals(value.securityContext);
    }

    @Override public int hashCode() { return Objects.hash(appId, appCode, operationTenantId, actor, securityContext); }
}
