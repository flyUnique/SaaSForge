package io.saasforge.iam.autoconfigure;

import io.saasforge.iam.adapter.persistence.jdbc.JdbcIamOwnedReferenceRepository;
import io.saasforge.iam.port.IamOwnedReferenceRepository;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@AutoConfiguration(after = {IamPersistenceAutoConfiguration.class, JdbcTemplateAutoConfiguration.class})
@ConditionalOnBean(JdbcTemplate.class)
public class IamOwnedReferenceAutoConfiguration {
    @Bean @ConditionalOnMissingBean(IamOwnedReferenceRepository.class)
    IamOwnedReferenceRepository iamOwnedReferenceRepository(JdbcTemplate jdbc) { return new JdbcIamOwnedReferenceRepository(jdbc); }
}
