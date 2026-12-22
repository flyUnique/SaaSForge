package io.saasforge.app.metadatarelease;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.cache.core.CacheMode;
import io.saasforge.cache.core.CachePolicy;
import io.saasforge.cache.core.CachePolicyMutation;
import io.saasforge.cache.core.CacheSceneRegistry;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.model.ArtifactKey;
import io.saasforge.metadatarelease.core.model.ExportRequest;
import io.saasforge.metadatarelease.core.model.InstallationState;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.mock.http.MockHttpOutputMessage;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Full SaaSForgeApplication assemblies, native source/transport, and genuine bearer HTTP application receipts. */
@Testcontainers
class MetadataApplicationHttpJsonPostgresTest {
    @Container static final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container static final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void fullBootHttpReceiptsRetainClosedNativeRevisionsWhenFoundationOwnsTheMapper() throws Exception {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET)) {
            var general = fixture.target.bean(ObjectMapper.class);
            var generalModules = java.util.Set.copyOf(general.registeredModules());
            var converters = fixture.target.bean(RequestMappingHandlerAdapter.class).getMessageConverters().stream()
                    .filter(JacksonJsonHttpMessageConverter.class::isInstance)
                    .map(JacksonJsonHttpMessageConverter.class::cast).toList();
            System.out.println("Native HTTP JSON mapper beans=" + fixture.target.context.getBeansOfType(ObjectMapper.class).keySet()
                    + " generalModules=" + generalModules + " converterModules="
                    + converters.stream().map(converter -> converter.getMapper().registeredModules()).toList());

            var caller = fixture.source.caller(fixture.source.appId, 1L);
            var defaults = fixture.source.bean(CacheSceneRegistry.class).require("metadata-version-content").defaultPolicy();
            var policy = new CachePolicy(CacheMode.LOCAL, Duration.ofSeconds(11), defaults.redisTtl(),
                    Duration.ZERO, 500, 1_000_000, 10_000, false);
            var service = fixture.source.bean(CachePolicyManagementService.class);
            var saved = service.save(caller, new CachePolicyMutation(MetadataScope.APP, "metadata-version-content", policy, 0));
            service.publish(caller, MetadataScope.APP, "metadata-version-content", saved.metadataRevisionId(), saved.metadataRevisionId().toString());
            var promotion = fixture.promote(List.of(new ExportRequest(new ArtifactKey("CACHE_POLICY", "APP", caller.appCode(), null,
                    "metadata-version-content"), saved.metadataRevisionId(), "http-json")), "http-json-native-cache");
            assertThat(fixture.target.prepare(promotion.targetInstallationId())).isEqualTo(InstallationState.READY);
            String installation = "/api/v1/metadata-releases/installations/" + promotion.targetInstallationId();
            var preview = request(fixture, installation + "/application-previews", "POST", "{}").path("data");
            assertThat(preview.path("items").get(0).path("action").asText()).isEqualTo("PUBLISH");
            var command = general.createObjectNode().put("previewId", preview.path("previewId").asText())
                    .put("digest", preview.path("digest").asText()).put("idempotencyKey", "http-json-apply")
                    .put("reason", "HTTP JSON acceptance");
            command.putArray("confirmedReplacements");
            var receipt = request(fixture, installation + "/applications", "POST", command.toString()).path("data");
            assertStateDigest(receipt.path("items").get(0).path("nativeVersion").path("revision"));
            assertStateDigest(receipt.path("items").get(0).path("after").path("rowRevision"));
            assertThat(receipt.path("applicationId").isTextual()).isTrue();
            assertThat(request(fixture, installation + "/applications", "POST", command.toString())
                    .path("data").path("applicationId").asText()).isEqualTo(receipt.path("applicationId").asText());
            var history = request(fixture, installation + "/applications", "GET", null).path("data");
            assertStateDigest(history.path("items").get(0).path("current").path("items").get(0).path("nativeVersion").path("revision"));

            assertThat(converters).isNotEmpty();
            for (var converter : converters) {
                assertThat(converter.getMapper()).isNotSameAs(general);
                var output = new MockHttpOutputMessage();
                converter.write(new WireProbe(new NativeMetadataRevision.Counter(9_007_199_254_740_993L),
                        9_007_199_254_740_993L, Instant.parse("2026-10-08T00:00:00Z")), MediaType.APPLICATION_JSON, output);
                var wire = general.readTree(output.getBodyAsString());
                assertThat(wire.path("revision").size()).isEqualTo(2);
                assertThat(wire.path("revision").path("kind").asText()).isEqualTo("COUNTER");
                assertThat(wire.path("revision").path("value").asText()).isEqualTo("9007199254740993");
                assertThat(wire.path("revision").path("value").isTextual()).isTrue();
                assertThat(wire.path("id").isTextual()).isTrue();
                assertThat(wire.path("id").asText()).isEqualTo("9007199254740993");
                assertThat(wire.path("at").asText()).isEqualTo("2026-10-08 08:00:00");
                assertThat(converter.getMapper().readValue(wire.path("revision").toString(), NativeMetadataRevision.class))
                        .isEqualTo(new NativeMetadataRevision.Counter(9_007_199_254_740_993L));
                assertThatThrownBy(() -> converter.getMapper().readValue("{\"kind\":\"COUNTER\",\"value\":1}", NativeMetadataRevision.class))
                        .isInstanceOf(tools.jackson.core.JacksonException.class);
            }
            assertThat(java.util.Set.copyOf(general.registeredModules())).isEqualTo(generalModules);
            assertThat(general.writeValueAsString(9_007_199_254_740_993L)).isEqualTo("9007199254740993");
        }
    }

    private static void assertStateDigest(JsonNode revision) {
        assertThat(revision.size()).isEqualTo(2);
        assertThat(revision.path("kind").asText()).isEqualTo("STATE_DIGEST");
        assertThat(revision.path("value").isTextual()).isTrue();
        assertThat(revision.path("value").asText()).matches("[a-f0-9]{64}");
    }

    private static JsonNode request(TwoEnvironmentMetadataReleaseFixture fixture, String path, String method, String body) throws Exception {
        var builder = HttpRequest.newBuilder(fixture.target.baseUri().resolve(path))
                .header("Authorization", "Bearer " + fixture.target.bearer(fixture.target.appId, 1L))
                .header("Content-Type", "application/json");
        builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        var response = HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).withFailMessage("Native HTTP %s: %s", path, response.body()).isEqualTo(200);
        var json = fixture.target.bean(ObjectMapper.class).readTree(response.body());
        assertThat(json.path("success").asBoolean()).isTrue();
        return json;
    }

    private record WireProbe(NativeMetadataRevision revision, Long id, Instant at) { }
}
