package io.saasforge.app.credential.upgrade;


import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.app.credential.mcp.AgentMcpCredentialCutover;
import io.saasforge.app.credential.mcp.AgentMcpCredentialSlots;
import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.TYPE;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.owns;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.policy;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.purpose;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.scheme;
import static io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.scope;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

public final class AgentMcpCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    public static final String INVENTORY = "SAASFORGE_AGENT_MCP_LEGACY_GRANTS";
    public static final String MATERIAL_MAP = "SAASFORGE_AGENT_MCP_LEGACY_MATERIAL_MAP";
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    @Override public String batchCode() { return AgentMcpCredentialCutover.BATCH; }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, new ThreadLocal<>());
    }

    private record Candidate(AgentMcpConnection connection, String header,
            AgentMcpLegacyGrants.Mapping mapping) { }

    private record Inventory(AgentMcpLegacyGrants grants, Map<Authorization, Candidate> candidates) { }

    private record Source(Function<String, String> environment, ThreadLocal<Inventory> frozen) implements CredentialAdoptionSource {
        @Override public String batchCode() { return AgentMcpCredentialCutover.BATCH; }
        @Override public String stageVersion() { return AgentMcpCredentialCutover.STAGE; }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var configured = read(INVENTORY, new TypeReference<List<AgentMcpLegacyGrants.Grant>>() { });
            var reader = new AgentMcpLegacyGrants(configured);
            var mappings = new HashMap<AgentMcpLegacyGrants.Coordinate, AgentMcpLegacyGrants.Mapping>();
            for (var item : read(MATERIAL_MAP, new TypeReference<List<AgentMcpLegacyGrants.Mapping>>() { })) {
                var coordinate = item.grant().coordinate();
                if (!AgentMcpLegacyGrants.sameGrant(reader.find(coordinate), item.grant())
                        || mappings.putIfAbsent(coordinate, item) != null) throw failure("MCP_LEGACY_MAPPING_INVALID");
            }

            boolean staged = Boolean.TRUE.equals(jdbc.queryForObject("select to_regclass('agent_mcp_auth_binding') is not null", Boolean.class));
            String revision = staged ? "security_revision" : "0 as security_revision";
            var candidates = new HashMap<Authorization, Candidate>();
            var matched = new HashSet<AgentMcpLegacyGrants.Coordinate>();
            var items = new ArrayList<InventoryItem>();
            jdbc.query("""
                    select id, app_id, tenant_id, connection_code, connection_name, description, transport, endpoint_uri,
                        egress_policy, status, created_by_type, created_by_id, created_at, updated_by_type, updated_by_id,
                        updated_at, version_no, secret_refs, %s
                    from agent_mcp_connection where secret_refs <> '{}'::jsonb order by app_id, tenant_id, id
                    """.formatted(revision), row -> {
                var connection = connection(row);
                var headers = new HashSet<String>();
                JsonNode refs = JSON.readTree(row.getString("secret_refs"));
                for (var field : refs.properties()) {
                    String header = AgentMcpAuthentication.canonicalHeader(field.getKey());
                    if (!headers.add(header) || headers.size() > AgentMcpAuthentication.MAX_HEADERS || !field.getValue().isTextual()) {
                        throw failure("MCP_LEGACY_GRANT_INVALID");
                    }
                    var coordinate = new AgentMcpLegacyGrants.Coordinate(field.getValue().textValue(), connection.scope().appId(),
                            connection.scope().tenantId(), connection.endpointUri(), header);
                    var deployed = reader.find(coordinate);
                    var mapping = mappings.get(coordinate);
                    matched.add(coordinate);
                    // Inventory must surface a missing source. This placeholder can never authorize import.
                    var mode = mapping == null ? AgentMcpAuthentication.Scheme.API_KEY : mapping.scheme();
                    var target = policy(connection, header, mode);
                    var owner = scope(connection);
                    String sourceRevision = "v" + connection.versionNo() + "-" + AgentCanonicalJson.sha256Value(List.of(
                            coordinate, deployed == null ? "" : deployed.envVariableName(), target, connection.status().name()));
                    var grant = new Authorization(new SourceCoordinate("AGENT_MCP_HEADER", owner, connection.id(), null, null, sourceRevision),
                            MaterialOrigin.DEPLOYMENT_VARIABLE, owner, new BindingPlan(owner, TYPE, purpose(header), target, scheme(mode), 1, false));
                    items.add(new InventoryItem(grant, deployed != null && mapping != null));
                    candidates.put(grant, new Candidate(connection, header, mapping));
                }
            });
            // The deployment inventory must be explicit even if some old grants were unused.
            if (configured.stream().anyMatch(grant -> !matched.contains(grant.coordinate()))) {
                throw failure("MCP_LEGACY_INVENTORY_UNMATCHED");
            }
            if (TransactionSynchronizationManager.isSynchronizationActive()
                    && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                frozen.set(new Inventory(reader, Map.copyOf(candidates)));
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { frozen.remove(); }
                });
            }
            return List.copyOf(items);
        }

        @Override public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job, agent_run, agent_scope_session, agent_tool_call, agent_mcp_connection,
                        agent_mcp_auth_binding, workflow_node_run, workflow_node_attempt in share row exclusive mode
                    """);
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) {
            return AgentMcpCredentialCutover.quiescent(jdbc);
        }

        @Override public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var inventory = snapshot();
            return inventory.grants().read(candidate(authorization).mapping(), environment);
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return io.saasforge.app.credential.mcp.AgentMcpCredentialPolicy.consumer(candidate(authorization).connection());
        }

        @Override public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var candidate = candidate(authorization);
            var slot = new AgentMcpCredentialSlots.Slot(candidate.header(), candidate.mapping().scheme(), binding.id());
            if (!owns(candidate.connection(), slot, binding)) throw failure("MCP_LEGACY_BINDING_MISMATCH");
            new AgentMcpCredentialSlots(jdbc).insert(candidate.connection(), slot);
        }

        @Override public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var candidate = candidate(authorization);
            return new AgentMcpCredentialSlots(jdbc).find(candidate.connection()).stream()
                    .filter(slot -> slot.header().equals(candidate.header()))
                    .anyMatch(slot -> owns(candidate.connection(), slot, binding));
        }

        @Override public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            var owner = source.owner();
            if (!owner.equals(binding.scope()) || !owner.equals(binding.consumerScope())
                    || !new CredentialConsumerRef(TYPE, source.resourceId()).equals(binding.consumer())) return false;
            int detached = jdbc.update("""
                    delete from agent_mcp_auth_binding where app_id=? and tenant_id=? and connection_id=? and binding_id=?
                    """, owner.appId(), owner.tenantId(), source.resourceId(), binding.id());
            return detached == 1;
        }

        @Override public void finishCutover(JdbcTemplate jdbc) {
            jdbc.update("update agent_mcp_connection set secret_refs='{}'::jsonb where secret_refs<>'{}'::jsonb");
        }

        private Inventory snapshot() {
            return Objects.requireNonNull(frozen.get(), "MCP_LEGACY_INVENTORY_UNFENCED");
        }

        private Candidate candidate(Authorization authorization) {
            var item = snapshot().candidates().get(authorization);
            if (item == null || item.mapping() == null) throw failure("MCP_LEGACY_GRANT_DENIED");
            return item;
        }

        private <T> T read(String variable, TypeReference<T> type) {
            try (InputStream input = Files.newInputStream(Path.of(environment.apply(variable)))) {
                byte[] data = input.readNBytes(MAX_FILE_BYTES + 1);
                if (data.length > MAX_FILE_BYTES) throw failure("MCP_LEGACY_INVENTORY_INVALID");
                return Objects.requireNonNull(JSON.readValue(data, type));
            } catch (Exception invalid) {
                throw failure("MCP_LEGACY_INVENTORY_UNAVAILABLE");
            }
        }

        private static AgentMcpConnection connection(ResultSet row) throws SQLException {
            String updater = row.getString("updated_by_type");
            return new AgentMcpConnection(row.getLong("id"), MetadataOwner.tenant(row.getLong("app_id"), row.getLong("tenant_id")),
                    row.getString("connection_code"), row.getString("connection_name"), row.getString("description"),
                    AgentMcpTransport.valueOf(row.getString("transport")), row.getString("endpoint_uri"),
                    JSON.readTree(row.getString("egress_policy")), AgentMcpConnectionStatus.valueOf(row.getString("status")),
                    PrincipalType.valueOf(row.getString("created_by_type")), row.getLong("created_by_id"),
                    row.getTimestamp("created_at").toInstant(), updater == null ? null : PrincipalType.valueOf(updater),
                    row.getObject("updated_by_id", Long.class), row.getTimestamp("updated_at").toInstant(),
                    row.getLong("version_no"), row.getLong("security_revision"));
        }
    }
}
