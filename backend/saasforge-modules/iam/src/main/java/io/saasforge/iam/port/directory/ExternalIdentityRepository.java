package io.saasforge.iam.port.directory;

import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.IamExternalIdentity;

import java.util.Optional;

/** Explicit GLOBAL IAM lookup. Reading an identity never grants tenant or App access. */
public interface ExternalIdentityRepository {
    io.saasforge.iam.core.directory.DirectoryResultPage<IamExternalIdentity> pageGlobalBySource(
            DirectorySourceKey key, String keyword, long offset, int limit);
    void insert(IamExternalIdentity identity);
    boolean update(IamExternalIdentity identity, long expectedVersion);
    Optional<IamExternalIdentity> findGlobalByKey(DirectorySourceKey key, String uuid);
    Optional<IamExternalIdentity> findGlobalByIdForUpdate(Long identityId);
    Optional<IamExternalIdentity> findGlobalById(Long identityId);
}
