package io.saasforge.agent.adapter.agentscope.state;

import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeContentEntity;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeContentMapper;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.session.AgentSessionConflictException;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;
import io.agentscope.core.Version;

import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Shared bounded stored persistence for SDK state and workspace, under one lease transaction.
 */
public final class FencedAgentScopeContentStore {
    private final AgentSessionLease lease;
    private final AgentScopeContentMapper mapper;
    private final AgentSessionLeaseRepository leases;
    private final AgentScopeStoreOptions options;
    private final Runnable sourceGuard;
    private Thread batchThread;

    public FencedAgentScopeContentStore(
            AgentSessionLease lease,
            AgentScopeContentMapper mapper,
            AgentSessionLeaseRepository leases,
            AgentScopeStoreOptions options,
            Runnable sourceGuard) {
        this.sourceGuard = Objects.requireNonNull(sourceGuard);
        this.lease = Objects.requireNonNull(lease, "lease");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
        this.leases = Objects.requireNonNull(leases, "leases");
        this.options = Objects.requireNonNull(options, "options");
    }

    public <T> T read(
            String namespace,
            String path,
            java.util.function.Function<AgentScopeContentEntity, T> decoder) {
        return active(() -> decoder.apply(requireFormat(mapper.find(lease, namespace, path))));
    }

    public <T> List<T> list(
            String namespace,
            int limit,
            int offset,
            java.util.function.Function<AgentScopeContentEntity, T> decoder) {
        if (limit < 1 || limit > 1000 || offset < 0)
            throw new IllegalArgumentException("AGENT_SCOPE_PAGE_INVALID");
        return active(
                () ->
                        mapper.list(lease, namespace, limit, offset).stream()
                                .map(FencedAgentScopeContentStore::requireFormat)
                                .map(decoder)
                                .toList());
    }

    public long write(
            String namespace,
            String path,
            long expectedVersion,
            Supplier<AgentStoredPayload> encoder) {
        if (expectedVersion < -1)
            throw new IllegalArgumentException("AGENT_SCOPE_REVISION_INVALID");
        return active(
                () -> {
                    AgentStoredPayload payload = encoder.get();
                    if (payload.payload().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > options.maxEntryBytes())
                        throw new IllegalStateException("AGENT_SCOPE_ENTRY_QUOTA_EXCEEDED");
                    AgentScopeContentEntity old = mapper.find(lease, namespace, path);
                    long oldBytes =
                            old == null || old.deleted || old.payload == null
                                    ? 0
                                    : old.payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
                    if (mapper.bytes(lease) - oldBytes + payload.payload().getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                                    > options.maxSessionBytes()
                            || (old == null && mapper.count(lease) >= options.maxEntries()))
                        throw new IllegalStateException("AGENT_SCOPE_SESSION_QUOTA_EXCEEDED");
                    AgentScopeContentEntity row = new AgentScopeContentEntity();
                    row.id = options.ids().get();
                    row.path = path;
                    row.payload = payload.payload();
                    row.digest = payload.digest();
                    row.sdkVersion = Version.VERSION;
                    row.codecVersion = AgentScopeStateCodec.CODEC_VERSION;
                    row.expiresAt = options.expiresAt();
                    AgentScopeContentEntity saved =
                            mapper.write(lease, namespace, row, expectedVersion);
                    if (saved == null) throw new AgentSessionConflictException();
                    return saved.revision;
                });
    }

    public void delete(String namespace, String path) {
        active(() -> mapper.delete(lease, namespace, path));
    }

    private static AgentScopeContentEntity requireFormat(AgentScopeContentEntity row) {
        if (row != null
                && !row.deleted
                && (!AgentScopeStateCodec.supportsSdkVersion(row.sdkVersion)
                        || row.codecVersion != AgentScopeStateCodec.CODEC_VERSION))
            throw new IllegalStateException("AGENT_SCOPE_STATE_FORMAT_UNSUPPORTED");
        return row;
    }

    /** One explicit synchronous state batch; nested store calls share this already locked lease. */
    public synchronized <T> T batch(Supplier<T> action) {
        if (batchThread != null) throw new IllegalStateException("AGENT_SCOPE_NESTED_BATCH");
        return active(
                () -> {
                    batchThread = Thread.currentThread();
                    try {
                        return action.get();
                    } finally {
                        batchThread = null;
                    }
                });
    }

    private <T> T active(Supplier<T> action) {
        if (batchThread == Thread.currentThread()) return action.get();
        sourceGuard.run();
        return leases.withActiveLease(
                lease,
                () -> {
                    if (!options.expiresAt().isAfter(options.clock().instant())
                            || mapper.expired(lease))
                        throw new IllegalStateException("AGENT_SCOPE_CONTENT_EXPIRED");
                    return action.get();
                });
    }
}
