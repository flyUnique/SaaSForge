package io.saasforge.app.im.security;

import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.iam.application.IamAuthenticationException;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImRules;
import io.saasforge.im.core.ImScope;
import io.saasforge.im.port.ImAuthorizationPort;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityContext;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Current IM authorization for authenticated users and persisted background work. */
public final class ImApplicationPolicy implements ImAuthorizationPort {
    private final Predicate<ImScope> activeScopes;
    private final BooleanSupplier ready;
    private final AgentCurrentSecurityContextResolver currentResolver;
    private final AgentRunIdentitySnapshotFactory snapshots;
    public ImApplicationPolicy(Predicate<ImScope> activeScopes) { this(activeScopes, () -> true); }
    public ImApplicationPolicy(Predicate<ImScope> activeScopes, BooleanSupplier ready) {
        this(activeScopes, ready, null, new AgentRunIdentitySnapshotFactory());
    }
    public ImApplicationPolicy(Predicate<ImScope> activeScopes, BooleanSupplier ready,
            AgentCurrentSecurityContextResolver currentResolver, AgentRunIdentitySnapshotFactory snapshots) {
        this.activeScopes = Objects.requireNonNull(activeScopes);
        this.ready = Objects.requireNonNull(ready);
        this.currentResolver = currentResolver;
        this.snapshots = Objects.requireNonNull(snapshots);
    }

    public boolean isActiveScope(ImScope scope) { return activeScopes.test(scope); }

    public boolean isOperationalScope(ImScope scope) {
        return ready.getAsBoolean() && isActiveScope(scope);
    }

    public void requireOperationalScope(ImScope scope) {
        ImRules.require(isActiveScope(scope), "IM_TENANT_NOT_ENABLED");
        ImRules.require(ready.getAsBoolean(), "IM_FEATURE_UNAVAILABLE");
    }

    public boolean available(SecurityContext context) {
        return availableContext(context) != null;
    }
    public SecurityContext availableContext(SecurityContext context) {
        try {
            SecurityContext current = current(context);
            return current.hasDataScope("im", DataScopeType.ALL)
                    && isOperationalScope(ImActor.from(current).scope()) ? current : null;
        } catch (ImException denied) {
            return null;
        }
    }
    public void require(SecurityContext context, String permission) {
        requireCurrent(current(context), permission);
    }
    private void requireCurrent(SecurityContext current, String... permissions) {
        requireOperationalScope(ImActor.from(current).scope());
        ImRules.require(current.hasDataScope("im", DataScopeType.ALL)
                && Arrays.stream(permissions).allMatch(current::hasPermission), "IM_PERMISSION_DENIED");
    }
    public SecurityContext current(SecurityContext context) {
        ImActor expected = ImActor.from(context);
        if (currentResolver == null) {
            return context;
        }
        try {
            SecurityContext current = currentResolver.resolve(snapshots.snapshot(context));
            ImRules.require(expected.equals(ImActor.from(current)), "IM_IDENTITY_MISMATCH");
            return current;
        } catch (AgentIdentityUnavailableException failure) {
            Throwable cause = failure.getCause();
            if (cause == null || cause instanceof RefreshSessionException
                    || cause instanceof IamAuthenticationException
                    || cause instanceof IamTenantAccessDeniedException) {
                throw new ImException("IM_IDENTITY_UNAVAILABLE");
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException("IM_IDENTITY_LOOKUP_UNAVAILABLE", failure);
        }
    }
    @Override public SecurityContext currentForSend(SecurityContext context) {
        var fresh = current(context);
        requireCurrent(fresh, "im:message:send", "agent:thread:run");
        return fresh;
    }
    @Override public SecurityContext currentForRead(SecurityContext context) {
        SecurityContext fresh = current(context);
        requireCurrent(fresh, "im:conversation:read");
        return fresh;
    }
    public void requireSend(SecurityContext context) {
        currentForSend(context);
    }
    @Override public void requireConfigurationManager(SecurityContext context) { require(context, "im:channel:manage"); }
    @Override public void requireMembershipManager(SecurityContext context, Long conversationId) { require(context, "im:member:manage"); }
    @Override public void requireHandler(SecurityContext context, Long conversationId) { require(context, "im:conversation:handle"); }
    @Override public void requireFeedbackRead(SecurityContext context) { require(context, "im:feedback:read"); }
    @Override public void requireFeedbackWrite(SecurityContext context) { require(context, "im:feedback:write"); }
    @Override public void requireDiagnosticRead(SecurityContext context) { require(context, "im:diagnostic:read"); }
}
