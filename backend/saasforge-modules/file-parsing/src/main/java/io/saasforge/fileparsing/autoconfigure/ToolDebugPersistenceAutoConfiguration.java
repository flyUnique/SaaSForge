package io.saasforge.fileparsing.autoconfigure;

import io.saasforge.fileparsing.adapter.persistence.mybatis.tooldebug.JdbcToolDebugRepository;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;

@AutoConfiguration(after=FileParsingPersistenceAutoConfiguration.class)
@ConditionalOnBean(DataSource.class)
public class ToolDebugPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean(ToolDebugRepository.class)
    ToolDebugRepository toolDebugRepository(DataSource source,ObjectMapper json){return new JdbcToolDebugRepository(new JdbcTemplate(source),json);}
}
