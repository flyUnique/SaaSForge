package io.saasforge.app.metadatarelease;

import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/** Real authenticated ordinary HTTP creation, checked against exact persisted owners. */
@Testcontainers
class WorkflowTemplateScopeAuthoringPostgresTest {
    @Container final PostgreSQLContainer source = new PostgreSQLContainer("postgres:16-alpine");
    @Container final PostgreSQLContainer target = new PostgreSQLContainer("postgres:16-alpine");

    @Test
    void explicitAppAndTenantHttpCreationUsesExactOwnerForBothApps() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(source, target,
                List.of(), Map.of("saasforge.ai.enabled", "false"))) {
            var environment = fixture.source;
            String code = "ordinary-scoped-workflow";
            for (long app : List.of(environment.appId, environment.otherAppId)) {
                for (String scope : List.of("APP", "TENANT")) {
                    var payload = draft();
                    payload.put("metadataScope", scope);
                    var response = post(environment, app, environment.tenantA, code, payload);
                    assertThat(response.statusCode()).withFailMessage("Ordinary %s creation: %s", scope, response.body()).isEqualTo(200);
                    var owner = scope.equals("APP") ? null : environment.tenantA;
                    var rows = environment.jdbc.queryForList("""
                            select id,app_id,tenant_id,version,created_by_type,created_by_id,updated_by_type,updated_by_id
                            from workflow_template where app_id=? and flow_code=? and tenant_id is not distinct from ?
                            """, app, code, owner);
                    assertThat(rows).as("Exactly one %s owner draft, no runtime override fallback", scope).hasSize(1);
                    var row = rows.getFirst();
                    assertThat(row.get("tenant_id")).isEqualTo(owner);
                    assertThat(row.get("app_id")).isEqualTo(app);
                    assertThat(row.get("version")).isEqualTo(1);
                    assertThat(row.get("created_by_type")).isEqualTo("SYS_USER");
                    assertThat(row.get("created_by_id")).isEqualTo(1L);
                    assertThat(row.get("updated_by_id")).isEqualTo(1L);
                }
            }
            assertThat(environment.jdbc.queryForObject("select count(*) from workflow_template where flow_code=?", Long.class, code)).isEqualTo(4L);
        }
    }

    @Test
    void missingScopeIsRejectedBeforeAnyAuthorRowExists() {
        try (var fixture = new TwoEnvironmentMetadataReleaseFixture(source, target,
                List.of(), Map.of("saasforge.ai.enabled", "false"))) {
            var environment = fixture.source;
            String code = "missing-scope-workflow";
            var response = post(environment, environment.appId, environment.tenantA, code, draft());
            assertThat(response.statusCode()).withFailMessage("Scope is mandatory: %s", response.body()).isEqualTo(400);
            assertThat(environment.jdbc.queryForObject("select count(*) from workflow_template where app_id=? and flow_code=?",
                    Long.class, environment.appId, code)).isZero();
        }
    }

    private static LinkedHashMap<String, Object> draft() {
        var payload = new LinkedHashMap<String, Object>();
        payload.put("flowName", "Ordinary scoped author");
        payload.put("flowMode", "GRAPH");
        payload.put("nodes", List.of(node("start", "START", 0), node("end", "END", 1)));
        payload.put("graphDefinition", Map.of("edges", List.of(Map.of("edgeKey", "done", "sourceNodeKey", "start",
                "sourcePort", "done", "targetNodeKey", "end", "inputMapping", Map.of())), "limits", Map.of(), "designerPayload", Map.of()));
        return payload;
    }

    private static Map<String, Object> node(String key, String type, int order) {
        var node = new LinkedHashMap<String, Object>();
        node.put("nodeKey", key); node.put("nodeName", key); node.put("nodeType", type); node.put("ownerType", "PLATFORM");
        node.put("viewCode", key); node.put("sortNo", order); node.put("required", true);
        node.put("nextRules", Map.of()); node.put("actionSchema", Map.of()); node.put("config", Map.of()); node.put("extension", Map.of());
        return node;
    }

    private static HttpResponse<String> post(TwoEnvironmentMetadataReleaseFixture.Environment environment, long app, long tenant,
            String code, Map<String, Object> payload) {
        try {
            var request = HttpRequest.newBuilder(environment.baseUri().resolve("/api/v1/workflow/templates/" + code + "/drafts"))
                    .timeout(Duration.ofSeconds(30)).header("Authorization", "Bearer " + environment.bearer(app, tenant))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(
                            environment.bean(ObjectMapper.class).writeValueAsString(payload))).build();
            return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException failure) { throw new AssertionError(failure); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new AssertionError(interrupted); }
    }
}
