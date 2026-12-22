package io.saasforge.im.autoconfigure;

import org.springframework.transaction.support.TransactionOperations;

/** Keeps the IM transaction boundary out of other modules' unqualified TransactionOperations injection. */
public record ImTransactions(TransactionOperations operations) {
    public ImTransactions { java.util.Objects.requireNonNull(operations); }
}
