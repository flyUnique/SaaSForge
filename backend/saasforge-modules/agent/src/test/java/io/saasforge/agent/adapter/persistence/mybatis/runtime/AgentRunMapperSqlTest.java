package io.saasforge.agent.adapter.persistence.mybatis.runtime;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentRunMapperSqlTest {

    @Test
    void pagesExcludeExecutionCredentialsAndRequestDetailsFromTheResultSet() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.addMapper(AgentRunMapper.class);
        String sql = configuration.getMappedStatement(AgentRunMapper.class.getName() + ".selectPage")
                .getBoundSql(Map.of("statuses", List.of("SUCCEEDED", "FAILED"), "beforeRunIdExclusive", 100L))
                .getSql().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();

        assertThat(sql).contains("from agent_run r join agent_thread t");
        assertThat(sql.substring(0, sql.indexOf(" from ")))
                .contains("r.thread_id", "r.last_event_sequence", "r.terminal_reason_code", "r.trace_id")
                .doesNotContain("*", "session_id", "idempotency_key", "request_hash", "authentication_method",
                        "principal_id", "role_digest", "permission_digest", "data_scope_digest", "org_context_digest");
    }
}
