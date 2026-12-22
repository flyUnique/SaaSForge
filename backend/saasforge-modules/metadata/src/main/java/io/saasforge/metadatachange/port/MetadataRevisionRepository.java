package io.saasforge.metadatachange.port;

import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadatachange.core.MetadataRevisionPage;
import java.util.Optional;

public interface MetadataRevisionRepository {
    MetadataRevision appendInCurrentTransaction(MetadataRevision revision, long expectedVersion);
    long currentAppVersion(Long appId, String type, String key);
    long currentTenantVersion(Long appId, Long tenantId, String type, String key);
    long currentGlobalVersion(String type, String key);
    Optional<MetadataRevision> findApp(Long appId, String type, String key, Long id);
    Optional<MetadataRevision> findTenant(Long appId, Long tenantId, String type, String key, Long id);
    Optional<MetadataRevision> findGlobal(String type, String key, Long id);
    Optional<MetadataRevision> findAppVersion(Long appId, String type, String key, long version);
    Optional<MetadataRevision> findTenantVersion(Long appId, Long tenantId, String type, String key, long version);
    Optional<MetadataRevision> findGlobalVersion(String type, String key, long version);
    MetadataRevisionPage listApp(Long appId, String type, String key, int offset, int limit);
    MetadataRevisionPage listTenant(Long appId, Long tenantId, String type, String key, int offset, int limit);
    MetadataRevisionPage listGlobal(String type, String key, int offset, int limit);
}
