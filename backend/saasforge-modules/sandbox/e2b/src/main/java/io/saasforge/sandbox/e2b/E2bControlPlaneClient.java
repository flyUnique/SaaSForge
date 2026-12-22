package io.saasforge.sandbox.e2b;

import io.saasforge.sandbox.e2b.E2bControlModels.E2bBoundedSelector;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bControlMetrics;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bControlSession;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bCreateCommand;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bRestoreCommand;
import io.saasforge.sandbox.e2b.E2bControlModels.E2bSnapshot;

import java.time.Instant;
import java.util.List;

public interface E2bControlPlaneClient {

    E2bControlSession create(E2bCreateCommand command);

    E2bControlSession inspect(String sandboxId, Instant deadline);

    E2bControlSession connect(String sandboxId, Instant deadline);

    List<E2bControlSession> list(E2bBoundedSelector selector, Instant deadline);

    E2bControlSession renew(String sandboxId, Instant expiresAt, Instant deadline);

    E2bControlSession pause(String sandboxId, Instant deadline);

    E2bControlSession resume(String sandboxId, Instant deadline);

    void kill(String sandboxId, Instant deadline);

    E2bControlMetrics metrics(String sandboxId, Instant deadline);

    E2bSnapshot createSnapshot(String sandboxId, String name, Instant deadline);

    default List<E2bSnapshot> findSnapshots(String sandboxId, String name, Instant deadline) {
        return List.of();
    }

    E2bControlSession restoreSnapshot(E2bRestoreCommand command);
}
