package io.saasforge.agent.adapter.agentscope.state;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.persistence.mybatis.session.AgentScopeStateMapper;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.run.AgentTurnCompletion;
import io.saasforge.agent.core.run.AgentTurnSuspension;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.agent.port.session.AgentSessionLeaseRepository;

import io.agentscope.core.Version;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.state.State;
import io.agentscope.core.state.VersionedState;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** Every native operation is bound to one complete trusted session identity. */
public final class ScopedAgentStateStore implements AgentStateStore {
    private final AgentSessionLease lease;
    private final AgentScopeStateCodec codec;
    private final FencedAgentScopeContentStore content;
    private volatile boolean sealed;
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    public ScopedAgentStateStore(
            AgentSessionLease lease,
            AgentScopeStateMapper mapper,
            AgentScopeStateCodec codec,
            AgentSessionLeaseRepository leases,
            AgentScopeStoreOptions options) {
        this(lease, mapper, codec, leases, options, () -> {});
    }

    public ScopedAgentStateStore(
            AgentSessionLease lease,
            AgentScopeStateMapper mapper,
            AgentScopeStateCodec codec,
            AgentSessionLeaseRepository leases,
            AgentScopeStoreOptions options,
            Runnable sourceGuard) {
        this.lease = Objects.requireNonNull(lease, "lease");
        this.codec = Objects.requireNonNull(codec, "codec");
        content = new FencedAgentScopeContentStore(lease, mapper, leases, options, sourceGuard);
    }

    @Override
    public boolean supportsVersioning() {
        return true;
    }

    @Override
    public void save(String userId, String sessionId, String key, State value) {
        saveIfVersion(userId, sessionId, key, value, UNVERSIONED);
    }

    @Override
    public long saveIfVersion(
            String userId, String sessionId, String key, State value, long expectedVersion) {
        requireWritable();
        requireIdentity(userId, sessionId);
        AgentScopeStateCodec.requireStateKey(key);
        return content.write(
                "",
                key,
                expectedVersion,
                () -> {
                    requireWritable();
                    return codec.encodeState(lease.key(), lease.sessionId(), key, value);
                });
    }

    @Override
    public void save(String userId, String sessionId, String key, List<? extends State> values) {
        requireWritable();
        requireIdentity(userId, sessionId);
        AgentScopeStateCodec.requireStateKey(key);
        content.write(
                "",
                key,
                UNVERSIONED,
                () -> {
                    requireWritable();
                    return codec.encodeList(lease.key(), lease.sessionId(), key, values);
                });
    }

    @Override
    public <T extends State> Optional<T> get(
            String userId, String sessionId, String key, Class<T> type) {
        return Optional.ofNullable(getVersioned(userId, sessionId, key, type).value());
    }

    @Override
    public <T extends State> VersionedState<T> getVersioned(
            String userId, String sessionId, String key, Class<T> type) {
        requireIdentity(userId, sessionId);
        AgentScopeStateCodec.requireStateKey(key);
        Objects.requireNonNull(type, "type");
        return content.read(
                "",
                key,
                row ->
                        row == null
                                ? new VersionedState<>(null, 0)
                                : new VersionedState<>(
                                        row.deleted
                                                ? null
                                                : codec.decodeState(
                                                        lease.key(),
                                                        lease.sessionId(),
                                                        key,
                                                        row.payload(),
                                                        type),
                                        row.revision));
    }

    @Override
    public <T extends State> List<T> getList(
            String userId, String sessionId, String key, Class<T> type) {
        requireIdentity(userId, sessionId);
        AgentScopeStateCodec.requireStateKey(key);
        Objects.requireNonNull(type, "type");
        return content.read(
                "",
                key,
                row ->
                        row == null || row.deleted
                                ? List.of()
                                : codec.decodeList(
                                        lease.key(), lease.sessionId(), key, row.payload(), type));
    }

    @Override
    public boolean exists(String userId, String sessionId) {
        requireIdentity(userId, sessionId);
        return !content.list("", 1, 0, row -> row.id).isEmpty();
    }

    @Override
    public void delete(String userId, String sessionId) {
        requireWritable();
        requireIdentity(userId, sessionId);
        content.batch(
                () -> {
                    requireWritable();
                    content.delete("", null);
                    return null;
                });
    }

    @Override
    public void delete(String userId, String sessionId, String key) {
        requireWritable();
        requireIdentity(userId, sessionId);
        content.batch(
                () -> {
                    requireWritable();
                    content.delete("", AgentScopeStateCodec.requireStateKey(key));
                    return null;
                });
    }

    @Override
    public Set<String> listSessionIds(String userId) {
        requireIdentity(userId, lease.key().sessionKey());
        return exists(userId, lease.key().sessionKey())
                ? Set.of(lease.key().sessionKey())
                : Set.of();
    }

    public synchronized AgentTurnCompletion commitCompleted(
            String turnId, Long modelObservationId, JsonNode output, Runnable saveSdkState) {
        requireWritable();
        try {
            return content.batch(
                    () -> {
                        var before = revisions();
                        saveSdkState.run();
                        var revisions = revisions();
                        if (revisions.getOrDefault("agent_state", 0L)
                                <= before.getOrDefault("agent_state", 0L))
                            throw new IllegalStateException("AGENT_TURN_STATE_NOT_SAVED");
                        if (!revisions.containsKey("agent_state"))
                            throw new IllegalStateException("AGENT_TURN_STATE_MISSING");
                        var manifest =
                                new AgentScopeTurnManifest(
                                        Version.VERSION,
                                        lease.runId(),
                                        lease.sessionId(),
                                        lease.fence(),
                                        turnId,
                                        modelObservationId,
                                        output.toString(),
                                        AgentCanonicalJson.sha256Hex(output),
                                        revisions);
                        long revision =
                                saveIfVersion(
                                        lease.key().userKey(),
                                        lease.key().sessionKey(),
                                        turnKey(),
                                        manifest,
                                        0);
                        var result = completion(manifest, revision);
                        sealed = true;
                        return result;
                    });
        } finally {
            // A failed CAS may already have advanced SDK in-memory versions; discard this instance
            // too.
            sealed = true;
        }
    }

