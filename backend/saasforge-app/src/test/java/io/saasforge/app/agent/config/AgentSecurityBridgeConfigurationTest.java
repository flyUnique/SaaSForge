package io.saasforge.app.agent.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.agent.security.SysUserBearerAgentCurrentSecurityContextResolver;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAppRepository;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class AgentSecurityBridgeConfigurationTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withConfiguration(
                            AutoConfigurations.of(AgentSecurityBridgeConfiguration.class))
                    .withBean(
                            org.mybatis.spring.SqlSessionTemplate.class,
                            () -> mock(org.mybatis.spring.SqlSessionTemplate.class))
                    .withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
                    .withBean(IamAppRepository.class, () -> mock(IamAppRepository.class))
                    .withBean(
                            IamAuthenticationService.class,
                            () -> mock(IamAuthenticationService.class));

    @Test
    void registersAppOwnedCurrentContextResolverWhenAgentIsEnabled() {
        contextRunner

                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentCurrentSecurityContextResolver.class)
                                        .hasSingleBean(
                                                SysUserBearerAgentCurrentSecurityContextResolver
                                                        .class));
    }

    @Test
    void missingIdentitySessionCacheBoundaryDoesNotRegisterResolver() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentSecurityBridgeConfiguration.class))

                .withBean(RefreshSessionService.class, () -> mock(RefreshSessionService.class))
                .withBean(IamAppRepository.class, () -> mock(IamAppRepository.class))
                .withBean(
                        IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .doesNotHaveBean(
                                                AgentCurrentSecurityContextResolver.class));
    }



    @Test
    void backsOffForCustomResolver() {
        AgentCurrentSecurityContextResolver custom =
                snapshot -> {
                    throw new UnsupportedOperationException("custom");
                };

        contextRunner

                .withBean(AgentCurrentSecurityContextResolver.class, () -> custom)
                .run(
                        context ->
                                assertThat(context)
                                        .hasNotFailed()
                                        .hasSingleBean(AgentCurrentSecurityContextResolver.class)
                                        .doesNotHaveBean(
                                                SysUserBearerAgentCurrentSecurityContextResolver
                                                        .class));
    }
}
