package io.saasforge.credential.autoconfigure;

import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.credential.adapter.crypto.KeyringCredentialCipher;
import io.saasforge.credential.core.service.CredentialManagementService;
import io.saasforge.credential.core.service.PinnedCredentialLifecycle;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.core.service.RegisteredCredentialConsumers;
import io.saasforge.credential.core.service.OAuthTokenService;
import io.saasforge.credential.port.oauth.OAuthRepository;
import io.saasforge.credential.port.oauth.OAuthTokenEndpointPort;
import io.saasforge.credential.port.oauth.OAuthTokenResponseCodec;
import io.saasforge.credential.port.oauth.OAuthExecutionContextPort;
import io.saasforge.credential.port.oauth.OAuthOperationJobPort;
import io.saasforge.credential.port.oauth.OAuthAuthorizationOperationPort;
import io.saasforge.credential.adapter.oauth.BoundedOAuthTokenEndpoint;
import io.saasforge.credential.adapter.oauth.JacksonOAuthTokenResponseCodec;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialConsumerAuthorizationPort;
import io.saasforge.credential.port.ScopedCredentialConsumerPort;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialMaterialCodec;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.util.Base64;
import java.util.LinkedHashMap;

@AutoConfiguration(after = CredentialPersistenceAutoConfiguration.class)
@EnableConfigurationProperties(CredentialProperties.class)
@ConditionalOnBean({CredentialRepository.class, CredentialBindingRepository.class, CredentialUnitOfWork.class})
public class CredentialRuntimeAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(RegisteredCredentialConsumers.class)
    public RegisteredCredentialConsumers registeredCredentialConsumers(ObjectProvider<CredentialConsumerAuthorizationPort> providers,
            ObjectProvider<ScopedCredentialConsumerPort> scopedProviders) {
        return new RegisteredCredentialConsumers(providers.orderedStream().toList(), scopedProviders.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean(CredentialBindingService.class)
    public CredentialBindingService credentialBindingService(CredentialRepository repository, CredentialBindingRepository bindings,
            RegisteredCredentialConsumers consumers, CredentialUnitOfWork transactions, ObjectProvider<Clock> clocks,
            ObjectProvider<OAuthTokenService> tokens) {
        var lifecycle = tokens.getIfAvailable();
        if (lifecycle != null) return new CredentialBindingService(repository, bindings, consumers, transactions, MybatisPlusIdGenerator::nextId,
                clocks.getIfAvailable(Clock::systemUTC), lifecycle);
        return new CredentialBindingService(repository, bindings, consumers, transactions, MybatisPlusIdGenerator::nextId,
                clocks.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(CredentialAccessService.class)
    public CredentialAccessService credentialAccessService(CredentialRepository repository, CredentialBindingRepository bindings,
            RegisteredCredentialConsumers consumers, CredentialCipherPort cipher, CredentialMaterialCodec codec,
            CredentialUnitOfWork transactions, ObjectProvider<Clock> clocks) {
        return new CredentialAccessService(repository, bindings, consumers, cipher, codec, transactions, MybatisPlusIdGenerator::nextId,
                clocks.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(CredentialCipherPort.class)
    public CredentialCipherPort credentialCipher(CredentialProperties properties, ObjectProvider<io.saasforge.credential.port.CredentialEnvelopeStore> stores, CredentialUnitOfWork transactions) {
        var keyring = properties.keyring();
        if (keyring.keys().isEmpty()) return KeyringCredentialCipher.unavailable();
        try {
            var decoded = new LinkedHashMap<String, byte[]>();
            keyring.keys().forEach((version, key) -> decoded.put(version, Base64.getDecoder().decode(key)));
            try {
                var raw = new KeyringCredentialCipher(decoded, keyring.activeVersion());
                var store = stores.getIfAvailable();
                return store == null ? raw : new io.saasforge.credential.adapter.maintenance.TrackedCredentialCipher(raw, store, transactions);
            } finally {
                decoded.values().forEach(value -> java.util.Arrays.fill(value, (byte) 0));
            }
        } catch (IllegalArgumentException | NullPointerException ex) {
            throw new IllegalArgumentException("CREDENTIAL_KEYRING_CONFIGURATION_INVALID");
        }
    }

    @Bean
    @ConditionalOnMissingBean(CredentialMaterialCodec.class)
    public CredentialMaterialCodec credentialMaterialCodec(ObjectMapper mapper) {
        return new io.saasforge.credential.adapter.crypto.CredentialMaterialCodec(mapper);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory.class)
    public io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory credentialTlsIdentityFactory(ObjectProvider<Clock> clocks) {
        return new io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory(clocks.getIfAvailable(Clock::systemUTC));
    }
    @Bean
    @ConditionalOnMissingBean(io.saasforge.credential.port.CredentialMaterialValidationPort.class)
    public io.saasforge.credential.port.CredentialMaterialValidationPort credentialMaterialValidation(
            io.saasforge.credential.adapter.crypto.CredentialTlsIdentityFactory certificates) {
        return new io.saasforge.credential.adapter.crypto.TypedCredentialMaterialValidator(certificates);
    }

    @Bean
    @ConditionalOnBean(OAuthRepository.class)
    @ConditionalOnMissingBean(io.saasforge.credential.core.service.OAuthTlsSupport.class)
    public io.saasforge.credential.core.service.OAuthTlsSupport oauthTlsSupport(CredentialRepository records, CredentialBindingRepository bindings,
            OAuthRepository oauth, CredentialCipherPort cipher, CredentialMaterialCodec codec, io.saasforge.credential.port.CredentialTlsIdentityPort identities,
            CredentialUnitOfWork transactions, ObjectProvider<Clock> clocks) {
        return new io.saasforge.credential.core.service.OAuthTlsSupport(records, bindings, oauth, cipher, codec, identities, transactions,
                MybatisPlusIdGenerator::nextId, clocks.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(OAuthTokenEndpointPort.class)
    public OAuthTokenEndpointPort oauthTokenEndpoint(ObjectProvider<Clock> clocks) {
        return new BoundedOAuthTokenEndpoint(clocks.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(OAuthTokenResponseCodec.class)
    public OAuthTokenResponseCodec oauthTokenResponseCodec(ObjectMapper mapper) { return new JacksonOAuthTokenResponseCodec(mapper); }

    @Bean
    @ConditionalOnMissingBean(OAuthExecutionContextPort.class)
    public OAuthExecutionContextPort oauthExecutionContext() {
        return operation -> { throw new io.saasforge.credential.core.service.CredentialException(
                io.saasforge.error.ErrorType.FORBIDDEN, "OAUTH_EXECUTION_SOURCE_UNAVAILABLE"); };
    }

    @Bean
    @ConditionalOnMissingBean(OAuthOperationJobPort.class)
    public OAuthOperationJobPort oauthOperationJobs() {
        return operation -> { throw new io.saasforge.credential.core.service.CredentialException(
                io.saasforge.error.ErrorType.CONFLICT, "OAUTH_JOB_SCHEDULER_UNAVAILABLE"); };
    }

    @Bean
    @ConditionalOnMissingBean(OAuthAuthorizationOperationPort.class)
    public OAuthAuthorizationOperationPort unavailableOAuthAuthorizations() {
        return new io.saasforge.credential.adapter.oauth.UnavailableOAuthAuthorizationOperations();
    }

    @Bean
    @ConditionalOnBean(OAuthRepository.class)
    @ConditionalOnMissingBean(OAuthTokenService.class)
    public OAuthTokenService oauthTokenService(CredentialRepository records, CredentialBindingRepository bindings,
            OAuthRepository oauth, CredentialAccessService access, CredentialCipherPort cipher, CredentialMaterialCodec materialCodec,
            OAuthTokenResponseCodec responses, OAuthTokenEndpointPort endpoint, OAuthExecutionContextPort execution, OAuthOperationJobPort jobs,
            OAuthAuthorizationOperationPort authorizations,
            CredentialUnitOfWork transactions, ObjectProvider<Clock> clocks, io.saasforge.credential.core.service.OAuthTlsSupport tls) {
        return new OAuthTokenService(records, bindings, oauth, access, cipher, materialCodec, responses, endpoint, execution, jobs, authorizations,
                transactions, MybatisPlusIdGenerator::nextId, clocks.getIfAvailable(Clock::systemUTC), tls);
    }

    @Bean
    @ConditionalOnBean(io.saasforge.credential.port.CredentialEnvelopeStore.class)
    @ConditionalOnMissingBean(io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService.class)
    public io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService credentialEnvelopeMaintenance(
            io.saasforge.credential.port.CredentialEnvelopeStore store, CredentialCipherPort cipher, CredentialUnitOfWork transactions, ObjectProvider<Clock> clocks) {
        return new io.saasforge.credential.core.service.CredentialEnvelopeMaintenanceService(store, cipher, transactions, clocks.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean(CredentialManagementService.class)
    public CredentialManagementService credentialManagementService(CredentialRepository repository,
            CredentialBindingRepository bindings, CredentialCipherPort cipher, CredentialMaterialCodec codec,
            CredentialUnitOfWork transactions, ObjectProvider<Clock> clocks, ObjectProvider<OAuthTokenService> tokens,
            RegisteredCredentialConsumers consumers,
            io.saasforge.credential.port.CredentialMaterialValidationPort validation) {
        return new CredentialManagementService(repository, cipher, codec, transactions, MybatisPlusIdGenerator::nextId,
                clocks.getIfAvailable(Clock::systemUTC), new PinnedCredentialLifecycle(bindings, tokens.getIfAvailable(), consumers), validation);
    }
}
