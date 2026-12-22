package io.saasforge.fileparsing.application.pipeline;

import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.function.Supplier;

/** Short database transaction boundary; external execution and object-storage IO remain outside. */
public class FileParseStageTransactions {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public <T> T execute(Supplier<T> operation) {
        return operation.get();
    }

    @Transactional
    public <T> T join(Supplier<T> operation) {
        return operation.get();
    }

    @Transactional(propagation = Propagation.REQUIRED, readOnly = true)
    public <T> T readSnapshot(Supplier<T> operation) {
        return operation.get();
    }
}
