package io.saasforge.app.credential.external;

import io.saasforge.app.credential.oauth.ManagedOAuthExecution;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.externalautomation.port.ExternalSiteCredentialPolicyPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "saasforge.external-automation", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(ExternalSiteCredentialPolicies.Properties.class)
public class ManagedExternalCredentialConfiguration {
    @Bean
    public ExternalSiteCredentialPolicyPort externalSiteCredentialPolicies(ExternalSiteCredentialPolicies.Properties properties,
            IamAppRepository catalog, AppContextResolver apps) { return new ExternalSiteCredentialPolicies(properties, catalog, apps); }
    @Bean
    public ExternalCredentialAuthority externalCredentialAuthority(ExternalSiteAccountRepository accounts, CredentialRepository credentials,
            CredentialBindingRepository bindings, AsyncJobRepository jobs, ExternalSiteCredentialPolicyPort policies, CurrentCredentialUser users,
            ExternalAccountOwnershipChecker ownership, AppContextResolver apps, IamTenantService tenants, ManagedOAuthExecution execution,
            OAuthRepository oauth, Clock clock) {
        return new ExternalCredentialAuthority(accounts, credentials, bindings, jobs, policies, users, ownership, apps, tenants, execution, oauth, clock);
    }
    @Bean
    public ManagedExternalAccountCredentials managedExternalAccountCredentials(ExternalCredentialAuthority authority, CredentialRepository credentials,
            CredentialBindingRepository bindings, CredentialBindingService bindingService, CredentialAccessService access, OAuthTokenService tokens,
            CredentialMaterialCodec codec, CredentialUnitOfWork transactions, ObjectMapper json, Clock clock) {
        return new ManagedExternalAccountCredentials(authority, credentials, bindings, bindingService, access, tokens, codec, transactions, json, clock);
    }
}
