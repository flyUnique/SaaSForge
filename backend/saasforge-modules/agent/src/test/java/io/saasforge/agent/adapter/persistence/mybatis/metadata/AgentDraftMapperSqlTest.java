package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentDraftMapperSqlTest {

    @Test
    void exactDraftQueriesRenderValidSelectStatements() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(AgentDraftMapper.class);
        Map<String, Object> parameters = Map.of(
                "appId", 11L,
                "tenantId", 22L,
                "definitionId", 101L
        );

        String select = sql(configuration, "selectExact", parameters);
        String selectForUpdate = sql(configuration, "selectExactForUpdate", parameters);

        assertThat(select)
                .startsWith("select d.id")
                .contains("from agent_draft d")
                .endsWith("limit 1");
        assertThat(selectForUpdate)
                .startsWith("select d.id")
                .contains("from agent_draft d")
                .endsWith("limit 1 for update");
    }

    private static String sql(
            MybatisConfiguration configuration,
            String method,
            Map<String, Object> parameters
    ) {
        return configuration.getMappedStatement(AgentDraftMapper.class.getName() + "." + method)
                .getBoundSql(parameters)
                .getSql()
                .replaceAll("\\s+", " ")
                .trim()
                .toLowerCase(Locale.ROOT);
    }
}
