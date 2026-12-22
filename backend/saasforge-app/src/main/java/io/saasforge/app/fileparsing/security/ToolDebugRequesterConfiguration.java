package io.saasforge.app.fileparsing.security;

import io.saasforge.app.security.AppContextResolverConfiguration;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRequesterResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {IamPersistenceAutoConfiguration.class, AppContextResolverConfiguration.class},
        beforeName = "io.saasforge.fileparsing.autoconfigure.ToolDebugRuntimeAutoConfiguration")
@ConditionalOnBean({AppContextResolver.class, IamAuthenticationService.class})
public class ToolDebugRequesterConfiguration {
    @Bean
    @ConditionalOnMissingBean(ToolDebugRequesterResolver.class)
    public ToolDebugRequesterResolver toolDebugRequesterResolver(AppContextResolver apps, IamAuthenticationService authentication) {
        return new RequestedByToolDebugContextResolver(apps, authentication);
    }
}
