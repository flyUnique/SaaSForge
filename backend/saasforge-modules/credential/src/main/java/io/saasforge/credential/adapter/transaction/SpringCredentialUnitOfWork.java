package io.saasforge.credential.adapter.transaction;

import io.saasforge.credential.port.CredentialUnitOfWork;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.function.Supplier;

public final class SpringCredentialUnitOfWork implements CredentialUnitOfWork {
    private final TransactionTemplate template;
    private final TransactionTemplate nested;

    public SpringCredentialUnitOfWork(PlatformTransactionManager transactionManager) {
        template = new TransactionTemplate(Objects.requireNonNull(transactionManager, "transactionManager"));
        nested = new TransactionTemplate(transactionManager);
        nested.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    @Override
    public <T> T required(Supplier<T> operation) {
        return template.execute(status -> operation.get());
    }

    @Override
    public <T> T nested(Supplier<T> operation) {
        return nested.execute(status -> operation.get());
    }

    @Override public void requireNoTransaction() {
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("CREDENTIAL_NETWORK_TRANSACTION_ACTIVE");
        }
    }
}
