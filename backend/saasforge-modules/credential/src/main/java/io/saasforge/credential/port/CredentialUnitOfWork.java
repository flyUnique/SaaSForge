package io.saasforge.credential.port;

import java.util.function.Supplier;

public interface CredentialUnitOfWork {
    <T> T required(Supplier<T> operation);
    /** Rolls back a recoverable sub-operation to its own savepoint when called inside an existing transaction. */
    <T> T nested(Supplier<T> operation);
    void requireNoTransaction();
}
