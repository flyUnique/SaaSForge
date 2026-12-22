package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.application.datasource.ExchangeDataSourceAccessDeniedException;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.JdbcCredentialExecution;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;

import java.sql.Connection;
import java.sql.SQLException;

final class JdbcManagedConnections {

    private final JdbcConnectionPropertiesResolver resolver;
    private final JdbcManagedCredentialPort credentials;

    JdbcManagedConnections(JdbcConnectionPropertiesResolver resolver, JdbcManagedCredentialPort credentials) {
        this.resolver = resolver;
        this.credentials = credentials;
    }

    Authorized authorize(JdbcCredentialExecution execution, ExchangeDataSourceVersion version,
            SecretContext source, DataSourceConfigurationRevision revision) {
        if (execution == null || credentials == null) throw new ExchangeDataSourceAccessDeniedException();
        var target = resolver.managedTarget(version, source, revision);
        var permit = credentials.authorize(execution, revision, target);
        return new Authorized(permit, version, source, revision);
    }

    final class Authorized {
        private final JdbcManagedCredentialPort.AuthorizedConnection permit;
        private final ExchangeDataSourceVersion version;
        private final SecretContext source;
        private final DataSourceConfigurationRevision revision;

        private Authorized(JdbcManagedCredentialPort.AuthorizedConnection permit, ExchangeDataSourceVersion version,
                SecretContext source, DataSourceConfigurationRevision revision) {
            this.permit = permit;
            this.version = version;
            this.source = source;
            this.revision = revision;
        }

        JdbcManagedCredentialPort.Generation generation() {
            return permit.generation();
        }

        void admit() {
            permit.admit();
        }

        ResolvedResourceLimits limits() {
            return resolver.managedLimits(version, revision);
        }

        Connection connect() throws SQLException {
            return connect(() -> true);
        }

        Connection connect(java.util.function.BooleanSupplier currentBorrower) throws SQLException {
            if (!currentBorrower.getAsBoolean()) throw new SQLException("JDBC borrow ended");
            try {
                return permit.connect((username, password) -> {
                    try (var resolved = resolver.resolveManaged(version, source, revision, username, password)) {
                        if (!currentBorrower.getAsBoolean()) throw new SQLException("JDBC borrow ended");
                        return JdbcConnectionOpener.open(resolved);
                    } catch (SQLException error) {
                        throw new ConnectionFailure(error);
                    }
                });
            } catch (ConnectionFailure failure) {
                throw failure.sql;
            }
        }
    }

    private static final class ConnectionFailure extends RuntimeException {
        private final SQLException sql;

        private ConnectionFailure(SQLException sql) {
            super(null, null, false, false);
            this.sql = sql;
        }
    }
}
