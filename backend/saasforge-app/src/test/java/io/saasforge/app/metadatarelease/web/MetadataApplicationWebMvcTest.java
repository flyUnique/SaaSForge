package io.saasforge.app.metadatarelease.web;

import io.saasforge.app.web.AbstractWebMvcSliceTest;
import io.saasforge.app.metadatarelease.config.MetadataReleaseJsonConfiguration;
import io.saasforge.app.metadatarelease.MetadataApplicationTestData;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.port.MetadataApplicationRoutePort.RootVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.AppliedItem;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ExistingHead;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.HistoryEntry;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ItemPlan;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeDependency;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.NativeVersion;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RevertItemPlan;
import tools.jackson.databind.JsonNode;
import io.saasforge.metadatarelease.core.application.RuntimeImpact;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ApplicationPage;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Operation;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Preview;
import io.saasforge.metadatarelease.core.application.MetadataApplicationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = MetadataApplicationController.class, properties = {
        "saasforge.auth.token-secret=formal-application-test-secret-with-enough-length", "saasforge.auth.token-ttl=30m"})
@Import({MetadataApplicationWebMapper.class, MetadataReleaseJsonConfiguration.class})
class MetadataApplicationWebMvcTest extends AbstractWebMvcSliceTest {
    @MockitoBean private MetadataApplicationService applications;
    private static final long ID = 2104453725610373123L;

