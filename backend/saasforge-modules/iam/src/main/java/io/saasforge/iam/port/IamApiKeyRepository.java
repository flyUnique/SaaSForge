package io.saasforge.iam.port;

import io.saasforge.iam.core.apikey.IamApiKey;

import java.util.List;
import java.util.Optional;

public interface IamApiKeyRepository {

    void save(IamApiKey apiKey);

    /** Records usage only if the bound credential is still active and has the same secret. */
    boolean recordSuccessfulUse(IamApiKey used);

    /** Updates risk observations only; never restores credential settings or permissions. */
    void recordFailedUse(IamApiKey failed);

    /** Expires only the same credential when its current expiry has actually elapsed. */
    void markExpired(IamApiKey expired);

    Optional<IamApiKey> findById(Long appId, Long tenantId, Long apiKeyId);

    /** Locks and reads the current credential within the caller's maintenance transaction. */
    Optional<IamApiKey> findByIdForUpdate(Long appId, Long tenantId, Long apiKeyId);

    List<IamApiKey> findByUser(Long appId, Long tenantId, Long userId);

    Optional<IamApiKey> findByKeyPrefix(String keyPrefix);
}
