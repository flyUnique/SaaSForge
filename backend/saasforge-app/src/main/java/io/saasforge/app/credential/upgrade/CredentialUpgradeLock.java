package io.saasforge.app.credential.upgrade;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** One PostgreSQL session owns the offline lock across credential migration transactions and Flyway calls. */
public final class CredentialUpgradeLock {
    private static final long UPGRADE_LOCK = 7294836517003L;

    private CredentialUpgradeLock() { }

    public interface SharedLease extends AutoCloseable {
        @Override
        void close();
    }

    public static SharedLease shared(DataSource source, Consumer<Connection> verify,
            Supplier<? extends RuntimeException> unavailable) {
        return shared(source, verify, unavailable, () -> { throw unavailable.get(); });
    }

    /** Reports JDBC release failure independently from a failure to acquire or verify dispatch authority. */
    public static SharedLease shared(DataSource source, Consumer<Connection> verify,
            Supplier<? extends RuntimeException> unavailable, Runnable releaseFailed) {
        final Connection connection;
        try {
            connection = source.getConnection();
        } catch (SQLException denied) {
            throw unavailable.get();
        }
        try {
            connection.setAutoCommit(false);
            try (var acquire = connection.prepareStatement("select pg_try_advisory_xact_lock_shared(?)")) {
                acquire.setLong(1, UPGRADE_LOCK);
                try (var acquired = acquire.executeQuery()) {
                    acquired.next();
                    if (!acquired.getBoolean(1)) throw unavailable.get();
                }
            }
            verify.accept(connection);
            return () -> releaseShared(connection, releaseFailed);
        } catch (SQLException failure) {
            releaseShared(connection, releaseFailed);
            throw unavailable.get();
        } catch (RuntimeException failure) {
            releaseShared(connection, releaseFailed);
            throw failure;
        }
    }

    private static void releaseShared(Connection connection, Runnable releaseFailed) {
        try (connection) {
            connection.rollback();
        } catch (SQLException failure) {
            releaseFailed.run();
        }
    }

    static <T> T exclusive(DataSource source, Supplier<T> action, Supplier<? extends RuntimeException> busy,
            Supplier<? extends RuntimeException> unavailable) {
        return exclusiveOnConnection(source, connection -> action.get(), busy, unavailable);
    }

    static <T> T exclusiveOnConnection(DataSource source, Function<Connection, T> action,
            Supplier<? extends RuntimeException> busy, Supplier<? extends RuntimeException> unavailable) {
        try (var connection = source.getConnection(); var acquire = connection.prepareStatement("select pg_try_advisory_lock(?)")) {
            acquire.setLong(1, UPGRADE_LOCK);
            try (var acquired = acquire.executeQuery()) {
                acquired.next();
                if (!acquired.getBoolean(1)) throw busy.get();
            }
            try {
                return action.apply(connection);
            } finally {
                try (var release = connection.prepareStatement("select pg_advisory_unlock(?)")) {
                    release.setLong(1, UPGRADE_LOCK);
                    release.execute();
                }
            }
        } catch (SQLException denied) {
            throw unavailable.get();
        }
    }
}
