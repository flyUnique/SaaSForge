package io.saasforge.ai.autoconfigure;

import io.saasforge.ai.adapter.persistence.mybatis.JdbcAiNativeIdentityLookup;
import io.saasforge.ai.port.AiNativeIdentityLookup;
import io.saasforge.ai.port.AiNativeModelRepository;
import javax.sql.DataSource;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after=AiNativeAutoConfiguration.class)
@ConditionalOnBean({DataSource.class,AiNativeModelRepository.class})
public class AiNativeIdentityAutoConfiguration {
    @Bean @ConditionalOnMissingBean(AiNativeIdentityLookup.class)
    public AiNativeIdentityLookup aiNativeIdentityLookup(DataSource source,AiNativeModelRepository facts) {return new JdbcAiNativeIdentityLookup(new JdbcTemplate(source),facts);}
}
