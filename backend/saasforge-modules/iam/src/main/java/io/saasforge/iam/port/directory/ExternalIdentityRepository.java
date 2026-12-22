package io.saasforge.iam.port.directory;

import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.IamExternalIdentity;

import java.util.Optional;

/** Tenant-scoped IAM identity lookup. Reading an identity never grants App access. */
public interface ExternalIdentityRepository {
    io.saasforge.iam.core.directory.DirectoryResultPage<IamExternalIdentity> pageBySource(
            Long tenantId, DirectorySourceKey key, String keyword, long offset, int limit);
    void insert(IamExternalIdentity identity);
    boolean update(IamExternalIdentity identity, long expectedVersion);
    Optional<IamExternalIdentity> findByKey(Long tenantId, DirectorySourceKey key, String uuid);
    Optional<IamExternalIdentity> findByIdForUpdate(Long tenantId, Long identityId);
    Optional<IamExternalIdentity> findById(Long tenantId, Long identityId);
}
