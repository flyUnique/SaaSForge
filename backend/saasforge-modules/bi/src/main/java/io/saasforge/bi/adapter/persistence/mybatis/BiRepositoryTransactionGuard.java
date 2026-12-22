package io.saasforge.bi.adapter.persistence.mybatis;

import io.saasforge.bi.application.common.BiRepositoryTransactionRequiredException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

public final class BiRepositoryTransactionGuard {

    private final DataSource dataSource;

    public BiRepositoryTransactionGuard(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
    }

    public void requireActive() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new BiRepositoryTransactionRequiredException();
        }
        Connection connection = DataSourceUtils.getConnection(dataSource);
        try {
            if (!DataSourceUtils.isConnectionTransactional(connection, dataSource)
                    || connection.getAutoCommit()) {
                throw new BiRepositoryTransactionRequiredException();
            }
        } catch (SQLException exception) {
            throw new DataAccessResourceFailureException(
                    "Unable to verify BI repository transaction", exception);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
    }
}
