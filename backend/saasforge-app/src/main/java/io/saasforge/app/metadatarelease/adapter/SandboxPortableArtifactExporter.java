package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.ArtifactBindingKeys;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService;
import io.saasforge.sandbox.application.config.SandboxConfigurationInstallationService.Type;
import io.saasforge.sandbox.core.metadata.SandboxTemplateSpec;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Exact native fixed versions; route locations and credential references never enter portable payloads. */
public final class SandboxPortableArtifactExporter {
    private final SandboxConfigurationInstallationService service;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final PortableArtifactJson json;
    public SandboxPortableArtifactExporter(SandboxConfigurationInstallationService service, IamAuthenticationService authentication, PortableArtifactJson json) {
        this.service = Objects.requireNonNull(service); this.owners = new OwnedMetadataSourceOwnerResolver(authentication); this.json = Objects.requireNonNull(json);
    }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        var type = type(request.key()); var owner = owners.resolve(access, request.key());
        return artifact(access, owner, request.key(), request.originDomain(), service.export(access.securityContext(), owner, type,
                request.key().resourceCode(), request.localVersionId()));
    }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        var type = type(reference.key()); var owner = owners.resolve(access, reference.key());
        if (!reference.version().matches("[1-9][0-9]{0,9}")) throw invalid();
        int version; try { version = Integer.parseInt(reference.version()); } catch (NumberFormatException failure) { throw invalid(); }
        var result = artifact(access, owner, reference.key(), reference.originDomain(), service.exportVersion(access.securityContext(), owner, type,
                reference.key().resourceCode(), version));
        if (!result.ref().equals(reference)) throw invalid(); return result;
    }
    private PortableArtifact artifact(ReleaseAccess access, NativeMetadataOwner owner, ArtifactKey key, String origin,
            SandboxConfigurationInstallationService.Source source) {
        var content = SandboxPortableContent.from(source.content()); var payload = SandboxPortableContent.encode(content);
        List<EnvironmentRequirement> requirements = List.of();
        if (source.content() instanceof SandboxConfigurationInstallationService.ProviderRoute route) {
            var templateOwner = new NativeMetadataOwner(io.saasforge.metadata.MetadataScope.valueOf(route.templateScope().name()), route.templateScope().name().equals("GLOBAL") ? null : owner.appId(), null);
            var template = service.exportVersion(access.securityContext(), templateOwner, Type.SANDBOX_TEMPLATE, route.templateCode(), route.templateVersion());
            if (!(template.content() instanceof SandboxConfigurationInstallationService.Template nativeTemplate)) throw invalid();
            var portable = (SandboxPortableContent.Route) content;
            var contract = json.canonicalJson(Map.of("schemaVersion", 1, "routeScope", owner.scope(), "protocolVersion", route.protocolVersion(),
                    "configurationFields", portable.configurationFields().stream().sorted().toList(), "templateSpec", SandboxTemplateSpec.fromJson(nativeTemplate.templateSnapshot())));
            requirements = List.of(new EnvironmentRequirement(portable.configurationLogicalKey(), "SANDBOX_ROUTE", contract, json.digest(contract)));
        }
        var version = Integer.toString(content.version());
        requirements = ArtifactBindingKeys.qualifyRequirements(key, origin, version, requirements);
        var digest = json.artifactDigest(key, origin, version, 1, payload, List.of(), requirements, List.of(), List.of());
        return new PortableArtifact(new ArtifactRef(key, origin, version, digest), 1, payload, List.of(), requirements, List.of(), List.of());
    }
    private static Type type(ArtifactKey key) {
        if (!key.metadataScope().equals("APP") && !key.metadataScope().equals("GLOBAL")) throw invalid();
        try { return Type.valueOf(key.resourceType()); } catch (IllegalArgumentException failure) { throw invalid(); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("SANDBOX_SOURCE_INVALID"); }
}
