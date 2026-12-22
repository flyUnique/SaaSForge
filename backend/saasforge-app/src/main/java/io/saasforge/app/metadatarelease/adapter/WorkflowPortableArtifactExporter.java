package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.InstallationOwnerResolver;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.workflow.core.template.WorkflowTemplateInstallationService;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Exact native row selection and explicit business-version lookup are separate source contracts. */
public final class WorkflowPortableArtifactExporter {
    private final WorkflowTemplateInstallationService service;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final PortableArtifactJson json;

    public WorkflowPortableArtifactExporter(WorkflowTemplateInstallationService service,
            IamAuthenticationService authentication, PortableArtifactJson json) {
        this.service = Objects.requireNonNull(service);
        this.owners = new OwnedMetadataSourceOwnerResolver(authentication);
        this.json = Objects.requireNonNull(json);
    }

    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireKey(request.key());
        var source = service.describePublication(access.securityContext(), owners.resolve(access, request.key()),
                request.key().resourceCode(), request.localVersionId());
        return artifact(request.key(), request.originDomain(), source);
    }

    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        requireKey(reference.key());
        if (!reference.version().matches("[1-9][0-9]{0,9}")) throw changed();
        final int version;
        try { version = Integer.parseInt(reference.version()); }
        catch (NumberFormatException invalid) { throw changed(); }
        var source = service.describePublicationVersion(access.securityContext(), owners.resolve(access, reference.key()),
                reference.key().resourceCode(), version);
        var artifact = artifact(reference.key(), reference.originDomain(), source);
        if (!artifact.ref().equals(reference)) throw changed();
        return artifact;
    }

    private PortableArtifact artifact(ArtifactKey key, String origin, WorkflowTemplateInstallationService.Source source) {
        String version = Integer.toString(source.template().version());
        String payload = json.canonicalJson(source.content());
        var requirements = requirements(key);
        var capabilities = List.of(graphCapability());
        String digest = json.artifactDigest(key, origin, version, 1, payload, List.of(), requirements, capabilities, List.of());
        return new PortableArtifact(new ArtifactRef(key, origin, version, digest), 1, payload, List.of(), requirements, capabilities, List.of());
    }

    public static List<EnvironmentRequirement> requirements(ArtifactKey key) {
        requireKey(key);
        return key.metadataScope().equals("TENANT") ? List.of(InstallationOwnerResolver.tenantRequirement(key)) : List.of();
    }

    public static CapabilityRequirement graphCapability() {
        var json = new PortableArtifactJson();
        return new CapabilityRequirement("WORKFLOW_RUNTIME", "GRAPH", "1", json.digestValue(Map.of(
                "schemaVersion", 1, "execution", "GRAPH", "compilation", "TARGET_NATIVE", "candidate", "SEALED")));
    }

    private static void requireKey(ArtifactKey key) {
        if (!key.resourceType().equals("WORKFLOW_TEMPLATE") || !List.of("APP", "TENANT").contains(key.metadataScope())) throw changed();
    }
    private static IllegalArgumentException changed() { return new IllegalArgumentException("WORKFLOW_RELEASE_SOURCE_CHANGED"); }
}
