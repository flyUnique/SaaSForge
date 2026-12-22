package io.saasforge.app.credential.esignbao;

import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.credential.core.service.CredentialAccessService;
import io.saasforge.credential.core.service.CredentialBindingService;
import io.saasforge.credential.port.CredentialBindingRepository;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.credential.port.CredentialRepository;
import io.saasforge.credential.port.CredentialUnitOfWork;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoOpenApiTransport;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoPresignedTransfer;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoProperties;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.iam.application.IamTenantService;
import io.saasforge.security.AppContextResolver;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "saasforge.esign", name = "provider", havingValue = "esignbao")
@ConditionalOnProperty(prefix = "saasforge.esign.esignbao", name = "credential-mode", havingValue = "managed")
public class ManagedEsignbaoConfiguration {
    public static final String BATCH = "ESIGNBAO_PROVIDER";
    public static final String STAGE = "20261111050510";

    @Bean
    @Lazy(false)
    JdbcEsignbaoCredentials esignbaoCredentialStore(JdbcTemplate jdbc, CredentialAdoptionReadiness readiness,
            EsignbaoProperties deployment, CredentialCipherPort cipher, CredentialUnitOfWork transactions) {
        readiness.requireReady(BATCH, STAGE, hasText(deployment.appSecret()) || hasText(deployment.callbackSecret()));
        return new JdbcEsignbaoCredentials(jdbc, cipher, transactions);
    }

    @Bean
    EsignbaoExecutionAuthority esignbaoExecutionAuthority(JdbcTemplate jdbc, AsyncJobRepository jobs,
            IamTenantService tenants, AppContextResolver apps, CurrentCredentialUser users, JdbcEsignbaoCredentials store,
            ContractInstallationPreviewRepository previews, ContractInstallationPreviewExecutionAccessPort previewAccess, Clock clock) {
        return new EsignbaoExecutionAuthority(jdbc, jobs, tenants, apps, users, store, previews, previewAccess, clock);
    }

    @Bean
    ManagedEsignbaoCredentials managedEsignbaoCredentials(JdbcEsignbaoCredentials store, EsignbaoExecutionAuthority authority,
            CredentialBindingRepository bindings, ObjectProvider<CredentialAccessService> access,
            CurrentCredentialUser users, IamTenantService tenants, Clock clock) {
        return new ManagedEsignbaoCredentials(store, authority, bindings, access, users, tenants, clock);
    }

    @Bean
    ManagedEsignbaoManagement esignbaoManagement(CurrentCredentialUser users, JdbcEsignbaoCredentials store,
            CredentialBindingRepository bindings, CredentialRepository records, CredentialBindingService bindingService,
            CredentialUnitOfWork transactions, Clock clock) {
        return new ManagedEsignbaoManagement(users, store, bindings, records, bindingService, transactions, clock);
    }

    @Bean
    @ConditionalOnMissingBean(EsignbaoOpenApiTransport.class)
    EsignbaoOpenApiTransport esignbaoManagedOpenApiTransport() { return new EsignbaoOpenApiTransport(); }

    @Bean
    @ConditionalOnMissingBean(EsignbaoPresignedTransfer.class)
    EsignbaoPresignedTransfer esignbaoPresignedTransfer() { return new EsignbaoPresignedTransfer(); }

    @Bean
    ManagedEsignbaoProvider managedEsignbaoProvider(ManagedEsignbaoCredentials credentials, EsignbaoExecutionAuthority authority,
            JdbcEsignbaoCredentials store, EsignbaoOpenApiTransport transport, EsignbaoPresignedTransfer presigned,
            PlatformTransactionManager transactions, Clock clock) {
        return new ManagedEsignbaoProvider(credentials, authority, store, transport, presigned, transactions, clock);
    }

    @Bean
    @ConditionalOnMissingBean(EsignProviderPort.class)
    EsignProviderPort.ExecutionBound managedEsignbaoSigningProvider(ManagedEsignbaoProvider provider) {
        return provider.signing();
    }

    @Bean
    @ConditionalOnMissingBean(EsignDocumentProviderPort.class)
    EsignDocumentProviderPort.ExecutionBound managedEsignbaoDocumentProvider(ManagedEsignbaoProvider provider) {
        return provider.documents();
    }

    private static boolean hasText(String value) { return value != null && !value.isBlank(); }
}