    @Test
    void previewAndHistoryUseStringIdsAndBoundedPagination() throws Exception {
        var prepared = io.saasforge.app.metadatarelease.MetadataApplicationTestData.prepared(1,1,ID,"TEST","resource",90000,101,102,Map.of(),Instant.EPOCH);
        var key = new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey("TEST",prepared.material().owner(),"resource");
        var plan = io.saasforge.app.metadatarelease.MetadataApplicationTestData.plan(prepared,
                io.saasforge.app.metadatarelease.MetadataApplicationTestData.head(key,101,null,0,false));
        when(applications.previewApply(any(), eq(ID))).thenReturn(new Preview(2,ID + 1, ID, Operation.APPLY, null,
                "a".repeat(64), Instant.parse("2026-09-28T10:00:00Z"), List.of(plan), List.of(), List.of(new RootVersion(
                        new MetadataIdentity(MetadataScope.APP, 1L, "TEST", "resource"), 3L))));
        mockMvc.perform(post("/api/v1/metadata-releases/installations/" + ID + "/application-previews")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.previewId").value(Long.toString(ID + 1)))
                .andExpect(jsonPath("$.data.installationId").value(Long.toString(ID)))
                .andExpect(jsonPath("$.data.routeVersions[0].versionNo").value("3"))
                .andExpect(jsonPath("$.data.routeVersions[0].identity.scope").value("APP"))
                .andExpect(jsonPath("$.data.routeVersions[0].identity.appId").value("1"))
                .andExpect(jsonPath("$.data.routeVersions[0].identity.resourceKey").value("resource"))
                .andExpect(jsonPath("$.data.items[0].runtimeImpact.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.data.items[0].runtimeImpact.effects").isEmpty());
        when(applications.history(any(), eq(ID), eq(1), eq(20), eq("retry")))
                .thenReturn(new ApplicationPage<>(List.of(), 0, 1, 20));
        mockMvc.perform(get("/api/v1/metadata-releases/installations/" + ID + "/applications?idempotencyKey=retry")
                        .header("Authorization", bearer())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value("0"));
    }

    @Test
    void actualPreviewWebMappingPreservesEveryValueKindAndSentinelsHaveNoValueProperty() throws Exception {
        var applied = protocolItem("impact", new NativeMetadataRevision.Counter(7));
        var impact = RuntimeImpact.known(RuntimeImpact.enabled(null, false),
                new RuntimeImpact.Effect(RuntimeImpact.Field.AGENT_ALIASES, new RuntimeImpact.UnavailableValue(), new RuntimeImpact.UnchangedValue()),
                new RuntimeImpact.Effect(RuntimeImpact.Field.CACHE_MODE, new RuntimeImpact.TextValue("OFF"), new RuntimeImpact.TextValue("LOCAL")),
                new RuntimeImpact.Effect(RuntimeImpact.Field.CACHE_LOCAL_TTL_MILLIS, new RuntimeImpact.MillisecondsValue("0"), new RuntimeImpact.MillisecondsValue("9007199254740993")));
        when(applications.previewApply(any(), eq(ID))).thenReturn(new Preview(2, ID + 1, ID, Operation.APPLY, null,
                "a".repeat(64), Instant.parse("2026-10-08T12:30:00Z"), List.of(applied.plan()), List.of(), List.of(),
                List.of(new io.saasforge.metadatarelease.core.application.MetadataApplicationModels.RuntimeImpactItem(applied.plan().source(), impact))));
        var body = mockMvc.perform(post("/api/v1/metadata-releases/installations/" + ID + "/application-previews")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var effects = objectMapper.readTree(body).path("data").path("items").get(0).path("runtimeImpact").path("effects");
        assertThat(effects.get(0).path("before").toString()).isEqualTo("{\"kind\":\"ABSENT\"}");
        assertThat(effects.get(0).path("proposed").path("kind").asText()).isEqualTo("BOOLEAN");
        assertThat(effects.get(1).path("before").toString()).isEqualTo("{\"kind\":\"UNAVAILABLE\"}");
        assertThat(effects.get(1).path("proposed").toString()).isEqualTo("{\"kind\":\"UNCHANGED\"}");
        assertThat(effects.get(2).path("proposed").path("kind").asText()).isEqualTo("TEXT");
        assertThat(effects.get(3).path("proposed").path("kind").asText()).isEqualTo("MILLISECONDS");
        assertThat(effects.get(3).path("proposed").path("value").isTextual()).isTrue();
        assertThat(effects.get(3).path("proposed").path("value").asText()).isEqualTo("9007199254740993");
    }

    @Test
    void apiKeyAndClientOwnedActorOrAppFieldsAreRejected() throws Exception {
        when(apiKeyApplicationService.authenticateApiKey(any())).thenReturn(apiKeyContext());
        mockMvc.perform(post("/api/v1/metadata-releases/installations/" + ID + "/application-previews")
                        .header("Authorization", "ApiKey receiver-key")).andExpect(status().isForbidden());
        for (String field : List.of("appId", "actorId", "createdBy")) {
            mockMvc.perform(post("/api/v1/metadata-releases/installations/" + ID + "/application-previews")
                            .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"" + field + "\":\"1\"}"))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/api/v1/metadata-releases/installations/" + ID + "/applications")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"previewId\":2104453725610373123}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(applications);
    }

    @Test
    void applicationPreviewUsesClosedExistingCounterAndStateDigestRevisions() throws Exception {
        var first = protocolItem("counter", new NativeMetadataRevision.Counter(9007199254740993L));
        var second = protocolItem("digest", new NativeMetadataRevision.StateDigest("b".repeat(64)));
        when(applications.previewApply(any(), eq(ID))).thenReturn(new Preview(2, ID + 1, ID, Operation.APPLY, null,
                "a".repeat(64), Instant.parse("2026-10-08T12:30:00Z"), List.of(first.plan(), second.plan()), List.of(), List.of()));
        var response = mockMvc.perform(post("/api/v1/metadata-releases/installations/" + ID + "/application-previews")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var data = objectMapper.readTree(response).path("data");
        assertThat(data.path("items").get(0).path("expectedHead").path("kind").asText()).isEqualTo("EXISTING");
        assertRevision(data.path("items").get(0).path("expectedHead").path("rowRevision"), "COUNTER", "9007199254740993");
        assertRevision(data.path("items").get(1).path("expectedHead").path("rowRevision"), "STATE_DIGEST", "b".repeat(64));
    }

    @Test
    void formalReceiptAndHistoryPreserveBothClosedNativeRevisionKinds() throws Exception {
        var counter = protocolItem("counter", new NativeMetadataRevision.Counter(9007199254740993L));
        var digest = protocolItem("digest", new NativeMetadataRevision.StateDigest("b".repeat(64)));
        var receipt = new Receipt(2, ID + 2, ID, Operation.APPLY, null, "a".repeat(64), List.of(counter, digest),
                Instant.parse("2026-10-08T12:25:00Z"), 1001L, "native publication");
        when(applications.apply(any(), eq(ID), any())).thenReturn(receipt);
        var response = mockMvc.perform(post("/api/v1/metadata-releases/installations/" + ID + "/applications")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content(confirm()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertAppliedRevisions(objectMapper.readTree(response).path("data"));
        assertThat(objectMapper.readTree(response).path("data").path("items").get(0).path("plan").path("runtimeImpact").path("status").asText()).isEqualTo("UNAVAILABLE");
        when(applications.history(any(), eq(ID), eq(1), eq(20), eq("wire-receipt")))
                .thenReturn(new ApplicationPage<>(List.of(HistoryEntry.current(receipt)), 1, 1, 20));
        var history = mockMvc.perform(get("/api/v1/metadata-releases/installations/" + ID + "/applications")
                        .param("idempotencyKey", "wire-receipt").header("Authorization", bearer()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertAppliedRevisions(objectMapper.readTree(history).path("data").path("items").get(0).path("current"));
    }

    @Test
    void revertPreviewDependenciesAndReceiptRetainClosedRevisions() throws Exception {
        var counter = protocolItem("counter", new NativeMetadataRevision.Counter(9007199254740993L));
        var digest = protocolItem("digest", new NativeMetadataRevision.StateDigest("b".repeat(64)));
        var dependencies = List.of(new NativeDependency(counter.plan().key(), 101L, 102L,
                counter.nativeVersion().revision(), "a".repeat(64), false), new NativeDependency(digest.plan().key(), 101L, 102L,
                digest.nativeVersion().revision(), "a".repeat(64), false));
        var revert = new RevertItemPlan(counter, counter.after(), counter.before(), dependencies, false, "c".repeat(64), List.of());
        when(applications.previewRevert(any(), eq(ID + 2))).thenReturn(new Preview(2, ID + 3, ID, Operation.REVERT, ID + 2,
                "a".repeat(64), Instant.parse("2026-10-08T12:30:00Z"), List.of(), List.of(revert), List.of()));
        var response = mockMvc.perform(post("/api/v1/metadata-releases/applications/" + (ID + 2) + "/revert-previews")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        var value = objectMapper.readTree(response).path("data").path("reverts").get(0);
        assertRevision(value.path("expectedCurrent").path("rowRevision"), "COUNTER", "9007199254740993");
        assertRevision(value.path("restoreTarget").path("rowRevision"), "COUNTER", "9007199254740993");
        assertRevision(value.path("restoredDependencies").get(0).path("revision"), "COUNTER", "9007199254740993");
        assertRevision(value.path("restoredDependencies").get(1).path("revision"), "STATE_DIGEST", "b".repeat(64));
        when(applications.revert(any(), eq(ID + 2), any())).thenReturn(new Receipt(2, ID + 4, ID, Operation.REVERT, ID + 2,
                "a".repeat(64), List.of(counter, digest), Instant.parse("2026-10-08T12:25:00Z"), 1001L, "native restore"));
        var restored = mockMvc.perform(post("/api/v1/metadata-releases/applications/" + (ID + 2) + "/reverts")
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content(confirm()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertAppliedRevisions(objectMapper.readTree(restored).path("data"));
    }

    private static AppliedItem protocolItem(String code, NativeMetadataRevision revision) {
        var prepared = MetadataApplicationTestData.prepared(1, 1, ID, "WORKFLOW_TEMPLATE", code, 90000, 101, 102, Map.of(), Instant.EPOCH);
        var key = new ResourceKey("WORKFLOW_TEMPLATE", prepared.material().owner(), code);
        var state = "{}";
        var hash = new io.saasforge.metadatarelease.core.json.PortableArtifactJson().digest(state);
        var head = new ExistingHead(key, 101L, revision, state, hash);
        ItemPlan plan = MetadataApplicationTestData.plan(prepared, head);
        var version = new NativeVersion(plan.source(), key, 101L, 102L, revision, plan.semanticDigest(), plan.dependenciesDigest(), null);
        return new AppliedItem(plan, version, head, head);
    }

    private static String confirm() {
        return "{\"previewId\":\"" + (ID + 1) + "\",\"digest\":\"" + "a".repeat(64)
                + "\",\"idempotencyKey\":\"wire-receipt\",\"reason\":\"native publication\",\"confirmedReplacements\":[]}";
    }

    private static void assertAppliedRevisions(JsonNode receipt) {
        assertRevision(receipt.path("items").get(0).path("nativeVersion").path("revision"), "COUNTER", "9007199254740993");
        assertRevision(receipt.path("items").get(1).path("nativeVersion").path("revision"), "STATE_DIGEST", "b".repeat(64));
        for (String field : List.of("before", "after")) {
            assertRevision(receipt.path("items").get(0).path(field).path("rowRevision"), "COUNTER", "9007199254740993");
            assertRevision(receipt.path("items").get(1).path(field).path("rowRevision"), "STATE_DIGEST", "b".repeat(64));
        }
    }

    private static void assertRevision(JsonNode revision, String kind, String value) {
        assertThat(revision.size()).isEqualTo(2);
        assertThat(revision.path("kind").asText()).isEqualTo(kind);
        assertThat(revision.path("value").isTextual()).isTrue();
        assertThat(revision.path("value").asText()).isEqualTo(value);
    }

}
