package io.saasforge.app.auth.config;
import io.saasforge.app.auth.external.ExternalLoginPolicyResolver;
import io.saasforge.app.auth.external.ExternalLoginPolicySource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import java.util.List;
@Configuration(proxyBeanMethods = false)
public class ExternalSessionConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public ExternalLoginPolicyResolver externalLoginPolicyResolver(List<ExternalLoginPolicySource> sources) {
        return new ExternalLoginPolicyResolver(sources);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.authsession.port.ExternalSessionAuthority.class)
    public io.saasforge.app.auth.adapter.IamExternalSessionAuthority iamExternalSessionAuthority(
            io.saasforge.iam.port.directory.ExternalIdentityRepository identities, io.saasforge.iam.port.IamUserRepository users,
            ExternalLoginPolicyResolver policies, io.saasforge.iam.port.directory.DirectorySourceRegistry sources,
            io.saasforge.iam.port.IamAppClientRepository clients) {
        return new io.saasforge.app.auth.adapter.IamExternalSessionAuthority(identities, users, policies, sources, clients);
    }

    @Bean
    public io.saasforge.app.iam.directory.ExternalIdentitySessionListener externalIdentitySessionListener(
            io.saasforge.authsession.application.RefreshSessionService sessions,
            io.saasforge.iam.port.directory.ExternalIdentityRepository identities, io.saasforge.security.AppContextResolver apps) {
        return new io.saasforge.app.iam.directory.ExternalIdentitySessionListener(sessions, identities, apps);
    }
}
