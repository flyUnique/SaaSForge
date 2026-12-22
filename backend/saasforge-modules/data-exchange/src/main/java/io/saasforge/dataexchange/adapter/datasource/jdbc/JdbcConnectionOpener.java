package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSource;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Objects;
import java.util.Properties;

/** One bounded direct connection mechanism for connection tests and installation preparation. */
final class JdbcConnectionOpener {
    private JdbcConnectionOpener() { }

    static Connection open(ResolvedJdbcConnectionProperties resolved) throws SQLException {
        char[] password = resolved.passwordCopy();
        try {
            var properties = resolved.strategy().driverProperties(resolved.limits());
            properties.setProperty("user", resolved.username());
            properties.setProperty("password", new String(password));
            return resolved.strategy().open(resolved.jdbcUrl(), properties);
        } finally { Arrays.fill(password, '\0'); }
    }

    static SecretContext boundContext(Long appId, ExchangeDataSource source, ExchangeDataSourceVersion version,
                                      DataSourceConfigurationRevision revision) {
        if (!Objects.equals(appId, source.appId()) || !Objects.equals(appId, revision.appId())
                || !source.dataSourceId().equals(version.dataSourceId()) || revision.metadataScope() != source.scope()
                || !Objects.equals(revision.tenantId(), source.tenantId()))
            throw new IllegalArgumentException("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        return new SecretContext(source.dataSourceId(), version.versionId(), source.owner());
    }
}
