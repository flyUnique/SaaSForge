package io.saasforge.ai.autoconfigure;

import io.saasforge.ai.adapter.persistence.mybatis.AiPromptInstallationMapper;
import io.saasforge.ai.adapter.persistence.mybatis.MybatisAiPromptInstallationRepository;
import io.saasforge.ai.port.AiPromptInstallationRepository;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after=AiPersistenceAutoConfiguration.class)
@ConditionalOnBean(AiPromptTemplateRepository.class)
public class AiPromptInstallationPersistenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean(AiPromptInstallationRepository.class)
    AiPromptInstallationRepository aiPromptInstallationRepository(AiPromptInstallationMapper installation){
        return new MybatisAiPromptInstallationRepository(installation);
    }
}
