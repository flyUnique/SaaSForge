package io.saasforge.externalautomation.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalAuthChallengeMapper;
import io.saasforge.externalautomation.adapter.persistence.mybatis.ExternalSiteAccountMapper;
import io.saasforge.retention.port.RetentionCleanupContributor;

import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ExternalAutomationPersistenceRetentionAutoConfigurationTest {

    @Test
    void registersRetentionContributorWhenModulePersistenceIsEnabled() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ExternalAutomationPersistenceAutoConfiguration.class))
                .withPropertyValues("saasforge.external-automation.enabled=true")
                .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(ExternalSiteAccountMapper.class, () -> mock(ExternalSiteAccountMapper.class))
                .withBean(ExternalAuthChallengeMapper.class, () -> mock(ExternalAuthChallengeMapper.class))
                .run(context -> assertThat(context).hasSingleBean(RetentionCleanupContributor.class));
    }
}
