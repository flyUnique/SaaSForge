package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentMessageMapperSqlTest {

    @Test
    void summaryPageExcludesBodiesAndDigestsButRetainsAvailabilityAndScopedOrdering() {
        String sql = sql("selectRecentSummaries", Map.of());
        assertThat(sql).contains("safe_summary", "content_retention_expires_at", "content_redacted_at",
                        "tenant_id = ?", "source_app_id = ?", "thread_id = ?", "sequence_no < ?",
                        "order by m.sequence_no desc limit ?")
                .doesNotContain("*", "content_payload", "content_digest");
    }

    @Test
    void sourceAndDetailChecksNeverProjectBodies() {
        var sources = sql("selectInputSources", Map.of("messageIds", List.of(41L, 42L)));
        assertThat(sources).contains("m.content_digest", "m.content_retention_expires_at",
                        "m.tenant_id = ?", "m.source_app_id = ?", "m.thread_id = ?", "m.role = 'user'",
                        "m.created_by_type = ?", "m.created_by_id = ?", "m.content_redacted_at is null", "m.id in")
                .doesNotContain("content_payload", "safe_summary", "*");
        assertThat(sql("selectSummaryById", Map.of()))
                .contains("m.tenant_id = ?", "m.source_app_id = ?", "m.thread_id = ?", "m.id = ?")
                .doesNotContain("content_payload", "content_digest", "*");
    }

    @Test
    void payloadReadKeepsItsIdentityAndRetentionGuardsWhenAssistantAccessIsGranted() {
        for (boolean allowed : List.of(false, true)) {
            var query = sql("selectAvailableContents", Map.of(
                    "messageIds", List.of(41L, 42L), "includeAssistant", allowed));
            assertThat(query).contains("m.tenant_id = ?", "m.source_app_id = ?", "m.thread_id = ?",
                    "m.content_redacted_at is null", "m.content_retention_expires_at > ?", "m.id in")
                    .doesNotContain("*", "41", "42");
            assertThat(query.contains("m.role = 'user'")).isEqualTo(!allowed);
        }
    }

    private static String sql(String method, Map<String, ?> parameters) {
        var configuration = new MybatisConfiguration();
        configuration.addMapper(AgentMessageMapper.class);
        return configuration.getMappedStatement(AgentMessageMapper.class.getName() + "." + method)
                .getBoundSql(parameters).getSql().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }
}
