package io.saasforge.metadatarelease.core;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ArtifactRef;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ArtifactIdentityTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final PortableArtifactJson json = new PortableArtifactJson();

    @Test
    void exportsWorkflowWithoutRestrictingIdentityToReportingTypes() throws Exception {
        ArtifactKey key = mapper.readValue("""
                {"resourceType":"WORKFLOW_TEMPLATE","metadataScope":"APP",
                 "appCode":"app-a","tenantCode":null,"resourceCode":"onboarding"}
                """, ArtifactKey.class);

        assertThat(key.resourceType()).isEqualTo("WORKFLOW_TEMPLATE");
        assertThat(json.canonicalJson(key)).contains("\"tenantCode\":null");
    }

    @Test
    void tenantIdentityChangesExactVersionAndPortableDigest() throws Exception {
        ArtifactKey first = tenantKey("tenant-a");
        ArtifactKey second = tenantKey("tenant-b");
        ArtifactRef firstVersion = new ArtifactRef(first, "source", "9007199254740993", "a".repeat(64));
        ArtifactRef secondVersion = new ArtifactRef(second, "source", "9007199254740993", "a".repeat(64));

        assertThat(firstVersion.versionIdentity()).isNotEqualTo(secondVersion.versionIdentity());
        assertThat(json.digestValue(first)).isNotEqualTo(json.digestValue(second));
    }

    @Test
    void rejectsGlobalResourceWithTenantOrApplicationOwnership() {
        assertThatThrownBy(() -> mapper.readValue("""
                {"resourceType":"CACHE_POLICY","metadataScope":"GLOBAL",
                 "appCode":"app-a","tenantCode":null,"resourceCode":"catalog"}
                """, ArtifactKey.class)).hasRootCauseInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> mapper.readValue("""
                {"resourceType":"CACHE_POLICY","metadataScope":"GLOBAL",
                 "appCode":null,"tenantCode":"tenant-a","resourceCode":"catalog"}
                """, ArtifactKey.class)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsControlCharactersThatCouldCollideInVersionIdentity() {
        assertThatThrownBy(() -> new ArtifactKey("REPORT_VERSION", "APP", "app-a", null, "report\u001fforged"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private ArtifactKey tenantKey(String tenantCode) throws Exception {
        return mapper.readValue("""
                {"resourceType":"AI_PROMPT","metadataScope":"TENANT",
                 "appCode":"app-a","tenantCode":"%s","resourceCode":"summarize"}
                """.formatted(tenantCode), ArtifactKey.class);
    }
}
