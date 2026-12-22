package io.saasforge.app.credential.http;

import io.saasforge.app.credential.security.CurrentCredentialUser;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.httpclient.core.service.HttpEndpointProfileService;
import io.saasforge.httpclient.port.HttpEndpointProfileRepository;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.scheduledtask.port.ScheduledTaskTriggerRecordRepository;
import io.saasforge.security.AppContextResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class ManagedHttpCredentialConfiguration {
    @Bean
    public CurrentCredentialUser currentCredentialUser(RefreshSessionService sessions, IamAuthenticationService iam, AppContextResolver apps) {
        return new CurrentCredentialUser(sessions,iam,apps);
    }
    @Bean
    public ManagedHttpAuthentication managedHttpAuthentication(CredentialAccessService access, OAuthTokenService tokens,
            io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory certificates,
            io.saasforge.credential.port.CredentialUnitOfWork transactions, Clock clock) {
        return new ManagedHttpAuthentication(access, tokens, certificates,
                new io.saasforge.credential.adapter.signing.HttpMessageSignature(clock, () -> java.util.UUID.randomUUID().toString()),
                new io.saasforge.credential.adapter.signing.AwsSigV4(clock), transactions);
    }
    @Bean
    public ManagedHttpProfilePolicy managedHttpProfilePolicy(CredentialRepository credentials,CredentialBindingRepository bindings,
            CurrentCredentialUser users,Clock clock) { return new ManagedHttpProfilePolicy(credentials,bindings,users,clock); }
    @Bean
    public HttpCredentialExecutionAuthority httpCredentialExecutionAuthority(AsyncJobRepository jobs,ScheduledTaskTriggerRecordRepository triggers,
            CurrentCredentialUser users,AppContextResolver apps,IamTenantService tenants,
            io.saasforge.app.credential.oauth.ManagedOAuthExecution oauth,java.util.List<HttpExecutionOwnerPolicy> owners) {
        return new HttpCredentialExecutionAuthority(jobs,triggers,users,apps,tenants,oauth,owners);
    }
    @Bean
    public HttpProfileCredentialConsumer httpProfileCredentialConsumer(HttpEndpointProfileRepository profiles,CurrentCredentialUser users,
            HttpCredentialExecutionAuthority executions) { return new HttpProfileCredentialConsumer(profiles,users,executions); }
    @Bean
    public HttpProfileCredentialService httpProfileCredentialService(HttpEndpointProfileService profiles,HttpEndpointProfileRepository profileRepository,
            CredentialRepository credentials,CredentialBindingRepository bindings,CredentialBindingService bindingService) {
        return new HttpProfileCredentialService(profiles,profileRepository,credentials,bindings,bindingService);
    }
}
