package io.saasforge.app.credential.storage;

import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.StorageWriteObligation.Execution;
import io.saasforge.sandbox.core.runtime.SandboxInstance;
import io.saasforge.sandbox.core.runtime.SandboxOperation;
import io.saasforge.sandbox.core.runtime.SandboxOperationOrigin;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;
import io.saasforge.sandbox.port.SandboxInlineInputAdmission;
import io.saasforge.sandbox.port.SandboxInlineInputOrigin;
import io.saasforge.sandbox.port.SandboxInlineInputWrite;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

final class SandboxInlineProviderAdmission implements SandboxInlineInputAdmission {
    private final SandboxInlineStorageAuthority inputs;
    private final StorageExecutionAuthority sessions;
    private final TransactionTemplate transactions;

    SandboxInlineProviderAdmission(SandboxInlineStorageAuthority inputs, StorageExecutionAuthority sessions, TransactionTemplate transactions) {
        this.inputs = inputs;
        this.sessions = sessions;
        this.transactions = transactions;
    }

    @Override
    public SandboxOperationOrigin lockRegistration(SandboxInstance instance, SandboxInlineInputWrite input) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || !instance.id().equals(input.artifact().sandboxId())
                || !instance.scope().equals(input.witness().creation().scope())) throw SandboxInlineInputAdmission.denied();
        try {
            var witness = input.witness();
            var execution = Execution.from(witness.viewer());
            var deadline = sessions.lockSandboxInlineViewer(execution, inputs.lockProviderRegistration(input));
            return new SandboxInlineInputOrigin(execution.sessionId(), witness.creationOperationId(), input.artifact().artifactId(),
                    witness.fence(), deadline).forActor(execution.actorType().name(), execution.actorId());
        } catch (CredentialException | IllegalArgumentException invalidAuthority) {
            throw SandboxInlineInputAdmission.denied();
        }
    }

    @Override
    public <T> T withinDispatch(SandboxRuntimeScope scope, SandboxOperation operation, Supplier<T> dispatchAdmission) {
        return transactions.execute(status -> {
            try {
                var origin = operation.origin();
                var witness = SandboxInlineInputOrigin.parse(origin);
                var actorType = FileActorType.valueOf(origin.actorType());
                if (actorType != FileActorType.SYS_USER && actorType != FileActorType.CUSTOMER) throw SandboxInlineInputAdmission.denied();
                var execution = new Execution(scope.tenantId(), scope.sourceAppId(), actorType, origin.actorId(), witness.sessionId(), null);
                sessions.lockSandboxInlineViewer(execution, inputs.lockProviderDispatch(scope, operation, witness));
            } catch (CredentialException | IllegalArgumentException invalidAuthority) {
                throw SandboxInlineInputAdmission.denied();
            }
            return dispatchAdmission.get();
        });
    }
}
