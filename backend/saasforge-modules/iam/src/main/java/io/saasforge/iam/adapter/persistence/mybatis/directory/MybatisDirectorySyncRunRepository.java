package io.saasforge.iam.adapter.persistence.mybatis.directory;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.iam.core.directory.DirectoryResultPage;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.core.directory.DirectorySyncItem;
import io.saasforge.iam.core.directory.DirectorySyncRun;
import io.saasforge.iam.port.directory.DirectorySyncRunRepository;
import java.util.Optional;
import java.util.Objects;

public final class MybatisDirectorySyncRunRepository implements DirectorySyncRunRepository {
    private final DirectorySyncRunMapper runs;
    private final DirectorySyncItemMapper items;
    private final DirectorySyncRunConverter runConverter = new DirectorySyncRunConverter();
    private final DirectorySyncItemConverter itemConverter = new DirectorySyncItemConverter();
    public MybatisDirectorySyncRunRepository(DirectorySyncRunMapper runs, DirectorySyncItemMapper items) {
        this.runs = Objects.requireNonNull(runs); this.items = Objects.requireNonNull(items);
    }
    public void insert(DirectorySyncRun run) {
        if (run.versionNo() != 0) { throw new IllegalArgumentException("New run version"); }
        runs.insert(runConverter.toEntity(run));
    }
    public boolean update(DirectorySyncRun run, long expected) {
        if (run.versionNo() != expected + 1) { throw new IllegalArgumentException("Run version must advance once"); }
        return runs.updateVersion(runConverter.toEntity(run), expected) == 1;
    }
    public Optional<DirectorySyncRun> findScoped(Long app, Long tenant, Long id) {
        return Optional.ofNullable(runs.selectOne(runScope(app, tenant).eq("id", id))).map(runConverter::toDomain);
    }
    public Optional<DirectorySyncRun> lockScoped(Long app, Long tenant, Long id) {
        requireScope(app, tenant);
        return Optional.ofNullable(runs.lockScoped(app, tenant, id)).map(runConverter::toDomain);
    }
    public Optional<DirectorySyncRun> findRequest(Long app, Long tenant, DirectorySourceKey key, String request) {
        return Optional.ofNullable(runs.selectOne(runScope(app, tenant).eq("source_code", key.sourceCode())
                .eq("enterprise_namespace", key.enterpriseNamespace()).eq("request_key", request))).map(runConverter::toDomain);
    }
    public Optional<DirectorySyncRun> lockGlobalSource(DirectorySourceKey key) {
        long lockKey = Long.parseUnsignedLong(Sha256Digests.framed("iam-directory", key.sourceCode(), key.enterpriseNamespace()).substring(0, 16), 16);
        runs.lockSource(lockKey);
        return Optional.ofNullable(runs.findRunning(key.sourceCode(), key.enterpriseNamespace())).map(runConverter::toDomain);
    }
    public DirectoryResultPage<DirectorySyncRun> pageScoped(Long app, Long tenant, long offset, int limit) {
        pageBounds(offset, limit);
        long total = runs.selectCount(runScope(app, tenant));
        var rows = runs.selectList(runScope(app, tenant).orderByDesc("requested_at", "id").last("LIMIT " + limit + " OFFSET " + offset));
        return new DirectoryResultPage<>(rows.stream().map(runConverter::toDomain).toList(), total);
    }
    public void appendItem(DirectorySyncItem item) { items.insert(itemConverter.toEntity(item)); }
    public DirectoryResultPage<DirectorySyncItem> pageItemsScoped(Long app, Long tenant, Long run, long offset, int limit) {
        requireScope(app, tenant); pageBounds(offset, limit);
        var filter = new QueryWrapper<DirectorySyncItemEntity>().eq("source_app_id", app).eq("tenant_id", tenant).eq("run_id", run);
        long total = items.selectCount(filter);
        var rows = items.selectList(filter.orderByAsc("id").last("LIMIT " + limit + " OFFSET " + offset));
        return new DirectoryResultPage<>(rows.stream().map(itemConverter::toDomain).toList(), total);
    }
    private static QueryWrapper<DirectorySyncRunEntity> runScope(Long app, Long tenant) {
        requireScope(app, tenant); return new QueryWrapper<DirectorySyncRunEntity>().eq("source_app_id", app).eq("tenant_id", tenant);
    }
    private static void requireScope(Long app, Long tenant) {
        if (app == null || app <= 0 || tenant == null || tenant <= 0) { throw new IllegalArgumentException("Explicit directory operation scope required"); }
    }
    private static void pageBounds(long offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 200) { throw new IllegalArgumentException("Directory page bounds"); }
    }
}
