package io.saasforge.sandbox.port;

import io.saasforge.sandbox.core.runtime.SandboxProcess;
import io.saasforge.sandbox.core.scope.SandboxRuntimeScope;

import java.util.List;
import java.util.Optional;

public interface SandboxProcessRepository {

    Optional<SandboxProcess> findById(SandboxRuntimeScope scope, Long id);

    Optional<SandboxProcess> findByIdForUpdate(SandboxRuntimeScope scope, Long id);

    List<SandboxProcess> findBySandboxId(SandboxRuntimeScope scope, Long sandboxId, int limit);

    List<SandboxProcess> findPageBySandboxId(
            SandboxRuntimeScope scope, Long sandboxId, Long beforeId, int limit);

    void insert(SandboxProcess aggregate);

    boolean updateIfVersionMatches(SandboxProcess next, long expectedVersionNo);
}
