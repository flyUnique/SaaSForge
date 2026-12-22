package io.saasforge.ai.port;

import io.saasforge.ai.core.AiUseCase;

import java.util.List;
import java.util.Optional;

public interface AiUseCaseRepository {

    void insert(AiUseCase useCase);

    void update(AiUseCase value);

    Optional<AiUseCase> findEffectiveEnabled(Long appId, Long tenantId, String useCaseCode);

    Optional<AiUseCase> findByScope(Long appId, Long tenantId, String useCaseCode);

    Optional<AiUseCase> findByScopeForUpdate(Long appId, Long tenantId, String useCaseCode);

    List<AiUseCase> listVisible(Long appId, Long tenantId);

    boolean delete(AiUseCase expected);
}
