package io.saasforge.agent.adapter.agentscope.workspace;

import io.saasforge.agent.adapter.agentscope.state.AgentScopeStateCodec;
import io.saasforge.agent.adapter.agentscope.state.AgentScopeStoreOptions;
import io.saasforge.agent.adapter.agentscope.state.FencedAgentScopeContentStore;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeContentEntity;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeWorkspaceMapper;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import io.agentscope.harness.agent.filesystem.remote.store.BaseStore;
import io.agentscope.harness.agent.filesystem.remote.store.StoreItem;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** One virtual workspace per execution session; never resolves any host filesystem path. */
public final class ScopedWorkspaceStore implements BaseStore {
    private final AgentSessionLease lease;
    private final AgentScopeStateCodec codec;
    private final FencedAgentScopeContentStore content;

    public ScopedWorkspaceStore(
            AgentSessionLease lease,
            AgentScopeWorkspaceMapper mapper,
            AgentScopeStateCodec codec,
            AgentSessionLeaseRepository leases,
            AgentScopeStoreOptions options) {
        this(lease, mapper, codec, leases, options, () -> {});
    }

    public ScopedWorkspaceStore(
            AgentSessionLease lease,
            AgentScopeWorkspaceMapper mapper,
            AgentScopeStateCodec codec,
            AgentSessionLeaseRepository leases,
            AgentScopeStoreOptions options,
            Runnable sourceGuard) {
        this.lease = Objects.requireNonNull(lease, "lease");
        this.codec = Objects.requireNonNull(codec, "codec");
        content = new FencedAgentScopeContentStore(lease, mapper, leases, options, sourceGuard);
    }

    @Override
    public StoreItem get(List<String> namespace, String key) {
        requireNamespace(namespace);
        if ("/workspace".equals(key)) return content.read("workspace", "", ignored -> null);
        String path = requirePath(key);
        return content.read("workspace", path, this::decode);
    }

    @Override
    public void put(List<String> namespace, String key, Map<String, Object> value) {
        putIfVersion(namespace, key, value, -1);
    }

    @Override
    public boolean putIfVersion(
            List<String> namespace, String key, Map<String, Object> value, long expectedVersion) {
        requireNamespace(namespace);
        String path = requirePath(key);
        Objects.requireNonNull(value, "value");
        content.write(
                "workspace",
                path,
                expectedVersion,
                () ->
                        codec.encodeWorkspace(
                                lease.key(), lease.sessionId(), "workspace", path, value));
        return true;
    }

    @Override
    public List<StoreItem> search(List<String> namespace, int limit, int offset) {
        requireNamespace(namespace);
        return content.list("workspace", limit, offset, this::decode);
    }

    @Override
    public void delete(List<String> namespace, String key) {
        requireNamespace(namespace);
        content.delete("workspace", requirePath(key));
    }

    private StoreItem decode(AgentScopeContentEntity row) {
        return row == null || row.deleted
                ? null
                : new StoreItem(
                        "/workspace/" + row.path,
                        codec.decodeWorkspace(
                                lease.key(),
                                lease.sessionId(),
                                "workspace",
                                row.path,
                                row.payload()),
                        row.revision);
    }

    private static void requireNamespace(List<String> namespace) {
        if (!List.of("workspace").equals(namespace))
            throw new SecurityException("AGENT_SCOPE_WORKSPACE_NAMESPACE_INVALID");
    }

    private static String requirePath(String path) {
        // AgentScope uses absolute virtual paths. Only this explicit virtual root is admitted;
        // it is mapped to a database key and never passed to a host filesystem.
        if (path != null && path.startsWith("/workspace/"))
            path = path.substring("/workspace/".length());
        if (path == null
                || path.isBlank()
                || path.length() > 1024
                || path.startsWith("/")
                || path.contains("\\")
                || path.matches("^[A-Za-z]:.*")
                || path.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("AGENT_SCOPE_WORKSPACE_PATH_INVALID");
        for (String part : path.split("/", -1))
            if (part.isBlank() || part.equals(".") || part.equals(".."))
                throw new IllegalArgumentException("AGENT_SCOPE_WORKSPACE_PATH_INVALID");
        return path;
    }
}
