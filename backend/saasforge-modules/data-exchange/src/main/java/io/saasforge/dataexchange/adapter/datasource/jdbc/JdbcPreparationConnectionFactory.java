package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceLease;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort;
import io.saasforge.dataexchange.application.port.PreparationDataSourceConnectionFactory;
import io.saasforge.dataexchange.domain.common.ExchangeVersionStatus;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

/** Direct, unpooled preparation connections for exact sealed or executable bindings authorized by the owned application. */
public final class JdbcPreparationConnectionFactory implements PreparationDataSourceConnectionFactory {
    private final JdbcConnectionPropertiesResolver resolver;
    private final JdbcManagedConnections managed;

    public JdbcPreparationConnectionFactory(JdbcConnectionPropertiesResolver resolver) {
        this(resolver, null);
    }

    public JdbcPreparationConnectionFactory(JdbcConnectionPropertiesResolver resolver, JdbcManagedCredentialPort credentials) {
        this.resolver = Objects.requireNonNull(resolver);
        this.managed = new JdbcManagedConnections(resolver, credentials);
    }

    @Override
    public ExchangeDataSourceLease open(ExchangeDataSource source, ExchangeDataSourceVersion sealed,
                                       DataSourceConfigurationRevision revision) {
        return open(null, source, sealed, revision);
    }

    @Override
    public ExchangeDataSourceLease open(JdbcCredentialExecution execution, ExchangeDataSource source,
            ExchangeDataSourceVersion sealed, DataSourceConfigurationRevision revision) {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("EXCHANGE_PREPARATION_CONNECTION_IN_TRANSACTION");
        if (sealed.status() != ExchangeVersionStatus.SEALED && !sealed.isExecutableWhenPinned())
            throw new IllegalArgumentException("EXCHANGE_PREPARATION_VERSION_NOT_AVAILABLE");
        var context = JdbcConnectionOpener.boundContext(source.appId(), source, sealed, revision);
        try {
            if (resolver.managed(sealed)) {
                var authorized = managed.authorize(execution, sealed, context, revision);
                return new PreparationLease(JdbcConnectionAdmission.guard(authorized.connect(), authorized::admit),
                        authorized.limits().executionLimits());
            }
            try (var resolved = resolver.resolveBound(sealed, context, revision)) {
                return new PreparationLease(JdbcConnectionOpener.open(resolved), resolved.limits().executionLimits());
            }
        } catch (SQLException failure) {
            throw new IllegalStateException("EXCHANGE_PREPARATION_CONNECTION_FAILED");
        }
    }

    private record PreparationLease(Connection connection, io.saasforge.dataexchange.application.port.SqlExecutionLimits executionLimits) implements ExchangeDataSourceLease {
        @Override public void close() {
            try { connection.close(); }
            catch (SQLException failure) { throw new IllegalStateException("EXCHANGE_PREPARATION_CONNECTION_CLOSE_FAILED"); }
        }
    }
}
