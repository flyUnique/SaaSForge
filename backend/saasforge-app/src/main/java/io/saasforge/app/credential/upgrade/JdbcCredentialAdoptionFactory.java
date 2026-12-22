package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.jdbc.JdbcCredentialPolicy;
import io.saasforge.app.credential.jdbc.JdbcCredentialSlots;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.dataexchange.adapter.crypto.AesGcmExchangeSecretCipher;
import io.saasforge.dataexchange.adapter.datasource.jdbc.JdbcConnectionPropertiesResolver;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.EncryptedSecret;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;
import io.saasforge.metadata.MetadataScope;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.PURPOSE;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.TYPE;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.consumer;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.owner;
import static io.saasforge.app.credential.jdbc.JdbcCredentialPolicy.policy;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

public final class JdbcCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String CONFIGURATION = "SAASFORGE_EXCHANGE_JDBC_LEGACY_INVENTORY";
    private static final String PREFIX = "saasforge.data-exchange.sources.";
    private static final String CURRENT = PREFIX + "current";
    private static final String ELIGIBLE = """
            v.credential_mode in ('CONFIG_REF','ENCRYPTED_DB')
            and v.config_ref is distinct from 'saasforge.data-exchange.sources.current'
            and v.pinned_execution_allowed
            """;

    @Override public String batchCode() { return JdbcCredentialSlots.BATCH; }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, false);
    }

    public static final class Rejected implements CredentialAdoptionSource.Factory {
        @Override public String batchCode() { return JdbcCredentialSlots.REJECTED_BATCH; }

        @Override public CredentialAdoptionSource create(Function<String, String> environment) {
            return new Source(environment, true);
        }
    }

    public record NamedSource(String databaseType, String host, int port, String database, String sslMode,
            String usernameVariable, String passwordVariable) {
        String connection() {
            return JSON.writeValueAsString(Map.of("host", host, "port", port, "database", database, "sslMode", sslMode));
        }
    }

    public record Deployment(Map<String, NamedSource> sources, Map<String, String> keyVariables,
            DataExchangeProperties.Limits limits) {
        public Deployment {
            sources = sources == null ? Map.of() : Map.copyOf(sources);
            keyVariables = keyVariables == null ? Map.of() : Map.copyOf(keyVariables);
        }
    }

    private record LegacyVersion(Long appId, Long sourceId, Long versionId, MetadataScope scope, Long tenantId,
            String digest, String databaseType, String configRef, String connection, String resourcePolicy,
            String keyVersion, Instant createdAt) { }

    private record Candidate(DataSourceConfigurationRevision revision, LegacyVersion version,
            CredentialAdoptionSource.Authorization authorization, NamedSource named, String keyVersion, boolean defaultForVersion) { }

    private record ImportedSlot(Long appId, Long sourceId, boolean defaultForVersion) { }

    private static final class Source implements CredentialAdoptionSource {
        private final Function<String, String> environment;
        private final boolean rejectedOnly;
        private Deployment deployment;
        private Map<SourceCoordinate, Candidate> selected = Map.of();

        private Source(Function<String, String> environment, boolean rejectedOnly) {
            this.environment = environment;
            this.rejectedOnly = rejectedOnly;
        }

        @Override public String batchCode() { return rejectedOnly ? JdbcCredentialSlots.REJECTED_BATCH : JdbcCredentialSlots.BATCH; }
        @Override public String stageVersion() { return rejectedOnly ? JdbcCredentialSlots.REJECTED_STAGE : JdbcCredentialSlots.STAGE; }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table exchange_data_source,exchange_data_source_version,exchange_data_source_config_revision,
                    exchange_data_source_tenant_grant,exchange_query,exchange_query_version,exchange_query_version_binding,
                    exchange_template,exchange_template_version,exchange_installation_candidate,
                    exchange_jdbc_credential_revision,async_job in share row exclusive mode
                    """);
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) {
            return !Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select 1 from async_job where status='RUNNING'
                      and job_type in ('data_exchange_export','METADATA_RELEASE_INSTALL','METADATA_ROUTE_OBSERVATION'))
                    """, Boolean.class));
        }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            verifyNativeReferences(jdbc);
            deployment = loadDeployment(environment);
            Map<SourceCoordinate, Candidate> candidates = new LinkedHashMap<>();
            Set<ImportedSlot> priorSlots = rejectedOnly ? priorSlots(jdbc) : Set.of();
            String statuses = rejectedOnly ? " and v.status='REJECTED'"
                    : " and v.status in ('DRAFT','PENDING_REVIEW','SEALED','PUBLISHED','ARCHIVED')";
            try (var properties = new DataExchangeProperties();
                 var unavailableCipher = new AesGcmExchangeSecretCipher(Map.of(), null, new SecureRandom())) {
                copyLimits(deployment.limits(), properties.getLimits());
                boolean staged = Boolean.TRUE.equals(jdbc.queryForObject(
                        "select to_regclass('exchange_jdbc_credential_revision') is not null", Boolean.class));
                var resolver = new JdbcConnectionPropertiesResolver(JSON, properties, unavailableCipher, null, false);
                List<LegacyVersion> versions = jdbc.query("""
                        select s.app_id,s.id as source_id,s.metadata_scope,s.tenant_id,v.id as version_id,v.content_digest,
                            v.database_type,v.config_ref,v.connection_config::text,v.resource_policy::text,
                            v.secret_key_version,v.created_at
                        from exchange_data_source_version v join exchange_data_source s on s.id=v.data_source_id
                        where\s""" + ELIGIBLE + statuses + " order by s.app_id,s.id,v.id", (row, index) -> legacyVersion(row));
                for (var version : versions) {
                    if (!priorSlots.contains(new ImportedSlot(version.appId(), version.versionId(), true))) {
                        put(candidates, defaultCandidate(resolver, version));
                    }
                    List<Candidate> frozen = jdbc.query("""
                            select id,app_id,data_source_id,data_source_version_id,data_source_version_digest,
                                metadata_scope,tenant_id,current_reference,connection_snapshot::text,
                                configuration_identity_digest,secret_key_version,created_by,created_at
                            from exchange_data_source_config_revision where app_id=? and data_source_version_id=?
                                and data_source_version_digest=? and revoked_at is null
                            """ + (staged ? " and legacy_import_reference is null" : "") + " order by id",
                            (row, index) -> priorSlots.contains(new ImportedSlot(version.appId(), row.getLong("id"), false))
                                    ? null : frozenCandidate(resolver, version, row),
                            version.appId(), version.versionId(), version.digest());
                    frozen.stream().filter(Objects::nonNull).forEach(value -> put(candidates, value));
                }
            }
            selected = Map.copyOf(candidates);
            return candidates.values().stream().map(candidate -> new InventoryItem(candidate.authorization(),
                    candidate.named() != null
                            ? configured(candidate.named().usernameVariable()) && configured(candidate.named().passwordVariable())
                            : configured(deployment.keyVariables().get(candidate.keyVersion())))).toList();
        }

        private static Set<ImportedSlot> priorSlots(JdbcTemplate jdbc) {
            return Set.copyOf(jdbc.query("""
                    select l.app_id, e.source_id, l.default_for_version
                    from exchange_jdbc_credential_revision l
                    join credential_import_entry e on e.target_app_id=l.app_id and e.target_binding_id=l.binding_id
                        and e.target_consumer_id=l.config_revision_id and e.status='VERIFIED'
                        and e.source_owner_scope=l.metadata_scope and e.tenant_id is not distinct from l.tenant_id
                        and ((l.default_for_version and e.source_kind='EXCHANGE_JDBC_VERSION' and e.source_id=l.data_source_version_id)
                            or (not l.default_for_version and e.source_kind='EXCHANGE_JDBC_FROZEN' and e.source_id=l.config_revision_id))
                    join credential_adoption_batch b on b.id=e.adoption_attempt_id and b.batch_code=e.adoption_batch_code
                    where b.batch_code=? and b.stage_version=?
                        and b.state='CUTOVER' and b.superseded_by_attempt_id is null
                    """, (row, index) -> new ImportedSlot(row.getLong("app_id"), row.getLong("source_id"),
                            row.getBoolean("default_for_version")), JdbcCredentialSlots.BATCH, JdbcCredentialSlots.STAGE));
        }

        private Candidate defaultCandidate(JdbcConnectionPropertiesResolver resolver, LegacyVersion version) {
            NamedSource named = null;
            String connection = version.connection();
            if (version.configRef() != null) {
                String ref = version.configRef();
                if (!ref.startsWith(PREFIX) || CURRENT.equals(ref)) throw failure("JDBC_LEGACY_CONFIG_REFERENCE_INVALID");
                named = deployment.sources().get(ref.substring(PREFIX.length()));
                if (named == null || !version.databaseType().equals(named.databaseType())) throw failure("JDBC_LEGACY_SOURCE_MISSING");
                connection = named.connection();
            }
            var snapshot = resolver.captureManaged(version.databaseType(), connection, version.resourcePolicy(), null);
            Long id = deterministicId(version, snapshot.configurationIdentityDigest());
            var revision = new DataSourceConfigurationRevision(id, version.appId(), version.sourceId(),
                    version.versionId(), version.digest(), version.scope(), version.tenantId(), false,
                    snapshot.connectionSnapshotJson(), snapshot.configurationIdentityDigest(), null, null,
                    version.createdAt(), null, "credential-adoption:preflight");
            String reference = named == null ? Sha256Digests.framed(version.digest(), version.keyVersion())
                    : Sha256Digests.framed(version.digest(), named.usernameVariable(), named.passwordVariable());
            return candidate(resolver, revision, version, named, version.keyVersion(), true, reference);
        }

        private Candidate frozenCandidate(JdbcConnectionPropertiesResolver resolver, LegacyVersion version, ResultSet row)
                throws SQLException {
            var revision = new DataSourceConfigurationRevision(row.getLong("id"), row.getLong("app_id"),
                    row.getLong("data_source_id"), row.getLong("data_source_version_id"),
                    row.getString("data_source_version_digest"), MetadataScope.valueOf(row.getString("metadata_scope")),
                    row.getObject("tenant_id", Long.class), row.getBoolean("current_reference"), row.getString("connection_snapshot"),
                    row.getString("configuration_identity_digest"), null, row.getObject("created_by", Long.class),
                    row.getTimestamp("created_at").toInstant(), null);
            if (!revision.dataSourceId().equals(version.sourceId()) || !revision.appId().equals(version.appId())
                    || revision.metadataScope() != version.scope() || !Objects.equals(revision.tenantId(), version.tenantId())
                    || revision.currentReference()) throw failure("JDBC_LEGACY_REVISION_SCOPE_INVALID");
            return candidate(resolver, revision, version, null, row.getString("secret_key_version"),
                    false, revision.configurationIdentityDigest());
        }

        private Candidate candidate(JdbcConnectionPropertiesResolver resolver, DataSourceConfigurationRevision revision,
                LegacyVersion version, NamedSource named, String keyVersion, boolean defaultForVersion, String reference) {
            var target = resolver.snapshotTarget(version.databaseType(), revision.connectionSnapshotJson());
            var scope = owner(revision);
            var coordinate = new SourceCoordinate(defaultForVersion ? "EXCHANGE_JDBC_VERSION" : "EXCHANGE_JDBC_FROZEN",
                    scope, defaultForVersion ? version.versionId() : revision.id(), null, null, reference);
            var authorization = new Authorization(coordinate,
                    named == null ? MaterialOrigin.ENCRYPTED_RECORD : MaterialOrigin.DEPLOYMENT_VARIABLE,
                    scope, new BindingPlan(scope, TYPE, PURPOSE, policy(revision, target), SCHEME, 1, true));
            return new Candidate(revision, version, authorization, named, keyVersion, defaultForVersion);
        }

        @Override public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var candidate = selected(authorization);
            if (candidate.named() != null) {
                return new CredentialMaterial.UsernamePassword(secret(candidate.named().usernameVariable()),
                        secret(candidate.named().passwordVariable()));
            }
            var version = candidate.version();
            var revision = candidate.revision();
            String sql = candidate.defaultForVersion() ? """
                    select v.secret_ciphertext,v.secret_iv,v.secret_key_version
                    from exchange_data_source_version v join exchange_data_source s on s.id=v.data_source_id
                    where s.app_id=? and v.id=? and v.content_digest=? and v.data_source_id=?
                        and s.metadata_scope=? and s.tenant_id is not distinct from cast(? as bigint)
                    """ : """
                    select secret_ciphertext,secret_iv,secret_key_version from exchange_data_source_config_revision
                    where app_id=? and id=? and data_source_version_digest=? and data_source_id=?
                        and metadata_scope=? and tenant_id is not distinct from cast(? as bigint) and not current_reference
                    """;
            var envelope = jdbc.query(sql, (row, index) -> new EncryptedSecret(row.getString(1), row.getString(2), row.getString(3)),
                    revision.appId(), candidate.defaultForVersion() ? version.versionId() : revision.id(),
                    version.digest(), version.sourceId(), version.scope().name(), version.tenantId()).stream()
                    .findFirst().orElseThrow(() -> failure("JDBC_LEGACY_MATERIAL_UNAVAILABLE"));
            if (!envelope.keyVersion().equals(candidate.keyVersion())) throw failure("JDBC_LEGACY_MATERIAL_DRIFT");
            byte[] key;
            try {
                key = Base64.getDecoder().decode(secret(deployment.keyVariables().get(envelope.keyVersion())));
            } catch (IllegalArgumentException invalid) {
                throw failure("JDBC_LEGACY_KEY_INVALID");
            }
            try (var cipher = new AesGcmExchangeSecretCipher(Map.of(envelope.keyVersion(), key), envelope.keyVersion(), new SecureRandom());
                 var material = cipher.decrypt(envelope, new SecretContext(version.sourceId(), version.versionId(), revision.owner()))) {
                if (!material.sensitiveProperties().isEmpty()) throw failure("JDBC_LEGACY_MATERIAL_UNAVAILABLE");
                if (!candidate.defaultForVersion() && !revision.configurationIdentityDigest().equals(ExchangeContentDigest.sha256(
                        ExchangeJsonCanonicalizer.canonicalObject(revision.connectionSnapshotJson(), "connectionSnapshot"),
                        material.username()))) throw failure("JDBC_LEGACY_REVISION_DRIFT");
                char[] password = material.passwordCopy();
                try {
                    return new CredentialMaterial.UsernamePassword(material.username(), new String(password));
                } finally {
                    Arrays.fill(password, '\0');
                }
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return JdbcCredentialPolicy.consumer(selected(authorization).revision());
        }

        @Override public CredentialConsumerRef prepareConsumer(JdbcTemplate jdbc, Authorization authorization, String reference) {
            var candidate = selected(authorization);
            var r = candidate.revision();
            if (candidate.defaultForVersion()) {
                jdbc.update("""
                        insert into exchange_data_source_config_revision(id,app_id,data_source_id,data_source_version_id,
                            data_source_version_digest,metadata_scope,tenant_id,current_reference,connection_snapshot,
                            configuration_identity_digest,created_at,legacy_import_reference)
                        values (?,?,?,?,?,?,?,false,cast(? as jsonb),?,?,?)
                        on conflict (id) do nothing
                        """, r.id(), r.appId(), r.dataSourceId(), r.dataSourceVersionId(), r.dataSourceVersionDigest(),
                        r.metadataScope().name(), r.tenantId(), r.connectionSnapshotJson(), r.configurationIdentityDigest(),
                        Timestamp.from(r.createdAt()), reference);
                if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from exchange_data_source_config_revision
                        where id=? and app_id=? and data_source_id=? and data_source_version_id=? and data_source_version_digest=?
                            and metadata_scope=? and tenant_id is not distinct from cast(? as bigint) and not current_reference
                            and connection_snapshot=cast(? as jsonb) and configuration_identity_digest=?
                            and legacy_import_reference is not null and revoked_at is null)
                        """, Boolean.class, r.id(), r.appId(), r.dataSourceId(), r.dataSourceVersionId(),
                        r.dataSourceVersionDigest(), r.metadataScope().name(), r.tenantId(), r.connectionSnapshotJson(),
                        r.configurationIdentityDigest()))) throw failure("JDBC_LEGACY_REVISION_CONFLICT");
            }
            return JdbcCredentialPolicy.consumer(r);
        }

        @Override public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var candidate = selected(authorization);
            if (!matches(candidate, binding)) throw failure("JDBC_LEGACY_BINDING_MISMATCH");
            var r = candidate.revision();
            new JdbcCredentialSlots(jdbc).insert(r, binding.id(), r.id(), null, candidate.defaultForVersion());
        }

        @Override public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var candidate = selected(authorization);
            return matches(candidate, binding) && new JdbcCredentialSlots(jdbc).find(candidate.revision())
                    .filter(link -> link.bindingId().equals(binding.id()) && link.templateRevisionId() == null).isPresent();
        }

        @Override public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            boolean owned = source.owner().equals(binding.scope()) && source.owner().equals(binding.consumerScope())
                    && TYPE.equals(binding.consumer().type()) && PURPOSE.equals(binding.purpose());
            if (!owned) return false;
            var revisionId = binding.consumer().id();
            boolean coordinateMatches = switch (source.kind()) {
                case "EXCHANGE_JDBC_FROZEN" -> source.resourceId().equals(revisionId);
                case "EXCHANGE_JDBC_VERSION" -> Boolean.TRUE.equals(jdbc.queryForObject("""
                        select exists(select 1 from exchange_data_source_config_revision where app_id=? and id=?
                            and metadata_scope=? and tenant_id is not distinct from cast(? as bigint)
                            and data_source_version_id=? and legacy_import_reference is not null)
                        """, Boolean.class, source.owner().appId(), revisionId, source.owner().ownerScope().name(),
                        source.owner().tenantId(), source.resourceId()));
                default -> false;
            };
            return coordinateMatches && new JdbcCredentialSlots(jdbc).detachStaged(source.owner().appId(), revisionId, binding.id());
        }

        private boolean matches(Candidate candidate, CredentialBinding binding) {
            var revision = candidate.revision();
            return owner(revision).equals(binding.scope()) && owner(revision).equals(binding.consumerScope())
                    && JdbcCredentialPolicy.consumer(revision).equals(binding.consumer()) && PURPOSE.equals(binding.purpose())
                    && SCHEME == binding.scheme() && candidate.authorization().binding().policy().equals(binding.consumerPolicy())
                    && Objects.equals(binding.fixedMaterialVersion(), 1L);
        }

        private Candidate selected(Authorization authorization) {
            var candidate = selected.get(authorization.source());
            if (candidate == null || !candidate.authorization().equals(authorization)) throw failure("JDBC_LEGACY_INVENTORY_DRIFT");
            return candidate;
        }

        private boolean configured(String reference) {
            return reference != null && reference.matches("[A-Z_][A-Z0-9_]{0,127}") && environment.apply(reference) != null;
        }

        private String secret(String reference) {
            if (!configured(reference)) throw failure("JDBC_LEGACY_MATERIAL_UNAVAILABLE");
            return environment.apply(reference);
        }
    }

    private static void verifyNativeReferences(JdbcTemplate jdbc) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists (
                    select 1 from exchange_query_version q join exchange_query p on p.id=q.query_id
                    join exchange_query_version_binding b on b.query_version_id=q.id
                    left join exchange_data_source_config_revision r on r.app_id=p.app_id and r.id=b.config_revision_id
                        and r.data_source_version_id=q.data_source_version_id and r.data_source_id=q.data_source_id
                        and r.data_source_version_digest=q.data_source_version_digest
                    where q.status in ('DRAFT','PENDING_REVIEW','SEALED','PUBLISHED','ARCHIVED')
                        and q.pinned_execution_allowed
                        and (b.app_id<>p.app_id or b.query_id<>p.id or b.data_source_version_id<>q.data_source_version_id
                            or r.id is null)
                ) or exists (
                    select 1 from exchange_installation_candidate c
                    left join exchange_data_source_config_revision r on r.app_id=c.app_id
                        and r.id::text=c.binding_snapshot#>>'{dataSource,configurationRevisionId}'
                        and r.data_source_id::text=c.binding_snapshot#>>'{dataSource,resourceId}'
                        and r.data_source_version_id::text=c.binding_snapshot#>>'{dataSource,versionId}'
                        and r.data_source_version_digest=c.binding_snapshot#>>'{dataSource,contentDigest}'
                        and r.configuration_identity_digest=c.binding_snapshot#>>'{dataSource,configurationIdentityDigest}'
                    where c.binding_snapshot#>>'{dataSource,configurationRevisionId}' is not null and r.id is null
                ) or exists (
                    select 1 from async_job j left join exchange_data_source_version v
                        on v.id::text=j.payload->>'dataSourceVersionId' and v.content_digest=j.payload->>'dataSourceDigest'
                        and v.status in ('PUBLISHED','ARCHIVED') and v.pinned_execution_allowed
                    left join exchange_data_source s on s.app_id=j.source_app_id and s.id=v.data_source_id
                        and (s.metadata_scope='APP' or s.tenant_id=j.tenant_id)
                    left join exchange_query_version q
                        on q.id::text=j.payload->>'queryVersionId' and q.content_digest=j.payload->>'queryDigest'
                        and q.data_source_id=s.id and q.data_source_version_id=v.id and q.data_source_version_digest=v.content_digest
                        and q.status in ('PUBLISHED','ARCHIVED') and q.pinned_execution_allowed
                    left join exchange_query p on p.app_id=j.source_app_id and p.id=q.query_id
                        and (p.metadata_scope='APP' or p.tenant_id=j.tenant_id)
                    left join exchange_template_version t on t.id::text=j.payload->>'templateVersionId'
                        and t.content_digest=j.payload->>'templateDigest' and t.query_version_id=q.id
                        and t.status in ('PUBLISHED','ARCHIVED')
                    left join exchange_template x on x.app_id=j.source_app_id and x.id=t.template_id and x.direction='EXPORT'
                        and (x.metadata_scope='APP' or x.tenant_id=j.tenant_id)
                    where j.job_type='data_exchange_export' and j.status in ('PENDING','RUNNING','WAITING_RETRY')
                        and (j.execution_scope<>'APP' or j.biz_type<>'data_exchange_template_version'
                            or j.biz_id is distinct from j.payload->>'templateVersionId' or j.requested_by_type<>'SYS_USER'
                            or p.id is null or x.id is null
                            or coalesce(j.payload->>'executionStampDigest','') !~ '^[0-9a-f]{64}$')
                )
                """, Boolean.class))) throw failure("JDBC_LEGACY_EXECUTION_REFERENCE_MISSING");
    }

    private static LegacyVersion legacyVersion(ResultSet row) throws SQLException {
        return new LegacyVersion(row.getLong("app_id"), row.getLong("source_id"), row.getLong("version_id"),
                MetadataScope.valueOf(row.getString("metadata_scope")), row.getObject("tenant_id", Long.class),
                row.getString("content_digest"), row.getString("database_type"), row.getString("config_ref"),
                row.getString("connection_config"), row.getString("resource_policy"), row.getString("secret_key_version"),
                row.getTimestamp("created_at").toInstant());
    }

    private static void put(Map<CredentialAdoptionSource.SourceCoordinate, Candidate> candidates, Candidate candidate) {
        if (candidates.put(candidate.authorization().source(), candidate) != null) throw failure("JDBC_LEGACY_SOURCE_DUPLICATE");
    }

    private static Long deterministicId(LegacyVersion version, String configurationDigest) {
        String digest = Sha256Digests.framed("exchange-jdbc-legacy-default-v1", version.appId().toString(),
                version.versionId().toString(), version.digest(), configurationDigest);
        return Long.parseLong(digest.substring(0, 15), 16) + 4_000_000_000_000_000_000L;
    }

    private static void copyLimits(DataExchangeProperties.Limits from, DataExchangeProperties.Limits to) {
        if (from == null) return;
        to.setMaxPoolSize(from.getMaxPoolSize());
        to.setConnectionTimeoutMillis(from.getConnectionTimeoutMillis());
        to.setStatementTimeoutMillis(from.getStatementTimeoutMillis());
        to.setLockTimeoutMillis(from.getLockTimeoutMillis());
        to.setFetchSize(from.getFetchSize());
    }

    private static Deployment loadDeployment(Function<String, String> environment) {
        String path = environment.apply(CONFIGURATION);
        if (path == null || path.isBlank()) return new Deployment(null, null, null);
        try (var input = Files.newInputStream(Path.of(path))) {
            byte[] bytes = input.readNBytes(1_048_577);
            try {
                if (bytes.length > 1_048_576) throw failure("JDBC_LEGACY_INVENTORY_TOO_LARGE");
                return JSON.readValue(bytes, Deployment.class);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (Exception invalid) {
            throw failure("JDBC_LEGACY_INVENTORY_INVALID");
        }
    }
}
