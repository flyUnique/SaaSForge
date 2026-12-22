package io.saasforge.dataexchange.adapter.datasource.jdbc;

import io.saasforge.dataexchange.adapter.datasource.CurrentApplicationPostgresConnectionProperties;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.dataexchange.application.port.EncryptedSecret;
import io.saasforge.dataexchange.application.port.JdbcManagedCredentialPort;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionException;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevision;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationSnapshotPort;
import io.saasforge.dataexchange.application.port.ExchangeSecretCipher;
import io.saasforge.dataexchange.application.port.SecretContext;
import io.saasforge.dataexchange.application.port.SecretPlaintext;
import io.saasforge.dataexchange.config.DataExchangeProperties;
import io.saasforge.dataexchange.domain.datasource.CredentialMode;
import io.saasforge.dataexchange.domain.datasource.EncryptedCredentialEnvelope;
import io.saasforge.dataexchange.domain.datasource.ExchangeDataSourceVersion;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class JdbcConnectionPropertiesResolver implements DataSourceConfigurationSnapshotPort {

    private static final String CONFIG_REF_PREFIX = "saasforge.data-exchange.sources.";
    private static final Pattern SOURCE_NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,62}");
    private static final Pattern HOST = Pattern.compile(
            "(?=.{1,253}$)[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?"
    );
    private static final Set<String> CONNECTION_KEYS = Set.of("host", "port", "database", "sslMode");
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private final ObjectMapper objectMapper;
    private final DataExchangeProperties properties;
    private final ExchangeSecretCipher secretCipher;
    private final CurrentApplicationPostgresConnectionProperties currentApplicationConnection;
    private final boolean allowLegacyMaterial;

    public JdbcConnectionPropertiesResolver(
            ObjectMapper objectMapper,
            DataExchangeProperties properties,
            ExchangeSecretCipher secretCipher
    ) {
        this(objectMapper, properties, secretCipher, null);
    }

    public JdbcConnectionPropertiesResolver(
            ObjectMapper objectMapper,
            DataExchangeProperties properties,
            ExchangeSecretCipher secretCipher,
            CurrentApplicationPostgresConnectionProperties currentApplicationConnection
    ) {
        this(objectMapper, properties, secretCipher, currentApplicationConnection, true);
    }

    public JdbcConnectionPropertiesResolver(ObjectMapper objectMapper, DataExchangeProperties properties,
            ExchangeSecretCipher secretCipher, CurrentApplicationPostgresConnectionProperties currentApplicationConnection,
            boolean allowLegacyMaterial) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.secretCipher = allowLegacyMaterial ? Objects.requireNonNull(secretCipher, "secretCipher must not be null") : null;
        this.currentApplicationConnection = currentApplicationConnection;
        this.allowLegacyMaterial = allowLegacyMaterial;
        this.properties.validate();
    }

    public ResolvedJdbcConnectionProperties resolve(
            ExchangeDataSourceVersion version,
            SecretContext context
    ) {
        Objects.requireNonNull(version, "version must not be null");
        Objects.requireNonNull(context, "context must not be null");
        properties.validate();
        validateIdentity(version, context);
        JdbcDatabaseStrategies.require(version.databaseType());
        requireLocalMaterial(version);
        JsonNode connection = readObject(version.connectionConfigJson());
        ResolvedResourceLimits limits = resolveLimits(readObject(version.resourcePolicyJson()));
        return version.credentialMode() == CredentialMode.CONFIG_REF
                ? resolveConfigReference(version, connection, limits)
                : resolveEncrypted(version, context, connection, limits);
    }

    @Override
    public CapturedConfiguration capture(ExchangeDataSourceVersion version, SecretContext context) {
        try (ResolvedJdbcConnectionProperties resolved = resolve(version, context)) {
            boolean current = isCurrentReference(version);
            String snapshot = ExchangeJsonCanonicalizer.canonicalObject(
                    snapshotJson(current ? "configRef" : "jdbcUrl",
                            current ? version.configRef() : resolved.jdbcUrl(), resolved.limits()), "connectionSnapshot");
            if (current) {
                return new CapturedConfiguration(true, snapshot,
                        ExchangeContentDigest.sha256(snapshot, resolved.jdbcUrl(), resolved.username()), null);
            }
            char[] password = resolved.passwordCopy();
            try (SecretPlaintext plaintext = new SecretPlaintext(resolved.username(), password, java.util.Map.of())) {
                return new CapturedConfiguration(false, snapshot, ExchangeContentDigest.sha256(snapshot, resolved.username()),
                        secretCipher.encrypt(plaintext, context));
            } finally {
                Arrays.fill(password, '\0');
            }
        }
    }

    @Override
    public void verifySnapshot(ExchangeDataSourceVersion version, SecretContext context,
                               DataSourceConfigurationRevision revision) {
        if (managed(version)) {
            managedTarget(version, context, revision);
        } else {
            try (var resolved = resolveBound(version, context, revision)) {
                // Resolution validates the complete frozen configuration without opening a connection.
            }
        }
    }

    public boolean managed(ExchangeDataSourceVersion version) {
        return version.credentialMode() == CredentialMode.MANAGED || !allowLegacyMaterial && !isCurrentReference(version);
    }

    private void requireLocalMaterial(ExchangeDataSourceVersion version) {
        if (managed(version)) throw revisionFailure("DATA_SOURCE_MANAGED_CREDENTIAL_REQUIRED");
    }

    public CapturedConfiguration captureManaged(ExchangeDataSourceVersion version, String inheritedJdbcUrl) {
        return captureManaged(version.databaseType(), version.connectionConfigJson(), version.resourcePolicyJson(),
                inheritedJdbcUrl);
    }

    public CapturedConfiguration captureManaged(String databaseType, String connectionConfigJson,
            String resourcePolicyJson, String inheritedJdbcUrl) {
        ResolvedResourceLimits limits = resolveLimits(readObject(resourcePolicyJson));
        String jdbcUrl = inheritedJdbcUrl;
        if (jdbcUrl == null) {
            JsonNode connection = readObject(connectionConfigJson);
            requireCompleteConnection(connection);
            jdbcUrl = jdbcUrl(databaseType, requiredText(connection, "host"), requiredInt(connection, "port"),
                    requiredText(connection, "database"), requiredText(connection, "sslMode"));
        }
        target(databaseType, jdbcUrl);
        String snapshot = ExchangeJsonCanonicalizer.canonicalObject(snapshotJson("jdbcUrl", jdbcUrl, limits), "connectionSnapshot");
        return new CapturedConfiguration(false, snapshot, ExchangeContentDigest.sha256(snapshot), null);
    }

    public JdbcManagedCredentialPort.Target managedTarget(
            ExchangeDataSourceVersion version, SecretContext context, DataSourceConfigurationRevision revision) {
        requireBoundIdentity(version, context, revision);
        if (revision.currentReference() || isCurrentReference(version)) {
            throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        }
        Snapshot snapshot = readSnapshot(revision.connectionSnapshotJson(), version.databaseType());
        requireWithinCurrentLimits(snapshot.limits());
        if ((version.credentialMode() == CredentialMode.MANAGED || revision.legacyImportReference() != null)
                && !revision.configurationIdentityDigest().equals(
                ExchangeContentDigest.sha256(ExchangeJsonCanonicalizer.canonicalObject(
                        revision.connectionSnapshotJson(), "connectionSnapshot")))) {
            throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_INVALID");
        }
        return target(version.databaseType(), snapshot.jdbcUrl());
    }

    ResolvedResourceLimits managedLimits(ExchangeDataSourceVersion version, DataSourceConfigurationRevision revision) {
        return readSnapshot(revision.connectionSnapshotJson(), version.databaseType()).limits();
    }

    public String managedJdbcUrl(ExchangeDataSourceVersion version, DataSourceConfigurationRevision revision) {
        return readSnapshot(revision.connectionSnapshotJson(), version.databaseType()).jdbcUrl();
    }

    ResolvedJdbcConnectionProperties resolveManaged(ExchangeDataSourceVersion version, SecretContext context,
            DataSourceConfigurationRevision revision, String username, char[] password) {
        managedTarget(version, context, revision);
        Snapshot snapshot = readSnapshot(revision.connectionSnapshotJson(), version.databaseType());
        if (version.credentialMode() != CredentialMode.MANAGED && revision.legacyImportReference() == null
                && !matchesSnapshotDigest(revision, username)) {
            throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_INVALID");
        }
        return new ResolvedJdbcConnectionProperties(snapshot.jdbcUrl(), username, password, snapshot.limits());
    }

    public JdbcManagedCredentialPort.Target snapshotTarget(String databaseType, String snapshotJson) {
        var snapshot = readSnapshot(snapshotJson, databaseType);
        return target(databaseType, snapshot.jdbcUrl());
    }

    private static JdbcManagedCredentialPort.Target target(String type, String url) {
        try {
            if (!JdbcDatabaseStrategies.typeFromUrl(url).equals(type)) throw invalidConfiguration();
            int authority = url.indexOf("://");
            if (authority < 0) throw invalidConfiguration();
            URI parsed = URI.create("jdbc-target" + url.substring(authority));
            String path = parsed.getRawPath();
            if (parsed.getHost() == null || !HOST.matcher(parsed.getHost()).matches()
                    || parsed.getPort() < 1 || parsed.getPort() > 65535 || parsed.getRawUserInfo() != null
                    || parsed.getRawFragment() != null || path == null || !path.matches("/(?:[A-Za-z0-9._~-]|%[0-9A-F]{2})+")) {
                throw invalidConfiguration();
            }
            String database = path.substring(1);
            String host = parsed.getHost();
            var strategy = JdbcDatabaseStrategies.require(type);
            for (String tls : Set.of("DISABLE", "ALLOW", "PREFER", "REQUIRE", "VERIFY_CA", "VERIFY_FULL")) {
                try {
                    if (url.equals(strategy.jdbcUrl(host, parsed.getPort(), database, tls))) {
                        return new JdbcManagedCredentialPort.Target(type, host.toLowerCase(Locale.ROOT),
                                parsed.getPort(), database, tls);
                    }
                } catch (IllegalArgumentException unsupported) {
                    // Only the owning driver strategy can authorize a supported transport.
                }
            }
            throw invalidConfiguration();
        } catch (IllegalArgumentException invalid) {
            throw invalidConfiguration();
        }
    }

    private ResolvedJdbcConnectionProperties resolveCurrentBound(
            ExchangeDataSourceVersion version,
            SecretContext context,
            DataSourceConfigurationRevision revision
    ) {
        try (ResolvedJdbcConnectionProperties live = resolve(version, context)) {
            ResolvedResourceLimits limits;
            boolean matches;
            try {
                var json = readObject(revision.connectionSnapshotJson());
                if (json.has("configRef")) {
                    requireSnapshotFields(json, "configRef");
                    limits = snapshotLimits(json);
                    String canonical = ExchangeJsonCanonicalizer.canonicalObject(
                            revision.connectionSnapshotJson(), "connectionSnapshot");
                    matches = version.configRef().equals(requiredText(json, "configRef"))
                            && revision.configurationIdentityDigest().equals(
                                    ExchangeContentDigest.sha256(canonical, live.jdbcUrl(), live.username()));
                } else {
                    // Historical revisions retain their published endpoint, limits and digest.
                    var snapshot = readSnapshot(revision.connectionSnapshotJson(), version.databaseType());
                    limits = snapshot.limits();
                    matches = snapshot.jdbcUrl().equals(live.jdbcUrl()) && matchesSnapshotDigest(revision, live.username());
                }
            } catch (ExchangeDataSourceConfigurationException | DataSourceConfigurationRevisionException | IllegalArgumentException invalid) {
                throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_DRIFT");
            }
            if (!matches) throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_DRIFT");
            requireWithinCurrentLimits(limits);
            char[] password = live.passwordCopy();
            try {
                return new ResolvedJdbcConnectionProperties(live.jdbcUrl(), live.username(), password, limits);
            } finally {
                Arrays.fill(password, '\0');
            }
        }
    }

    public ResolvedJdbcConnectionProperties resolveBound(
            ExchangeDataSourceVersion version,
            SecretContext context,
            DataSourceConfigurationRevision revision
    ) {
        requireBoundIdentity(version, context, revision);
        requireLocalMaterial(version);
        if (revision.currentReference() != isCurrentReference(version)) {
            throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        }
        if (revision.currentReference()) return resolveCurrentBound(version, context, revision);
        Snapshot snapshot = readSnapshot(revision.connectionSnapshotJson(), version.databaseType());
        requireWithinCurrentLimits(snapshot.limits());
        try (SecretPlaintext plaintext = secretCipher.decrypt(revision.secret(), context)) {
            if (!plaintext.sensitiveProperties().isEmpty()
                    || !matchesSnapshotDigest(revision, plaintext.username())) {
                throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_INVALID");
            }
            char[] password = plaintext.passwordCopy();
            try {
                return new ResolvedJdbcConnectionProperties(
                        snapshot.jdbcUrl(), plaintext.username(), password, snapshot.limits()
                );
            } finally {
                Arrays.fill(password, '\0');
            }
        }
    }

    private static void requireBoundIdentity(ExchangeDataSourceVersion version, SecretContext context,
            DataSourceConfigurationRevision revision) {
        Objects.requireNonNull(revision, "revision must not be null");
        validateIdentity(version, context);
        if (!revision.owner().equals(context.owner()) || !revision.dataSourceId().equals(context.dataSourceId())
                || !revision.dataSourceVersionId().equals(context.versionId())
                || !revision.dataSourceVersionDigest().equals(version.contentDigest())) {
            throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_SCOPE_MISMATCH");
        }
        if (revision.revoked()) throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_REVOKED");
    }

    private ResolvedJdbcConnectionProperties resolveConfigReference(
            ExchangeDataSourceVersion version,
            JsonNode connection,
            ResolvedResourceLimits limits
    ) {
        if (!connection.isEmpty()) {
            throw invalidConfiguration();
        }
        String configRef = version.configRef();
        if (!configRef.startsWith(CONFIG_REF_PREFIX)) {
            throw invalidConfiguration();
        }
        String sourceName = configRef.substring(CONFIG_REF_PREFIX.length());
        if (!SOURCE_NAME.matcher(sourceName).matches()) {
            throw invalidConfiguration();
        }
        if ("current".equals(sourceName)) {
            if (!isCurrentReference(version) || currentApplicationConnection == null) {
                throw invalidConfiguration();
            }
            return resolveCurrentApplicationSource(limits);
        }
        if (!allowLegacyMaterial) throw invalidConfiguration();
        DataExchangeProperties.Source source = properties.getSources().get(sourceName);
        if (source == null || !source.getDatabaseType().equals(version.databaseType())) {
            throw invalidConfiguration();
        }
        return resolveNamedSource(source, limits);
    }

    public static boolean isCurrentReference(ExchangeDataSourceVersion version) {
        return version.isCurrentApplicationReference();
    }

    private String snapshotJson(String connectionField, String connectionValue, ResolvedResourceLimits limits) {
        try {
            var root = objectMapper.createObjectNode();
            root.put(connectionField, connectionValue);
            root.put("maxPoolSize", limits.maxPoolSize());
            root.put("connectionTimeoutMillis", limits.connectionTimeoutMillis());
            root.put("statementTimeoutMillis", limits.statementTimeoutMillis());
            root.put("lockTimeoutMillis", limits.lockTimeoutMillis());
            root.put("fetchSize", limits.fetchSize());
            return objectMapper.writeValueAsString(root);
        } catch (JacksonException exception) {
            throw revisionFailure("DATA_SOURCE_CONFIG_SNAPSHOT_FAILED");
        }
    }

    private boolean matchesSnapshotDigest(
            DataSourceConfigurationRevision revision,
            String username
    ) {
        String canonical = ExchangeJsonCanonicalizer.canonicalObject(
                revision.connectionSnapshotJson(), "connectionSnapshot"
        );
        return revision.configurationIdentityDigest().equals(ExchangeContentDigest.sha256(canonical, username));
    }

    private Snapshot readSnapshot(String json, String databaseType) {
        JsonNode root;
        try {
            root = readObject(json);
        } catch (ExchangeDataSourceConfigurationException invalidSnapshot) {
            throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_INVALID");
        }
        requireSnapshotFields(root, "jdbcUrl");
        try {
            String jdbcUrl = requiredText(root, "jdbcUrl");
            String lowerUrl = jdbcUrl.toLowerCase(Locale.ROOT);
            if (!JdbcDatabaseStrategies.typeFromUrl(jdbcUrl).equals(databaseType)
                    || lowerUrl.matches(".*[?&](user|password)=.*")) {
                throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_INVALID");
            }
            return new Snapshot(jdbcUrl, snapshotLimits(root));
        } catch (ExchangeDataSourceConfigurationException | IllegalArgumentException exception) {
            throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_INVALID");
        }
    }

    private static void requireSnapshotFields(JsonNode root, String connectionField) {
        Set<String> expected = Set.of(connectionField, "maxPoolSize", "connectionTimeoutMillis",
                "statementTimeoutMillis", "lockTimeoutMillis", "fetchSize");
        if (root.size() != expected.size()
                || root.propertyNames().stream().anyMatch(name -> !expected.contains(name))) {
            throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_INVALID");
        }
    }

    private static ResolvedResourceLimits snapshotLimits(JsonNode root) {
        return new ResolvedResourceLimits(requiredInt(root, "maxPoolSize"),
                requiredInt(root, "connectionTimeoutMillis"), requiredInt(root, "statementTimeoutMillis"),
                requiredInt(root, "lockTimeoutMillis"), requiredInt(root, "fetchSize"));
    }

    private void requireWithinCurrentLimits(ResolvedResourceLimits captured) {
        DataExchangeProperties.Limits current = properties.getLimits();
        if (captured.maxPoolSize() > current.getMaxPoolSize()
                || captured.connectionTimeoutMillis() > current.getConnectionTimeoutMillis()
                || captured.statementTimeoutMillis() > current.getStatementTimeoutMillis()
                || captured.lockTimeoutMillis() > current.getLockTimeoutMillis()
                || captured.fetchSize() > current.getFetchSize()) {
            throw revisionFailure("DATA_SOURCE_CONFIG_REVISION_LIMIT_EXCEEDED");
        }
    }

    private ResolvedJdbcConnectionProperties resolveNamedSource(
            DataExchangeProperties.Source source,
            ResolvedResourceLimits limits
    ) {
        char[] password = source.passwordCopy();
        try {
            return resolved(
                    source.getDatabaseType(),
                    source.getHost(),
                    source.getPort(),
                    source.getDatabase(),
                    source.getSslMode(),
                    source.getUsername(),
                    password,
                    limits
            );
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private ResolvedJdbcConnectionProperties resolveCurrentApplicationSource(
            ResolvedResourceLimits limits
    ) {
        char[] password = currentApplicationConnection.passwordCopy();
        try {
            return new ResolvedJdbcConnectionProperties(
                    currentApplicationConnection.jdbcUrl(),
                    currentApplicationConnection.username(),
                    password,
                    limits
            );
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private ResolvedJdbcConnectionProperties resolveEncrypted(
            ExchangeDataSourceVersion version,
            SecretContext context,
            JsonNode connection,
            ResolvedResourceLimits limits
    ) {
        requireCompleteConnection(connection);
        EncryptedCredentialEnvelope envelope = version.credentialEnvelope();
        EncryptedSecret encrypted = new EncryptedSecret(
                envelope.ciphertext(),
                envelope.iv(),
                envelope.keyVersion()
        );
        try (SecretPlaintext plaintext = secretCipher.decrypt(encrypted, context)) {
            if (!plaintext.sensitiveProperties().isEmpty()) {
                throw invalidConfiguration();
            }
            char[] password = plaintext.passwordCopy();
            try {
                return resolved(
                        version.databaseType(),
                        requiredText(connection, "host"),
                        requiredInt(connection, "port"),
                        requiredText(connection, "database"),
                        requiredText(connection, "sslMode"),
                        plaintext.username(),
                        password,
                        limits
                );
            } finally {
                Arrays.fill(password, '\0');
            }
        }
    }

    private ResolvedJdbcConnectionProperties resolved(
            String databaseType,
            String host,
            int port,
            String database,
            String sslMode,
            String username,
            char[] password,
            ResolvedResourceLimits limits
    ) {
        if (username == null || username.isBlank()) throw invalidConfiguration();
        return new ResolvedJdbcConnectionProperties(jdbcUrl(databaseType, host, port, database, sslMode),
                username, password, limits);
    }

    private static String jdbcUrl(String databaseType, String host, int port, String database, String sslMode) {
        if (host == null || !HOST.matcher(host).matches() || port < 1 || port > 65_535
                || database == null || database.isBlank()) {
            throw invalidConfiguration();
        }
        try {
            return JdbcDatabaseStrategies.require(databaseType).jdbcUrl(host, port, encodePathSegment(database), sslMode);
        } catch (IllegalArgumentException | NullPointerException failure) {
            throw invalidConfiguration();
        }
    }

    private ResolvedResourceLimits resolveLimits(JsonNode policy) {
        DataExchangeProperties.Limits limits = properties.getLimits();
        return new ResolvedResourceLimits(
                clamp(policy, "maxPoolSize", limits.getMaxPoolSize()),
                clamp(policy, "connectionTimeout", limits.getConnectionTimeoutMillis()),
                clamp(policy, "statementTimeout", limits.getStatementTimeoutMillis()),
                clamp(policy, "lockTimeout", limits.getLockTimeoutMillis()),
                clamp(policy, "fetchSize", limits.getFetchSize())
        );
    }

    private static int clamp(JsonNode policy, String name, int maximum) {
        JsonNode value = policy.get(name);
        if (value == null) {
            return maximum;
        }
        if (!value.canConvertToInt() || value.intValue() <= 0) {
            throw invalidConfiguration();
        }
        return Math.min(value.intValue(), maximum);
    }

    private static void validateIdentity(ExchangeDataSourceVersion version, SecretContext context) {
        if (!version.dataSourceId().equals(context.dataSourceId())
                || !version.versionId().equals(context.versionId())) {
            throw invalidConfiguration();
        }
    }

    private JsonNode readObject(String json) {
        try {
            JsonNode root = objectMapper.readTree(json);
            if (!root.isObject()) {
                throw invalidConfiguration();
            }
            return root;
        } catch (JacksonException exception) {
            throw invalidConfiguration();
        }
    }

    private static void requireCompleteConnection(JsonNode connection) {
        if (connection.size() != CONNECTION_KEYS.size()) {
            throw invalidConfiguration();
        }
        connection.propertyNames().iterator().forEachRemaining(name -> {
            if (!CONNECTION_KEYS.contains(name)) {
                throw invalidConfiguration();
            }
        });
    }

    private static String requiredText(JsonNode object, String name) {
        JsonNode value = object.get(name);
        if (value == null || !value.isTextual() || value.textValue().isBlank()) {
            throw invalidConfiguration();
        }
        return value.textValue();
    }

    private static int requiredInt(JsonNode object, String name) {
        JsonNode value = object.get(name);
        if (value == null || !value.canConvertToInt()) {
            throw invalidConfiguration();
        }
        return value.intValue();
    }

    private static String encodePathSegment(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        try {
            StringBuilder encoded = new StringBuilder(bytes.length);
            for (byte element : bytes) {
                int unsigned = element & 0xff;
                if ((unsigned >= 'a' && unsigned <= 'z')
                        || (unsigned >= 'A' && unsigned <= 'Z')
                        || (unsigned >= '0' && unsigned <= '9')
                        || unsigned == '-' || unsigned == '.' || unsigned == '_' || unsigned == '~') {
                    encoded.append((char) unsigned);
                } else {
                    encoded.append('%');
                    encoded.append(HEX[unsigned >>> 4]);
                    encoded.append(HEX[unsigned & 0x0f]);
                }
            }
            return encoded.toString();
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    private static ExchangeDataSourceConfigurationException invalidConfiguration() {
        return new ExchangeDataSourceConfigurationException();
    }

    private static DataSourceConfigurationRevisionException revisionFailure(String code) {
        return new DataSourceConfigurationRevisionException(code);
    }

    private record Snapshot(String jdbcUrl, ResolvedResourceLimits limits) {
    }
}
