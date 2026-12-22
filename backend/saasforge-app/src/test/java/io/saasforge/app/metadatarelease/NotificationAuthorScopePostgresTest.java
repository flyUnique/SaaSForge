package io.saasforge.app.metadatarelease;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadatachange.port.MetadataRevisionRepository;
import io.saasforge.notification.application.MessageEventRulePublicationCoordinator;
import io.saasforge.notification.domain.MessageChannel;
import io.saasforge.notification.domain.MessageEventRuleStatus;
import io.saasforge.notification.domain.MessageTemplateStatus;
import io.saasforge.notification.port.NotificationRepository;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** Author scope is a required API contract, while App, operation tenant and actor come from the actual session. */
@Testcontainers
class NotificationAuthorScopePostgresTest {
    @Container final PostgreSQLContainer SOURCE = new PostgreSQLContainer("postgres:16-alpine");
    @Container final PostgreSQLContainer TARGET = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void appTemplatesAreOrdinarilyCreatedPublishedAndReadInTheirExactApp() throws Exception {
        try (var fixture = environments(); var http = HttpClient.newHttpClient()) {
            var source = fixture.source;
            var repository = source.bean(NotificationRepository.class);
            for (long app : List.of(source.appId, source.otherAppId)) {
                long otherApp = app == source.appId ? source.otherAppId : source.appId;
                String code = "ordinary_app_notice";
                var created = send(http, source, app, source.tenantA, "POST", "/api/v1/notifications/templates", template("APP", code));
                assertThat(created.path("tenantId").isNull()).as("ownerScope APP must create actual APP metadata").isTrue();
                assertThat(created.path("appId").asText()).isEqualTo(Long.toString(app));
                Long id = Long.valueOf(created.path("id").asText());
                assertThat(repository.findExactTemplate(app, null, code, id)).isPresent();
                assertThat(repository.findExactTemplate(app, source.tenantA, code, id)).isEmpty();
                assertThat(repository.findExactTemplate(otherApp, null, code, id)).isEmpty();
                var published = send(http, source, app, source.tenantA, "POST", "/api/v1/notifications/templates/" + id + "/publish?ownerScope=APP", Map.of());
                assertThat(published.path("status").asText()).isEqualTo("PUBLISHED");
                assertThat(repository.findExactTemplate(app, null, code, id).orElseThrow().status()).isEqualTo(MessageTemplateStatus.PUBLISHED);
                assertThat(repository.findPublishedTemplate(app, source.tenantB, code, MessageChannel.INBOX).orElseThrow().id()).isEqualTo(id);
                var listed = send(http, source, app, source.tenantB, "GET", "/api/v1/notifications/templates?ownerScope=APP&keyword=" + code, null);
                assertThat(listed.path("items")).anySatisfy(row -> assertThat(row.path("id").asText()).isEqualTo(id.toString()));
                var versions = send(http, source, app, source.tenantB, "GET", "/api/v1/notifications/templates/codes/" + code + "/versions?ownerScope=APP", null);
                assertThat(versions).singleElement().satisfies(row -> assertThat(row.path("id").asText()).isEqualTo(id.toString()));
            }
        }
    }

