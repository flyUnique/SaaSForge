package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AgentMcpEntityConverterTest {

    private static final MetadataOwner TENANT_SCOPE = MetadataOwner.tenant(22L, 11L);
    private static final Instant NOW = Instant.parse("2026-08-27T15:10:00Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final String DIGEST = "c".repeat(64);

    @Test
    void converterPreservesTemplateDirectoryAndTrustedActorsAcrossTwoAppScopes() {
        var converter = new AgentMcpEntityConverter();
        var empty = OBJECT_MAPPER.createArrayNode();
        for (long appId : List.of(22L, 33L)) {
            var templates = OBJECT_MAPPER.createArrayNode().add(OBJECT_MAPPER.createObjectNode()
                    .put("uriTemplate", "context://app" + appId + "/{topic}").put("name", "Guide"));
            var snapshot = AgentMcpDiscoverySnapshot.succeeded(9001L + appId, MetadataOwner.tenant(appId, 11L), 1001L, 1, empty, empty, empty, templates, PrincipalType.SYS_USER, 501L, NOW, 3L);
            var roundTrip = converter.toDiscoverySnapshot(converter.toDiscoverySnapshotEntity(snapshot));
            assertThat(roundTrip).isEqualTo(snapshot);
            assertThat(roundTrip.resourceTemplatesPayload()).isEqualTo(templates);
            assertThat(roundTrip.resourcesPayload()).isEmpty();
            assertThat(roundTrip.scope().appId()).isEqualTo(appId);
            assertThat(roundTrip.discoveredById()).isEqualTo(501L);
        }
    }

    @Test
    void mcpEntitiesUseAssignedIdsAndCarryExactTenantScopeColumns() throws Exception {
        List<Class<?>> entityTypes = List.of(
                AgentMcpConnectionEntity.class,
                AgentMcpDiscoverySnapshotEntity.class
        );

        for (Class<?> entityType : entityTypes) {
            Field id = entityType.getDeclaredField("id");
            assertThat(id.getAnnotation(TableId.class).type())
                    .as("%s id must use MyBatis-Plus assigned ids", entityType.getSimpleName())
                    .isEqualTo(IdType.ASSIGN_ID);
            assertTableField(entityType, "appId", "app_id");
            assertTableField(entityType, "tenantId", "tenant_id");
        }
    }

    @Test
    void converterRoundTripsMcpConnectionAndDiscoverySnapshotWithoutLosingScopeActorsOrDigest() {
        AgentMcpEntityConverter converter = new AgentMcpEntityConverter();
        AgentMcpConnection connection = new AgentMcpConnection(
                1001L,
                TENANT_SCOPE,
                "github",
                "GitHub",
                "GitHub MCP",
                AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.test/sse",
                OBJECT_MAPPER.createObjectNode().put("allowHosts", "mcp.example.test"),
                AgentMcpConnectionStatus.ACTIVE,
                PrincipalType.SYS_USER,
                501L,
                NOW,
                PrincipalType.SYS_USER,
                502L,
                NOW.plusSeconds(60),
                3L,
                0L
        );
        AgentMcpDiscoverySnapshot snapshot = AgentMcpDiscoverySnapshot.succeeded(9001L, TENANT_SCOPE, 1001L, 2, OBJECT_MAPPER.createArrayNode()
                        .add(OBJECT_MAPPER.createObjectNode().put("name", "issues.list")), OBJECT_MAPPER.createArrayNode()
                        .add(OBJECT_MAPPER.createObjectNode().put("uriTemplate", "repo://{owner}/{repo}")), OBJECT_MAPPER.createArrayNode()
                        .add(OBJECT_MAPPER.createObjectNode().put("name", "triage_issue")), tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode(), PrincipalType.SYS_USER, 501L, NOW.plusSeconds(120), 0L);

        AgentMcpConnection roundTripConnection = converter.toConnection(converter.toConnectionEntity(connection));
        AgentMcpDiscoverySnapshot roundTripSnapshot = converter.toDiscoverySnapshot(
                converter.toDiscoverySnapshotEntity(snapshot)
        );

        assertThat(roundTripConnection).isEqualTo(connection);
        assertThat(roundTripSnapshot).isEqualTo(snapshot);
    }

    private static void assertTableField(Class<?> entityType, String fieldName, String columnName) throws Exception {
        Field field = entityType.getDeclaredField(fieldName);
        TableField tableField = field.getAnnotation(TableField.class);
        assertThat(tableField)
                .as("%s.%s must be a mapped table field", entityType.getSimpleName(), fieldName)
                .isNotNull();
        assertThat(tableField.value())
                .as("%s.%s column", entityType.getSimpleName(), fieldName)
                .isEqualTo(columnName);
    }
}
