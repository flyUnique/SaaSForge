package io.saasforge.agent.port.metadata;

import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.agent.port.metadata.AgentDirectoryRepository.Key;
import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.Optional;

public interface AgentDraftDeletionRepository {
    record LockedDraft(Long draftId, long versionNo, boolean frozen) { }
    record DraftDeletionReceipt(Long actionId, String idempotencyKey, MetadataScope metadataScope, Long definitionId,
                                Long draftId, long versionNo, Instant occurredAt) { }
    record Recorded(DraftDeletionReceipt receipt, String hash) { }
    record Deletion(Key key, Recorded recorded, String reason, String traceId) { }

    Optional<Recorded> find(Key key);
    Optional<LockedDraft> lock(Target target);
    boolean referenced(Target target, String code, Long draftId);
    boolean delete(Deletion deletion);
}
