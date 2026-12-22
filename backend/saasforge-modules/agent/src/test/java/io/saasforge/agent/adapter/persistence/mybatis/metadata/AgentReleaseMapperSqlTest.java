package io.saasforge.agent.adapter.persistence.mybatis.metadata;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentReleaseMapperSqlTest {

    @Test
    void stagedReleaseCleanupQueryUsesSqlComparisonOperators() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(AgentReleaseMapper.class);

        String sql = configuration.getMappedStatement(
                        AgentReleaseMapper.class.getName() + ".selectStagedCandidates"
                )
                .getBoundSql(Map.of(
                        "createdBefore", Instant.parse("2026-09-17T08:00:00Z"),
                        "afterCreatedAt", Instant.EPOCH,
                        "afterReleaseIdExclusive", 0L,
                        "limit", 100
                ))
                .getSql()
                .replaceAll("\\s+", " ")
                .trim()
                .toLowerCase(Locale.ROOT);

        assertThat(sql)
                .contains("r.created_at < ?")
                .contains("r.created_at > ?")
                .contains("r.id > ?")
                .doesNotContain("&lt;")
                .doesNotContain("&gt;");
    }
}
