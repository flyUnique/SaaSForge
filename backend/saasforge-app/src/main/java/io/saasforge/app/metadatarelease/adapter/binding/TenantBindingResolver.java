package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamAuthenticationException;
import io.saasforge.iam.application.IamTenantAccessDeniedException;
import io.saasforge.iam.core.app.IamTenantAppGrant;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.TenantContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class TenantBindingResolver implements EnvironmentBindingResolver {
    private final IamAuthenticationService authentication;
    private final IamAppRepository apps;
    private final PortableArtifactJson json = new PortableArtifactJson();

    public TenantBindingResolver(IamAuthenticationService authentication, IamAppRepository apps) {
        this.authentication = Objects.requireNonNull(authentication, "authentication must not be null");
        this.apps = Objects.requireNonNull(apps, "apps must not be null");
    }

    @Override public BindingValue.Kind kind() { return BindingValue.Kind.TENANT; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        requireApp(access);
        var available = authorizedTenants(access).stream()
                .filter(tenant -> query.search().isEmpty() || tenant.tenantCode().contains(query.search())
                        || tenant.tenantName().contains(query.search()))
                .sorted(java.util.Comparator.comparing(TenantContext::tenantCode)).flatMap(tenant -> {
                    try {
                        var target = resolve(scope, requirement, new BindingValue.Tenant(tenant.tenantId()));
                        return java.util.stream.Stream.of(new BindingCandidate(target.value(), tenant.tenantName(), target.targetConfigRevision()));
                    } catch (IllegalArgumentException | IamAuthenticationException | IamTenantAccessDeniedException exception) {
                        return java.util.stream.Stream.<BindingCandidate>empty();
                    }
                }).toList();
        return BindingCandidatePage.slice(available, query);
    }

    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        if (!(value instanceof BindingValue.Tenant tenant)) throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        requireApp(access);
        TenantContext target = authorizedTenants(access).stream().filter(t -> t.tenantId().equals(tenant.tenantId()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("RELEASE_TARGET_TENANT_DENIED"));
        IamTenantAppGrant grant = apps.findGrantsByTenantId(target.tenantId()).stream()
                .filter(g -> g.appId().equals(access.appId()) && "ACTIVE".equals(g.status()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("RELEASE_TARGET_TENANT_APP_DISABLED"));
        var current = authentication.createSecurityContext(access.actor().id(),target.tenantId(),access.securityContext().appContext());
        if (!access.securityContext().hasPermission(scope.permission()) || !current.hasPermission(scope.permission())
                || !current.tenantId().equals(target.tenantId()) || !current.appId().equals(access.appId())
                || current.actor().actorType() != PrincipalType.SYS_USER || !current.actor().actorId().equals(access.actor().id()))
            throw new IllegalArgumentException("RELEASE_TARGET_TENANT_DENIED");
        String revision = grant.grantId() + ":" + grant.versionNo();
        String evidence = json.digestValue(Map.of("appId", access.appId().toString(), "appCode", access.appCode(),
                "tenantId", target.tenantId().toString(), "tenantCode", target.tenantCode(),
                "tenantVersion", target.tenantVersion(), "grantRevision", revision, "grantStatus", grant.status()));
        return new ResolvedBinding(value, revision, evidence);
    }

    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_TENANT_CHANGED", requirement.logicalKey(), "value.tenantId")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException | IamAuthenticationException | IamTenantAccessDeniedException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_TENANT_UNAVAILABLE",
                    requirement.logicalKey(), "value.tenantId")), json.digestValue("RELEASE_TARGET_TENANT_UNAVAILABLE"));
        }
    }

    private List<TenantContext> authorizedTenants(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER) throw new IllegalArgumentException("RELEASE_TARGET_TENANT_DENIED");
        return authentication.availableTenants(access.actor().id(), access.appId());
    }

    private void requireApp(ReleaseAccess access) {
        boolean active = apps.findByIds(List.of(access.appId())).stream().anyMatch(app ->
                app.appId().equals(access.appId()) && app.appCode().equals(access.appCode()) && "ACTIVE".equals(app.status()));
        if (!active) throw new IllegalArgumentException("RELEASE_TARGET_APP_DISABLED");
    }
}
