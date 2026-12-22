package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.app.metadatarelease.adapter.SandboxPortableContent;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingScope;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ResolvedBinding;
import io.saasforge.metadatarelease.core.model.ValidationIssue;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.core.metadata.SandboxTemplateSpec;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Selects an authorized, enabled native target configuration; never accepts route values from the client. */
public final class SandboxRouteBindingResolver implements EnvironmentBindingResolver {
    private final SandboxConfigurationInstallationService service;
    private final SandboxConfigurationRepository repository;
    private final SandboxProviderRegistry providers;
    private final PortableArtifactJson json = new PortableArtifactJson();
    public SandboxRouteBindingResolver(SandboxConfigurationInstallationService service, SandboxConfigurationRepository repository, SandboxProviderRegistry providers) {
        this.service = Objects.requireNonNull(service); this.repository = Objects.requireNonNull(repository); this.providers = Objects.requireNonNull(providers);
    }
    public BindingValue.Kind kind() { return BindingValue.Kind.SANDBOX_ROUTE; }
    public Set<String> requiredPermissions() { return Set.of("sandbox:config:read"); }
    public BindingCandidatePage candidates(BindingScope scope, EnvironmentRequirement requirement, CandidateQuery query) {
        contract(scope, requirement);
        var matches = new ArrayList<BindingCandidate>();
        for (var row : repository.listProviderRoutes(scope.access().appId())) {
            if (!row.enabled() || !row.scope().name().equals(scope.owner().scope().name()) || !row.code().contains(query.search())) continue;
            var owner = new NativeMetadataOwner(io.saasforge.metadata.MetadataScope.valueOf(row.scope().name()), row.appId(), null);
            var value = new BindingValue.CodeReference(kind(), owner, row.code(), Integer.toString(row.version()));
            try { var resolved = resolve(scope, requirement, value); matches.add(new BindingCandidate(value, row.code() + " / " + row.version(), resolved.targetConfigRevision())); }
            catch (IllegalArgumentException unavailable) { /* Incompatible native resources do not become candidates. */ }
        }
        matches.sort(java.util.Comparator.comparing(BindingCandidate::label));
        return BindingCandidatePage.slice(matches, query);
    }
    public ResolvedBinding resolve(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var reference = reference(scope, requirement, value);
        var source = service.exportVersion(scope.access().securityContext(), reference.owner(), SandboxConfigurationInstallationService.Type.SANDBOX_PROVIDER_ROUTE,
                reference.code(), version(reference));
        var route = qualify(scope, requirement, reference, source);
        var template = service.exportVersion(scope.access().securityContext(), new NativeMetadataOwner(io.saasforge.metadata.MetadataScope.valueOf(route.templateScope().name()),
                route.templateScope().name().equals("GLOBAL") ? null : scope.access().appId(), null), SandboxConfigurationInstallationService.Type.SANDBOX_TEMPLATE,
                route.templateCode(), route.templateVersion());
        var provider = providers.require(route.providerCode(), route.protocolVersion());
        var revision = json.digestValue(List.of(source, template, io.saasforge.sandbox.core.metadata.SandboxProviderDefinitionDigest.digest(provider)));
        return new ResolvedBinding(value, revision, json.digestValue(List.of(scope.owner(), revision)));
    }
    public SandboxConfigurationInstallationService.ProviderRoute resolveContent(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        var reference = reference(scope, requirement, value);
        return qualify(scope, requirement, reference, service.exportVersion(scope.access().securityContext(), reference.owner(),
                SandboxConfigurationInstallationService.Type.SANDBOX_PROVIDER_ROUTE, reference.code(), version(reference)));
    }
    public ValidationReport revalidate(BindingScope scope, EnvironmentRequirement requirement, ResolvedBinding selected) {
        try { var actual = resolve(scope, requirement, selected.value()); return actual.equals(selected) ? new ValidationReport(List.of(), actual.targetEvidenceDigest()) : rejected(); }
        catch (RuntimeException unavailable) { return rejected(); }
    }
    private SandboxConfigurationInstallationService.ProviderRoute qualify(BindingScope scope, EnvironmentRequirement requirement,
            BindingValue.CodeReference reference, SandboxConfigurationInstallationService.Source source) {
        var contract = contract(scope, requirement);
        if (!(source.content() instanceof SandboxConfigurationInstallationService.ProviderRoute route) || !route.enabled()
                || !route.protocolVersion().equals(BindingContracts.text(contract, "protocolVersion"))) throw invalid();
        var portable = (SandboxPortableContent.Route) SandboxPortableContent.from(route);
        var requiredFields = contract.get("configurationFields");
        if (requiredFields == null || !requiredFields.isArray() || !json.canonicalJson(requiredFields).equals(json.canonicalJson(portable.configurationFields().stream().sorted().toList()))) throw invalid();
        var templateOwner = new NativeMetadataOwner(io.saasforge.metadata.MetadataScope.valueOf(route.templateScope().name()), route.templateScope().name().equals("GLOBAL") ? null : scope.access().appId(), null);
        if (!scope.allows(templateOwner)) throw invalid();
        var template = service.exportVersion(scope.access().securityContext(), templateOwner, SandboxConfigurationInstallationService.Type.SANDBOX_TEMPLATE, route.templateCode(), route.templateVersion());
        if (!(template.content() instanceof SandboxConfigurationInstallationService.Template target) || !target.enabled()
                || !json.canonicalJson(SandboxTemplateSpec.fromJson(target.templateSnapshot())).equals(json.canonicalJson(contract.get("templateSpec")))) throw invalid();
        var provider = providers.require(route.providerCode(), route.protocolVersion());
        if (!provider.provider().allowedRouteScopes().contains(io.saasforge.metadata.MetadataScope.valueOf(scope.owner().scope().name()))
                || !provider.provider().conformanceDeclaration().bindingPreparation()) throw invalid();
        return route;
    }
    private tools.jackson.databind.JsonNode contract(BindingScope scope, EnvironmentRequirement requirement) {
        if (!requirement.kind().equals(kind().name()) || !json.digest(requirement.contractJson()).equals(requirement.contractDigest())) throw invalid();
        var contract = BindingContracts.read(requirement, Set.of("schemaVersion", "routeScope", "protocolVersion", "configurationFields", "templateSpec"));
        if (!scope.owner().scope().name().equals(BindingContracts.text(contract, "routeScope"))) throw invalid(); return contract;
    }
    private BindingValue.CodeReference reference(BindingScope scope, EnvironmentRequirement requirement, BindingValue value) {
        contract(scope, requirement);
        if (!(value instanceof BindingValue.CodeReference reference) || reference.kind() != kind() || !scope.allows(reference.owner())
                || !reference.owner().scope().equals(scope.owner().scope())) throw invalid(); return reference;
    }
    private static int version(BindingValue.CodeReference reference) {
        if (!reference.version().matches("[1-9][0-9]{0,9}")) throw invalid();
        try { return Integer.parseInt(reference.version()); } catch (NumberFormatException failure) { throw invalid(); }
    }
    private ValidationReport rejected() { return new ValidationReport(List.of(new ValidationIssue("SANDBOX_ROUTE_BINDING_UNAVAILABLE", "Sandbox route", "$.binding")), json.digestValue("UNAVAILABLE")); }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("SANDBOX_ROUTE_BINDING_INVALID"); }
}
