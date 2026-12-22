package io.saasforge.app.agent.config;

import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.agent.security.SysUserBearerAgentCurrentSecurityContextResolver;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.config.AuthSessionAutoConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.port.IamAppRepository;

import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(
        after = {AuthSessionAutoConfiguration.class, IamPersistenceAutoConfiguration.class},
        before = {
            io.saasforge.agent.autoconfigure.AgentScopeModelAutoConfiguration.class,
            io.saasforge.agent.autoconfigure.AgentScopeToolAutoConfiguration.class,
            io.saasforge.agent.autoconfigure.AgentScopeAutoConfiguration.class
        })
@ConditionalOnBean({
    RefreshSessionService.class,
    IamAppRepository.class,
    IamAuthenticationService.class,
    SqlSessionTemplate.class
})
public class AgentSecurityBridgeConfiguration {

    @Bean
    @ConditionalOnMissingBean(AgentCurrentSecurityContextResolver.class)
    public SysUserBearerAgentCurrentSecurityContextResolver
            sysUserBearerAgentCurrentSecurityContextResolver(
                    RefreshSessionService refreshSessionService,
                    IamAppRepository appRepository,
                    IamAuthenticationService iamAuthenticationService,
                    SqlSessionTemplate sqlSessions) {
        return new SysUserBearerAgentCurrentSecurityContextResolver(
                refreshSessionService, appRepository, iamAuthenticationService, sqlSessions);
    }
}
