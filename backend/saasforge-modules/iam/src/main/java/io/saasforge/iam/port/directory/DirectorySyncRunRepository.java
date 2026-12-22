package io.saasforge.iam.port.directory;
import io.saasforge.iam.core.directory.DirectoryResultPage;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectorySyncItem;
import io.saasforge.iam.core.directory.DirectorySyncRun;
import java.util.Optional;
public interface DirectorySyncRunRepository {
    void insert(DirectorySyncRun run);
    boolean update(DirectorySyncRun run, long expectedVersion);
    Optional<DirectorySyncRun> findScoped(Long appId, Long tenantId, Long id);
    Optional<DirectorySyncRun> lockScoped(Long appId, Long tenantId, Long id);
    Optional<DirectorySyncRun> findRequest(Long appId, Long tenantId, DirectorySourceKey key, String requestKey);
    /** Database transaction lock for this GLOBAL source, then returns its active run. */
    Optional<DirectorySyncRun> lockGlobalSource(DirectorySourceKey key);
    DirectoryResultPage<DirectorySyncRun> pageScoped(Long appId, Long tenantId, long offset, int limit);
    void appendItem(DirectorySyncItem item);
    DirectoryResultPage<DirectorySyncItem> pageItemsScoped(Long appId, Long tenantId, Long runId, long offset, int limit);
}