    public Optional<AgentTurnCompletion> completed() {
        return content.batch(
                () -> {
                    var saved =
                            getVersioned(
                                    lease.key().userKey(),
                                    lease.key().sessionKey(),
                                    turnKey(),
                                    AgentScopeTurnManifest.class);
                    var manifest = saved.value();
                    if (manifest == null) return Optional.empty();
                    if (!manifest.revisions().equals(revisions()))
                        throw new IllegalStateException("AGENT_TURN_STATE_MISMATCH");
                    return Optional.of(completion(manifest, saved.version()));
                });
    }

    public synchronized AgentTurnSuspension commitSuspended(
            Long modelObservationId, Set<String> pendingToolIds, Runnable saveSdkState) {
        requireWritable();
        try {
            return content.batch(
                    () -> {
                        var before = revisions();
                        saveSdkState.run();
                        var revisions = revisions();
                        if (revisions.getOrDefault("agent_state", 0L)
                                <= before.getOrDefault("agent_state", 0L))
                            throw new IllegalStateException("AGENT_TURN_STATE_NOT_SAVED");
                        var previous =
                                getVersioned(
                                        lease.key().userKey(),
                                        lease.key().sessionKey(),
                                        suspensionKey(),
                                        AgentScopeSuspensionManifest.class);
                        var manifest =
                                new AgentScopeSuspensionManifest(
                                        Version.VERSION,
                                        lease.runId(),
                                        lease.sessionId(),
                                        lease.fence(),
                                        modelObservationId,
                                        pendingToolIds,
                                        revisions);
                        long revision =
                                saveIfVersion(
                                        lease.key().userKey(),
                                        lease.key().sessionKey(),
                                        suspensionKey(),
                                        manifest,
                                        previous.version());
                        var result = suspension(manifest, revision);
                        sealed = true;
                        return result;
                    });
        } finally {
            sealed = true;
        }
    }

    public Optional<AgentTurnSuspension> suspended() {
        return content.batch(
                () -> {
                    var saved =
                            getVersioned(
                                    lease.key().userKey(),
                                    lease.key().sessionKey(),
                                    suspensionKey(),
                                    AgentScopeSuspensionManifest.class);
                    if (saved.value() == null) return Optional.empty();
                    if (!saved.value().revisions().equals(revisions()))
                        throw new IllegalStateException("AGENT_TURN_STATE_MISMATCH");
                    return Optional.of(suspension(saved.value(), saved.version()));
                });
    }

    private AgentTurnSuspension suspension(AgentScopeSuspensionManifest manifest, long revision) {
        if (!AgentScopeStateCodec.supportsSdkVersion(manifest.sdkVersion())
                || !lease.runId().equals(manifest.runId())
                || !lease.sessionId().equals(manifest.sessionId()))
            throw new IllegalStateException("AGENT_TURN_IDENTITY_MISMATCH");
        return new AgentTurnSuspension(
                lease.key().scope(),
                lease.runId(),
                lease.sessionId(),
                revision,
                manifest.fence(),
                manifest.modelObservationId(),
                manifest.pendingToolIds(),
                content.read("", suspensionKey(), row -> row.expiresAt));
    }

    private String suspensionKey() {
        return "suspension:" + lease.runId();
    }

    private Map<String, Long> revisions() {
        var revisions = new LinkedHashMap<String, Long>();
        for (int offset = 0; ; offset += 1000) {
            var page = content.list("", 1000, offset, row -> row);
            for (var row : page)
                if (!row.path.startsWith("turn:") && !row.path.startsWith("suspension:"))
                    revisions.put(row.path, row.revision);
            if (page.size() < 1000) return Map.copyOf(revisions);
        }
    }

    private AgentTurnCompletion completion(AgentScopeTurnManifest manifest, long revision) {
        if (!AgentScopeStateCodec.supportsSdkVersion(manifest.sdkVersion())
                || !lease.runId().equals(manifest.runId())
                || !lease.sessionId().equals(manifest.sessionId()))
            throw new IllegalStateException("AGENT_TURN_IDENTITY_MISMATCH");
        try {
            return new AgentTurnCompletion(
                    lease.key().scope(),
                    lease.runId(),
                    lease.sessionId(),
                    revision,
                    manifest.fence(),
                    manifest.turnId(),
                    manifest.modelObservationId(),
                    JSON.readTree(manifest.finalJson()),
                    manifest.finalDigest(),
                    content.read("", turnKey(), row -> row.expiresAt));
        } catch (tools.jackson.core.JacksonException ex) {
            throw new IllegalStateException("AGENT_TURN_PAYLOAD_INVALID");
        }
    }

    private String turnKey() {
        return "turn:" + lease.runId();
    }

    private void requireWritable() {
        if (sealed) throw new IllegalStateException("AGENT_SCOPE_TURN_SEALED");
    }

    private void requireIdentity(String user, String session) {
        if (!lease.key().userKey().equals(user) || !lease.key().sessionKey().equals(session))
            throw new SecurityException("AGENT_SCOPE_SESSION_MISMATCH");
    }
}
