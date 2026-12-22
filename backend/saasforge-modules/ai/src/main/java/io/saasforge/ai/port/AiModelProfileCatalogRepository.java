package io.saasforge.ai.port;

import io.saasforge.ai.core.AiManagedModelProfile;
import io.saasforge.ai.core.AiModelProfileRevision;
import java.util.List;
import java.util.Optional;

/** APP and GLOBAL queries are explicit and independent. APP queries retain disabled rows for shadowing. */
public interface AiModelProfileCatalogRepository {
    Optional<AiManagedModelProfile> find(Long appId, String code);
    List<AiManagedModelProfile> list(Long appId);
    List<AiManagedModelProfile> search(Long appId, String search, long offset, int limit);
    long count(Long appId, String search);
    List<AiModelProfileRevision> revisions(Long appId, String code, long offset, int limit);
    long revisionCount(Long appId, String code);
    void insert(AiManagedModelProfile profile, AiModelProfileRevision revision);
    boolean update(long expectedVersionNo, AiManagedModelProfile profile, AiModelProfileRevision revision);

    Optional<AiManagedModelProfile> findGlobalGatewayModel(String gatewayKey, String code);
    List<AiManagedModelProfile> listGlobalGatewayModels(String gatewayKey);
    List<AiManagedModelProfile> pageGlobalGatewayModels(String gatewayKey, long offset, int limit);
    long countGlobalGatewayModels(String gatewayKey);
    boolean insertGlobalGatewayModelIfAbsent(AiManagedModelProfile model, AiModelProfileRevision revision);
}
