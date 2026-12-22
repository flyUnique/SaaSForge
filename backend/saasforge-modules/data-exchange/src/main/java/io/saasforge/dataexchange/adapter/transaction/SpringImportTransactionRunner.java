package io.saasforge.dataexchange.adapter.transaction;

import io.saasforge.dataexchange.application.port.ImportTransactionRunner;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.function.Supplier;

public final class SpringImportTransactionRunner implements ImportTransactionRunner {

    private final TransactionTemplate transactions;

    public SpringImportTransactionRunner(TransactionTemplate transactions) {
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
    }

    @Override
    public <T> T atomic(Supplier<T> work) {
        Objects.requireNonNull(work, "work must not be null");
        return transactions.execute(status -> work.get());
    }

    @Override
    public <T> T batch(Supplier<T> work) {
        Objects.requireNonNull(work, "work must not be null");
        return transactions.execute(status -> work.get());
    }
}
