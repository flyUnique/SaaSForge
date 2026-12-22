package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.common.ExchangePermissionCodes;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionException;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceSecurityPolicyDigest;
import io.saasforge.dataexchange.domain.query.QuerySecurityScopeContract;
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

import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class DataSourceBindingResolver implements EnvironmentBindingResolver {
    private final ExchangeDataSourceRepository sources;
    private final DataSourceConfigurationRevisionRepository revisions;
    private final DataSourceConfigurationRevisionService validation;
    private final DataSourceBindingCandidateRepository candidates;
    private final PortableArtifactJson json = new PortableArtifactJson();
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();

    public DataSourceBindingResolver(ExchangeDataSourceRepository sources, DataSourceConfigurationRevisionRepository revisions,
            DataSourceConfigurationRevisionService validation, DataSourceBindingCandidateRepository candidates) {
        this.sources = Objects.requireNonNull(sources, "sources must not be null");
        this.revisions = Objects.requireNonNull(revisions, "revisions must not be null");
        this.validation = Objects.requireNonNull(validation, "validation must not be null");
        this.candidates = Objects.requireNonNull(candidates, "candidates must not be null");
    }

    @Override public java.util.Set<String> requiredPermissions() { return java.util.Set.of(ExchangePermissionCodes.DATA_SOURCE_READ, ExchangePermissionCodes.DATA_SOURCE_UPDATE); }
    @Override public BindingValue.Kind kind() { return BindingValue.Kind.EXCHANGE_DATA_SOURCE; }

    @Override
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        var access = scope.access();
        requirePermission(access);
        var nativePage = candidates.page(scope.owner(), access.operationTenantId(),
                query.offset(), query.limit(), query.search());
        var available = new java.util.ArrayList<BindingCandidate>();
        for (var candidate : nativePage) {
            try {
                var resolved = resolve(scope, requirement, new BindingValue.DataSource(candidate.dataSourceVersionId(), candidate.configRevisionId()));
                available.add(new BindingCandidate(resolved.value(), candidate.dataSourceCode(), resolved.targetConfigRevision()));
            } catch (IllegalArgumentException | DataSourceConfigurationRevisionException exception) {
                // A stale or incompatible native configuration does not hide later authorized pages.
            }
        }
        Integer next = nativePage.size() == query.limit() ? Math.addExact(query.offset(), nativePage.size()) : null;
        return new BindingCandidatePage(available, next);
    }

    @Override
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var access = scope.access();
        requirePermission(access);
        if (!(value instanceof BindingValue.DataSource target)) throw new IllegalArgumentException("ENVIRONMENT_BINDING_KIND_MISMATCH");
        var version = (scope.owner().scope().equals(MetadataScope.APP) ? sources.findAppSharedVersion(access.appId(),target.versionId())
                : sources.findVersion(access.appId(), scope.resourceTenantId(), target.versionId()))
                .filter(v -> v.isExecutableWhenPinned()).orElseThrow(() -> unavailable());
        var source = sources.findForAcquisition(access.appId(), version.dataSourceId())
                .filter(s -> s.enabled()).orElseThrow(() -> unavailable());
        var revision = revisions.find(access.appId(), target.configRevisionId())
                .filter(r -> !r.revoked() && r.dataSourceVersionId().equals(version.versionId())).orElseThrow(() -> unavailable());
        try {
            var contract = mapper.readTree(requirement.contractJson());
            if (contract.has("databaseType") && (!contract.path("databaseType").isTextual()
                    || !contract.path("databaseType").textValue().equals(version.databaseType())))
                throw new IllegalArgumentException("RELEASE_TARGET_DATA_SOURCE_DATABASE_TYPE_MISMATCH");
            if (contract.has("enforcementMode") && !QuerySecurityScopeContract.fromCanonicalJson(requirement.contractJson())
                    .dataSourceSecurityPolicyDigest().equals(ExchangeDataSourceSecurityPolicyDigest.calculate(version)))
                throw new IllegalArgumentException("RELEASE_TARGET_DATA_SOURCE_POLICY_MISMATCH");
        } catch (JacksonException exception) {
            throw new IllegalArgumentException("RELEASE_TARGET_DATA_SOURCE_CONTRACT_INVALID", exception);
        }
        var sourceOwner = new io.saasforge.metadata.installation.NativeMetadataOwner(
                source.scope() == MetadataScope.APP ? MetadataScope.APP : MetadataScope.TENANT, access.appId(), source.tenantId());
        if (!scope.allows(sourceOwner)) throw unavailable();
        validation.verifyInstallationBinding(access.securityContext(), sourceOwner, target.configRevisionId(), target.versionId(),
                scope.resourceTenantId() == null ? access.operationTenantId() : scope.resourceTenantId());
        String targetRevision = revision.id() + ":" + revision.configurationIdentityDigest();
        String evidence = json.digestValue(Map.of("appId", access.appId().toString(), "versionId", version.versionId().toString(),
                "contentDigest", version.contentDigest(), "sourceId", source.dataSourceId().toString(), "sourceStateVersion", source.stateVersion(),
                "scope", source.scope().name(), "tenantId", source.tenantId() == null ? "" : source.tenantId().toString(), "configRevision", targetRevision));
        return new ResolvedBinding(value, targetRevision, evidence);
    }

    @Override
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding binding) {
        var access = scope.access();
        try {
            var current = resolve(scope, requirement, binding.value());
            return new ValidationReport(current.equals(binding) ? List.of() : List.of(new ValidationIssue(
                    "RELEASE_TARGET_DATA_SOURCE_CHANGED", requirement.logicalKey(), "value")), current.targetEvidenceDigest());
        } catch (IllegalArgumentException | DataSourceConfigurationRevisionException exception) {
            return new ValidationReport(List.of(new ValidationIssue("RELEASE_TARGET_DATA_SOURCE_UNAVAILABLE", requirement.logicalKey(), "value")),
                    json.digestValue("RELEASE_TARGET_DATA_SOURCE_UNAVAILABLE"));
        }
    }

    private static void requirePermission(ReleaseAccess access) {
        if (access.actor().type() != PrincipalType.SYS_USER
                || !access.securityContext().hasPermission(ExchangePermissionCodes.DATA_SOURCE_READ)
                || !access.securityContext().hasPermission(ExchangePermissionCodes.DATA_SOURCE_UPDATE))
            throw new IllegalArgumentException("RELEASE_TARGET_DATA_SOURCE_DENIED");
    }
    private static IllegalArgumentException unavailable() { return new IllegalArgumentException("RELEASE_TARGET_DATA_SOURCE_UNAVAILABLE"); }
}
