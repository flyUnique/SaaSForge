package io.saasforge.app.credential.web;

import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.OAuthManagementService;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import io.saasforge.security.AuthorizationPort;
import java.time.Clock;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods=false)
public class CredentialConsoleConfiguration {
    @Bean public CredentialSiteReferences credentialSiteReferences(ObjectProvider<ExternalSiteAccountService> accounts,
            AuthorizationPort authorization) {
        return new CredentialSiteReferences(accounts, authorization);
    }
    @Bean public CredentialBindingReferences credentialBindingReferences(List<CredentialBindingReferenceReader> readers) {
        return new CredentialBindingReferences(readers);
    }
    @Bean public OAuthTlsCredentialConsumer oauthTlsCredentialConsumer(CurrentCredentialUser users,OAuthRepository oauth,CredentialRepository records){return new OAuthTlsCredentialConsumer(users,oauth,records);}
    @Bean public OAuthManagementService oauthManagementService(CredentialRepository records,OAuthRepository oauth,
            OAuthTokenService tokens,CredentialUnitOfWork transactions,Clock clock,CredentialBindingRepository bindings) {
        return new OAuthManagementService(records,oauth,tokens,transactions,MybatisPlusIdGenerator::nextId,clock,bindings);
    }
    @Bean public CredentialConsoleService credentialConsoleService(CurrentCredentialUser users,CredentialManagementService records,
            CredentialRepository repository,CredentialBindingService bindingService,CredentialBindingRepository bindings,
            OAuthManagementService management,OAuthRepository oauth) {
        return new CredentialConsoleService(users,records,repository,bindingService,bindings,management,oauth);
    }
}
