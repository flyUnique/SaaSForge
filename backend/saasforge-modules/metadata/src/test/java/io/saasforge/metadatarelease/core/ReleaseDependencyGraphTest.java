package io.saasforge.metadatarelease.core;

import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.MetadataValidationInput;
import io.saasforge.metadatarelease.core.model.InstallScope;
import io.saasforge.metadatarelease.core.model.InstalledArtifact;
import io.saasforge.metadatarelease.core.model.PortableArtifact;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.core.model.ValidationReport;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.port.MetadataContributor;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReleaseDependencyGraphTest {

    @Test
    void placesDependenciesBeforeConsumers() {
        ArtifactRef dataset = reference("BI_DATASET_VERSION", "dataset", "a");
        ArtifactRef report = reference("REPORT_VERSION", "report", "b");

        assertThat(new ReleaseDependencyGraph().layers(Map.of(
                report, List.of(dataset),
                dataset, List.of()
        ))).containsExactly(List.of(dataset), List.of(report));
    }

    @Test
    void keepsSameResourceCodeInDifferentAppsIsolated() {
        ArtifactRef appA = reference("REPORT_VERSION", "app-a", "shared", "a");
        ArtifactRef appB = reference("REPORT_VERSION", "app-b", "shared", "b");

        assertThat(new ReleaseDependencyGraph().layers(Map.of(appB, List.of(), appA, List.of())))
                .containsExactly(List.of(appA, appB));
    }

    @Test
    void rejectsMissingDependenciesBeforeSorting() {
        ArtifactRef missing = reference("BI_DATASET_VERSION", "missing", "a");
        ArtifactRef report = reference("REPORT_VERSION", "report", "b");

        assertThatThrownBy(() -> new ReleaseDependencyGraph().layers(Map.of(report, List.of(missing))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("RELEASE_DEPENDENCY_MISSING");
    }

    @Test
    void rejectsCycles() {
        ArtifactRef first = reference("BI_DATASET_VERSION", "first", "a");
        ArtifactRef second = reference("BI_METRIC_VERSION", "second", "b");

        assertThatThrownBy(() -> new ReleaseDependencyGraph().layers(Map.of(
                first, List.of(second),
                second, List.of(first)
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("RELEASE_DEPENDENCY_CYCLE");
    }

    @Test
    void rejectsDifferentDigestsForOnePortableVersionIdentity() {
        ArtifactRef first = reference("REPORT_VERSION", "report", "a");
        ArtifactRef conflicting = reference("REPORT_VERSION", "report", "b");

        assertThatThrownBy(() -> new ReleaseDependencyGraph().layers(Map.of(
                first, List.of(),
                conflicting, List.of()
        ))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("RELEASE_VERSION_DIGEST_CONFLICT");
    }

    @Test
    void rejectsArtifactAndDepthLimits() {
        Map<ArtifactRef, List<ArtifactRef>> tooMany = new LinkedHashMap<>();
        for (int index = 0; index < 1001; index++) {
            ArtifactRef artifact = reference("REPORT_VERSION", "report-" + index, "a");
            tooMany.put(artifact, List.of());
        }
        assertThatThrownBy(() -> new ReleaseDependencyGraph().layers(tooMany))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("RELEASE_ARTIFACT_LIMIT_EXCEEDED");

        Map<ArtifactRef, List<ArtifactRef>> tooDeep = new LinkedHashMap<>();
        ArtifactRef dependency = reference("REPORT_VERSION", "report-0", "a");
        tooDeep.put(dependency, List.of());
        for (int index = 1; index <= 32; index++) {
            ArtifactRef consumer = reference("REPORT_VERSION", "report-" + index, "a");
            tooDeep.put(consumer, List.of(dependency));
            dependency = consumer;
        }
        assertThatThrownBy(() -> new ReleaseDependencyGraph().layers(tooDeep))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("RELEASE_DEPENDENCY_DEPTH_EXCEEDED");
    }

    @Test
    void rejectsTenantScopeWithoutTenantIdentity() {
        assertThatThrownBy(() -> new ArtifactKey("REPORT_VERSION", "TENANT", "app-a", null, "report"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("tenantCode must not be blank");
    }

    @Test
    void freezesTheExactRecursiveClosureWithoutLeakingSourceLocalIds() {
        PortableArtifactJson json = new PortableArtifactJson();
        ArtifactKey datasetKey = new ArtifactKey("BI_DATASET_VERSION", "APP", "app-a", null, "dataset");
        PortableArtifact dataset = artifact(json, datasetKey, "{\"query\":\"sales\"}", List.of());
        ArtifactKey reportKey = new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "report");
        PortableArtifact report = artifact(
                json,
                reportKey,
                "{\"formula\":\"SUM(sales)\"}",
                List.of(dataset.ref())
        );
        ReleaseBundleService service = new ReleaseBundleService(List.of(
                new TestContributor(report, Map.of()),
                new TestContributor(null, Map.of(dataset.ref(), dataset))
        ));

        var bundle = service.freeze(access(), List.of(new ExportRequest(reportKey, 9007199254740993L, "dev")));

        assertThat(bundle.roots()).containsExactly(report.ref());
        assertThat(bundle.artifacts()).containsExactly(dataset, report);
        assertThat(json.canonicalJson(bundle)).doesNotContain("9007199254740993");
    }

    @Test
    void freezesCanonicalPayloadTextForJsonbRoundTrips() {
        PortableArtifactJson json = new PortableArtifactJson();
        ArtifactKey reportKey = new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "report");
        PortableArtifact report = artifact(
                json, reportKey, "{\n  \"b\": 2, \"a\": 1.00\n}", List.of());

        var bundle = new ReleaseBundleService(List.of(new TestContributor(report, Map.of())))
                .freeze(access(), List.of(new ExportRequest(reportKey, 101L, "dev")));

        assertThat(bundle.artifacts().getFirst().payloadJson()).isEqualTo("{\"a\":1,\"b\":2}");
        assertThat(bundle.bundleDigest()).isEqualTo(json.digestValue(Map.of(
                "schemaVersion", bundle.schemaVersion(),
                "originBundleKey", bundle.originBundleKey(),
                "roots", bundle.roots(),
                "artifacts", bundle.artifacts())));
    }

    @Test
    void refusesToFreezeAnAppScopedRootForAnotherApp() {
        ArtifactKey key = new ArtifactKey("REPORT_VERSION", "APP", "app-b", null, "report");

        assertThatThrownBy(() -> new ReleaseBundleService(List.of())
                .freeze(access(), List.of(new ExportRequest(key, 1L, "dev"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("RELEASE_APP_SCOPE_MISMATCH");
    }

    @Test
    void rejectsAClosureAboveTheConfiguredUncompressedLimit() {
        PortableArtifactJson json = new PortableArtifactJson();
        ArtifactKey reportKey = new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "large-report");
        PortableArtifact report = artifact(
                json,
                reportKey,
                "{\"body\":\"" + "x".repeat(512) + "\"}",
                List.of()
        );
        ReleaseBundleService service = new ReleaseBundleService(
                List.of(new TestContributor(report, Map.of())),
                json,
                new ReleaseDependencyGraph(),
                256
        );

        assertThatThrownBy(() -> service.freeze(
                access(),
                List.of(new ExportRequest(reportKey, 101L, "dev"))
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("RELEASE_BUNDLE_SIZE_EXCEEDED");
    }

    private static PortableArtifact artifact(
            PortableArtifactJson json,
            ArtifactKey key,
            String payload,
            List<ArtifactRef> dependencies
    ) {
        String digest = json.artifactDigest(
                key,
                "dev",
                "1",
                1,
                payload,
                dependencies,
                List.of(),
                List.of()
        , java.util.List.of());
        return new PortableArtifact(
                new ArtifactRef(key, "dev", "1", digest),
                1,
                payload,
                dependencies,
                List.of(),
                List.of()
        , java.util.List.of());
    }

    private static ReleaseAccess access() {
        SecurityContext context = new SecurityContext(
                new TenantContext(11L, "tenant-a", "INTERNAL", "Tenant A", 1L),
                new AppContext(21L, "app-a", "App A", 1L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of("platform-admin"),
                Set.of("metadata-release:export"),
                List.of(),
                "trace-release"
        );
        return new ReleaseAccess(
                21L,
                "app-a",
                11L,
                new ReleaseActor(PrincipalType.SYS_USER, 31L, null),
                context
        );
    }

    private static final class TestContributor implements MetadataContributor {
        @Override
        public io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor descriptor() {
            return new io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor(
                    resourceType(), resourceType(), java.util.Set.of("APP"), 1, "2",
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.PreparationMode.NATIVE_CANDIDATE,
                    io.saasforge.metadatarelease.core.model.MetadataTypeDescriptor.RollbackMode.NATIVE_GUARDED);
        }


        private final PortableArtifact root;
        private final Map<ArtifactRef, PortableArtifact> dependencies;

        private TestContributor(PortableArtifact root, Map<ArtifactRef, PortableArtifact> dependencies) {
            this.root = root;
            this.dependencies = dependencies;
        }

        @Override
        public String resourceType() {
            return root == null
                    ? dependencies.keySet().iterator().next().key().resourceType()
                    : root.ref().key().resourceType();
        }

        @Override
        public PortableArtifact export(ReleaseAccess access, ExportRequest request) {
            if (root == null) {
                throw new IllegalArgumentException("root export unsupported");
            }
            return root;
        }

        @Override
        public PortableArtifact exportDependency(ReleaseAccess access, ArtifactRef reference) {
            PortableArtifact artifact = dependencies.get(reference);
            if (artifact == null) {
                throw new IllegalArgumentException("dependency not found");
            }
            return artifact;
        }

        @Override
        public ValidationReport validate(InstallScope scope, MetadataValidationInput input) {
            throw new UnsupportedOperationException();
        }

        @Override public io.saasforge.metadatarelease.core.model.PreparedArtifact prepare(InstallScope scope,
                io.saasforge.metadatarelease.core.model.InstallInput input) { throw new UnsupportedOperationException(); }

        @Override public ValidationReport verify(InstallScope scope,
                io.saasforge.metadatarelease.core.model.PreparedArtifact prepared) { throw new UnsupportedOperationException(); }
    }

    private static ArtifactRef reference(String resourceType, String resourceCode, String digestCharacter) {
        return reference(resourceType, "app-a", resourceCode, digestCharacter);
    }

    private static ArtifactRef reference(
            String resourceType,
            String appCode,
            String resourceCode,
            String digestCharacter
    ) {
        return new ArtifactRef(
                new ArtifactKey(resourceType, "APP", appCode, null, resourceCode),
                "dev",
                "1",
                digestCharacter.repeat(64)
        );
    }
}
