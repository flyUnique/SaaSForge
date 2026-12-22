package io.saasforge.metadatarelease.port;

import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Preview;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.Receipt;
import io.saasforge.metadatarelease.core.application.MetadataApplicationModels.HistoryEntry;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;

import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface MetadataApplicationRepository {
    record StoredPreview(Preview preview, String installationDigest, Map<String, String> contributorContracts,
                         @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ser.std.ToStringSerializer.class) Long requestedBy) {
        public StoredPreview { contributorContracts = Map.copyOf(contributorContracts); }
    }
    record StoredReceipt(Receipt receipt, String idempotencyKey, Long actorId, Long previewId, String reason) { }

    void lockRequest(ReleaseAccess access, String idempotencyKey);
    void lockResource(ReleaseAccess access, io.saasforge.metadatarelease.core.application.MetadataApplicationModels.ResourceKey key);
    void lockInstallation(ReleaseAccess access, Long installationId);
    void insertPreview(ReleaseAccess access, StoredPreview preview);
    Optional<StoredPreview> findPreview(ReleaseAccess access, Long previewId);
    Optional<StoredReceipt> findByKey(ReleaseAccess access, String idempotencyKey);
    Optional<StoredReceipt> findReceipt(ReleaseAccess access, Long applicationId);
    boolean hasLaterApplication(ReleaseAccess access, Long applicationId);
    boolean hasRevert(ReleaseAccess access, Long applicationId);
    void insertReceipt(ReleaseAccess access, StoredReceipt receipt);
    List<HistoryEntry> history(ReleaseAccess access, Long installationId, long offset, int limit, String idempotencyKey);
    long count(ReleaseAccess access, Long installationId, String idempotencyKey);
}
