package io.saasforge.authsession.config;

import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshSessionMapper;
import io.saasforge.authsession.adapter.persistence.mybatis.AuthRefreshTokenMapper;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.port.RefreshSessionRepository;
import io.saasforge.retention.port.RetentionCleanupContributor;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AuthSessionAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AuthSessionAutoConfiguration.class))
            .withBean(SqlSessionFactory.class, () -> mock(SqlSessionFactory.class))
            .withBean(AuthRefreshSessionMapper.class, () -> mock(AuthRefreshSessionMapper.class))
            .withBean(AuthRefreshTokenMapper.class, () -> mock(AuthRefreshTokenMapper.class));

    @Test
    void registersRefreshSessionServiceWhenMappersExist() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(AuthRefreshSessionMapper.class);
            assertThat(context).hasSingleBean(AuthRefreshTokenMapper.class);
            assertThat(context).hasSingleBean(RefreshSessionRepository.class);
            assertThat(context).hasSingleBean(RefreshSessionService.class);
            assertThat(context).getBeans(RetentionCleanupContributor.class).hasSize(2);
        });
    }
}