    @Test
    void appRulesStageRealHistoryAndPublishExactRevisionInTheirExactApp() throws Exception {
        try (var fixture = environments(); var http = HttpClient.newHttpClient()) {
            var source = fixture.source;
            var repository = source.bean(NotificationRepository.class);
            for (long app : List.of(source.appId, source.otherAppId)) {
                String code = "ordinary_app_rule_notice";
                var template = send(http, source, app, source.tenantA, "POST", "/api/v1/notifications/templates", template("APP", code));
                Long templateId = Long.valueOf(template.path("id").asText());
                send(http, source, app, source.tenantA, "POST", "/api/v1/notifications/templates/" + templateId + "/publish?ownerScope=APP", Map.of());
                var created = send(http, source, app, source.tenantA, "POST", "/api/v1/notifications/event-rules", Map.ofEntries(
                        Map.entry("ownerScope", "APP"), Map.entry("ruleCode", "ordinary_app_rule"), Map.entry("ruleName", "Ordinary App rule"),
                        Map.entry("triggerKind", "EVENT"), Map.entry("triggerCode", "native.metadata.changed"), Map.entry("triggerSchemaVersion", 1),
                        Map.entry("templateBindings", List.of(Map.of("channel", "INBOX", "templateCode", code, "required", true))),
                        Map.entry("recipientStrategies", List.of(Map.of("strategyType", "TRIGGER_FIELD_RECIPIENT", "channels", List.of("INBOX"), "required", true,
                                "configPayload", Map.of("recipientType", "SYS_USER", "recipientIdField", "recipientUserId")))),
                        Map.entry("contextEnrichments", List.of()), Map.entry("priority", 321), Map.entry("rateLimitSeconds", 0)));
                assertThat(created.path("tenantId").isNull()).as("ownerScope APP must stage actual APP rule history").isTrue();
                Long ruleId = Long.valueOf(created.path("id").asText());
                Long revisionId = Long.valueOf(created.path("draftRevisionId").asText());
                var staged = repository.findExactEventRule(app, null, ruleId).orElseThrow();
                assertThat(staged.status()).isEqualTo(MessageEventRuleStatus.DRAFT);
                var identity = MessageEventRulePublicationCoordinator.identity(staged);
                var revision = source.bean(MetadataRevisionRepository.class).findApp(app, identity.resourceType(), identity.resourceKey(), revisionId).orElseThrow();
                var published = send(http, source, app, source.tenantA, "POST", "/api/v1/notifications/event-rules/" + ruleId + "/publish?ownerScope=APP",
                        Map.of("metadataRevisionId", revisionId.toString(), "expectedContentRevision", revision.contentRevision()));
                assertThat(published.path("publishedRevisionId").asText()).isEqualTo(revisionId.toString());
                assertThat(published.path("draftRevisionId").isNull()).isTrue();
                assertThat(repository.findExactEventRule(app, null, ruleId).orElseThrow().status()).isEqualTo(MessageEventRuleStatus.ENABLED);
                assertThat(repository.findExactEventRule(app, source.tenantA, ruleId)).isEmpty();
                long otherApp = app == source.appId ? source.otherAppId : source.appId;
                assertThat(repository.findExactEventRule(otherApp, null, ruleId)).isEmpty();
                var listed = send(http, source, app, source.tenantB, "GET", "/api/v1/notifications/event-rules?ownerScope=APP&keyword=ordinary_app_rule", null);
                assertThat(listed.path("items")).anySatisfy(row -> assertThat(row.path("id").asText()).isEqualTo(ruleId.toString()));
                assertThat(repository.findEnabledEventRules(app, source.tenantB, staged.triggerKey())).anySatisfy(row -> assertThat(row.id()).isEqualTo(ruleId));
            }
        }
    }

    private TwoEnvironmentMetadataReleaseFixture environments() {
        return new TwoEnvironmentMetadataReleaseFixture(SOURCE, TARGET,
                List.of(TwoEnvironmentNotificationNativeAcceptanceTest.NotificationNativeConfiguration.class), Map.of());
    }

    private static Map<String, Object> template(String ownerScope, String code) {
        return Map.ofEntries(Map.entry("ownerScope", ownerScope), Map.entry("templateCode", code), Map.entry("templateName", "Ordinary App notice"),
                Map.entry("channels", List.of("INBOX")), Map.entry("messageType", "OPERATIONS"), Map.entry("contentFormat", "PLAIN_TEXT"),
                Map.entry("languageTag", "en"), Map.entry("version", 1), Map.entry("subjectTemplate", "Native {{label}}"), Map.entry("bodyTemplate", "Body {{label}}"),
                Map.entry("variablesSchema", "{\"label\":{\"type\":\"STRING\",\"required\":true}}"), Map.entry("configPayload", "{}"));
    }

    private static JsonNode send(HttpClient http, TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, long tenant,
            String method, String path, Object body) throws Exception {
        var json = environment.bean(ObjectMapper.class);
        var request = HttpRequest.newBuilder(environment.baseUri().resolve(path)).timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + environment.bearer(app, tenant)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(method + " " + path + " " + response.body()).isEqualTo(200);
        var envelope = json.readTree(response.body());
        assertThat(envelope.path("success").asBoolean()).as(response.body()).isTrue();
        return envelope.path("data");
    }
}
