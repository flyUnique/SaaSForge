package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ReleaseBundle;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReleaseBundleServiceTest {
    @Test
    void rejectsHistoricalTransportFormatBeforeTryingToInstallAnything() {
        assertThatThrownBy(() -> new ReleaseBundleService(List.of()).verify(access(), bundle(1)))
                .hasMessage("RELEASE_BUNDLE_SCHEMA_UNSUPPORTED");
    }

    @Test
    void refusesValidDigestForATypeWithoutAnInstalledContributor() {
        assertThatThrownBy(() -> new ReleaseBundleService(List.of()).verify(access(), bundle(2)))
                .hasMessage("UNSUPPORTED_DEPENDENCY_TYPE");
    }

    @Test
    void doesNotExportAnotherTenantsPrivateResourceUnderTheCurrentSecurityContext() {
        ArtifactKey key = new ArtifactKey("AI_PROMPT", "TENANT", "app-a", "tenant-b", "prompt");
        PortableArtifact artifact = artifact(key);
        ReleaseBundleService service = new ReleaseBundleService(List.of(new FrozenContributor(artifact)));

        assertThatThrownBy(() -> service.freeze(access(), List.of(new ExportRequest(key, 41L, "source"))))
                .hasMessage("RELEASE_TENANT_SCOPE_MISMATCH");
    }

    @Test
    void refusesAnotherTenantsPrivateDependencyBeforeCallingItsExporter() {
        ArtifactKey dependencyKey = new ArtifactKey("AI_PROMPT", "TENANT", "app-a", "tenant-b", "prompt");
        PortableArtifact dependency = artifact(dependencyKey);
        ArtifactKey rootKey = new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "report");
        String digest = new PortableArtifactJson().artifactDigest(rootKey, "source", "1", 1, "{}",
                List.of(dependency.ref()), List.of(), List.of(), java.util.List.of());
        PortableArtifact root = new PortableArtifact(new ArtifactRef(rootKey, "source", "1", digest),
                1, "{}", List.of(dependency.ref()), List.of(), List.of(), java.util.List.of());
        ReleaseBundleService service = new ReleaseBundleService(List.of(
                new FrozenContributor(root), new FrozenContributor(dependency)));

        assertThatThrownBy(() -> service.freeze(access(), List.of(new ExportRequest(rootKey, 41L, "source"))))
                .hasMessage("RELEASE_TENANT_SCOPE_MISMATCH");
    }

    @Test
    void doesNotAcceptAnUnreachableExtraArtifactHiddenInTheManifest() {
        PortableArtifact root = artifact(new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "report"));
        PortableArtifact extra = artifact(new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "hidden"));
        PortableArtifactJson json = new PortableArtifactJson();
        String originKey = json.digestValue(List.of(root.ref()));
        List<PortableArtifact> artifacts = List.of(root, extra);
        String digest = json.digestValue(Map.of("schemaVersion", 2, "originBundleKey", originKey,
                "roots", List.of(root.ref()), "artifacts", artifacts));
        ReleaseBundle bundle = new ReleaseBundle(2, originKey, List.of(root.ref()), artifacts, digest);

        assertThatThrownBy(() -> new ReleaseBundleService(List.of(new FrozenContributor(root))).verify(access(), bundle))
                .hasMessage("RELEASE_ARTIFACT_UNREACHABLE");
    }

    @Test
    void frozenContentMustUseTheRegisteredPortableSchema() {
        ArtifactKey key = new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "report");
        String digest = new PortableArtifactJson().artifactDigest(key, "source", "1", 99, "{}",
                List.of(), List.of(), List.of(), java.util.List.of());
        PortableArtifact wrongSchema = new PortableArtifact(new ArtifactRef(key, "source", "1", digest),
                99, "{}", List.of(), List.of(), List.of(), java.util.List.of());

        assertThatThrownBy(() -> new ReleaseBundleService(List.of(new FrozenContributor(wrongSchema)))
                .freeze(access(), List.of(new ExportRequest(key, 41L, "source"))))
                .hasMessage("RELEASE_ARTIFACT_SCHEMA_UNSUPPORTED");
    }

    private PortableArtifact artifact(ArtifactKey key) {
        String digest = new PortableArtifactJson().artifactDigest(key, "source", "1", 1, "{}",
                List.of(), List.of(), List.of(), java.util.List.of());
        return new PortableArtifact(new ArtifactRef(key, "source", "1", digest), 1, "{}", List.of(), List.of(), List.of(), java.util.List.of());
    }

    private record FrozenContributor(PortableArtifact artifact) implements MetadataContributor {
        @Override
        public MetadataTypeDescriptor descriptor() {
            return new MetadataTypeDescriptor(resourceType(), resourceType(), Set.of("APP", "TENANT"), 1, "2",
                    MetadataTypeDescriptor.PreparationMode.PORTABLE_MATERIAL,
                    MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
        }
        @Override public String resourceType() { return artifact.ref().key().resourceType(); }
        @Override public PortableArtifact export(ReleaseAccess access, ExportRequest request) { return artifact; }
        @Override public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) { return artifact; }
        @Override public ValidationReport validate(InstallScope scope, MetadataValidationInput input) { throw new UnsupportedOperationException(); }
        @Override public io.saasforge.metadatarelease.core.model.PreparedArtifact prepare(InstallScope scope,io.saasforge.metadatarelease.core.model.InstallInput input) { throw new UnsupportedOperationException(); }
        @Override public ValidationReport verify(InstallScope scope,io.saasforge.metadatarelease.core.model.PreparedArtifact prepared) { throw new UnsupportedOperationException(); }
    }

    private ReleaseBundle bundle(int format) {
        PortableArtifactJson json = new PortableArtifactJson();
        ArtifactKey key = new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "report");
        String digest = json.artifactDigest(key, "source", "1", 1, "{}", List.of(), List.of(), List.of(), java.util.List.of());
        ArtifactRef ref = new ArtifactRef(key, "source", "1", digest);
        List<PortableArtifact> artifacts = List.of(new PortableArtifact(ref, 1, "{}", List.of(), List.of(), List.of(), java.util.List.of()));
        String originKey = json.digestValue(List.of(ref));
        String bundleDigest = json.digestValue(Map.of("schemaVersion", format, "originBundleKey", originKey,
                "roots", List.of(ref), "artifacts", artifacts));
        return new ReleaseBundle(format, originKey, List.of(ref), artifacts, bundleDigest);
    }

    private ReleaseAccess access() {
        SecurityContext context = new SecurityContext(new TenantContext(11L, "tenant-a", "INTERNAL", "A", 1L),
                new AppContext(21L, "app-a", "App A", 1L),
                new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of("platform-admin"), Set.of("metadata-release:export"), List.of(), "trace");
        return new ReleaseAccess(21L, "app-a", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
