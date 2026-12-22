package io.saasforge.dataexchange.application.port;

import java.util.function.Supplier;

public interface ImportTransactionRunner {

    <T> T atomic(Supplier<T> work);

    <T> T batch(Supplier<T> work);
}
