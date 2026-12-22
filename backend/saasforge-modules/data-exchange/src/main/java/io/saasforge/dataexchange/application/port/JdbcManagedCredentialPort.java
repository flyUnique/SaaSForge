package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.SecurityContext;

import java.util.Optional;

public interface JdbcManagedCredentialPort {

    record Target(String databaseType, String host, int port, String database, String tlsIdentity) { }

    record Generation(Long bindingId, long bindingGeneration, long materialVersion, long policyGeneration) { }

    @FunctionalInterface
    interface MaterialUse<T> {
        T use(String username, char[] password);
    }

    interface AuthorizedConnection {
        Generation generation();

        /** Confirms current durable use before each new JDBC operation. */
        void admit();

        /** Reopens the bounded material only when physically connecting. */
        <T> T connect(MaterialUse<T> use);
    }

    Optional<DataSourceConfigurationRevision> findDefault(MetadataOwner owner, ExchangeDataSourceVersion version);

    /** Safe status for an already-authorized source version, without opening credential material. */
    boolean isConfigured(MetadataOwner owner, ExchangeDataSourceVersion version);

    void verify(DataSourceConfigurationRevision revision, Target target);

    /** Locks the exact owner and credential generation in the owning publication transaction. */
    void lock(DataSourceConfigurationRevision revision, Target target, Long consumingTenantId);

    AuthorizedConnection authorize(JdbcCredentialExecution execution, DataSourceConfigurationRevision revision, Target target);

    void bind(SecurityContext context, DataSourceConfigurationRevision revision, Target target, Long credentialId);

    void inherit(SecurityContext context, DataSourceConfigurationRevision revision, Target target,
                 DataSourceConfigurationRevision template, Long consumingTenantId);
}
