package io.saasforge.app.metadatarelease.adapter;

import io.saasforge.fileparsing.application.profile.FileParseProfileInstallationService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.CapabilityRequirement;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Profile source names and configurations come from the exact genuine native publication. */
public final class FileParseProfilePortableArtifactExporter {
    private final FileParseProfileInstallationService service;
    private final OwnedMetadataSourceOwnerResolver owners;
    private final PortableArtifactJson json;
    public FileParseProfilePortableArtifactExporter(FileParseProfileInstallationService service,
            IamAuthenticationService authentication, PortableArtifactJson json) {
        this.service = Objects.requireNonNull(service); this.owners = new OwnedMetadataSourceOwnerResolver(authentication); this.json = Objects.requireNonNull(json);
    }
    public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
        requireKey(request.key());
        return artifact(request.key(), request.originDomain(), service.export(access.securityContext(), owners.resolve(access, request.key()), request.key().resourceCode(), request.localVersionId()));
    }
    public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
        requireKey(reference.key());
        if (!reference.version().matches("[1-9][0-9]{0,9}")) throw changed();
        final int version;
        try { version = Integer.parseInt(reference.version()); }
        catch (NumberFormatException invalid) { throw changed(); }
        var source = service.exportVersion(access.securityContext(), owners.resolve(access, reference.key()), reference.key().resourceCode(), version);
        var actual = artifact(reference.key(), reference.originDomain(), source);
        if (!actual.ref().equals(reference)) throw changed();
        return actual;
    }
    private PortableArtifact artifact(ArtifactKey key, String origin, FileParseProfileInstallationService.Source source) {
        String version = Integer.toString(source.publication().stored().version().versionNo());
        String payload = json.canonicalJson(source.content()); var capabilities = List.of(profileCapability());
        String digest = json.artifactDigest(key, origin, version, 1, payload, List.of(), List.of(), capabilities, List.of());
        return new PortableArtifact(new ArtifactRef(key, origin, version, digest), 1, payload, List.of(), List.of(), capabilities, List.of());
    }
    public static CapabilityRequirement profileCapability() {
        return new CapabilityRequirement("FILE_PARSE_RUNTIME", "PROFILE", "1", new PortableArtifactJson().digestValue(Map.of(
                "schemaVersion", 1, "validation", "PURE_DEFINITION", "routes", "ALL_DECLARED_TARGETS", "publication", "NATIVE_APP")));
    }
    private static void requireKey(ArtifactKey key) { if (!key.resourceType().equals("FILE_PARSE_PROFILE") || !key.metadataScope().equals("APP")) throw changed(); }
    private static IllegalArgumentException changed() { return new IllegalArgumentException("FILE_PARSE_PROFILE_RELEASE_SOURCE_CHANGED"); }
}
