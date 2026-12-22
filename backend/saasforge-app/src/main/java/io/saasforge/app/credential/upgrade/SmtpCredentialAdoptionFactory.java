package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.upgrade.CredentialAdoptionSource.Authorization;
import io.saasforge.app.credential.smtp.SmtpCredentialCutover;
import io.saasforge.app.credential.smtp.SmtpCredentialPolicy;
import io.saasforge.app.credential.smtp.SmtpCredentialSlots;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.notification.adapter.channel.email.EmailChannelProperties;
import io.saasforge.notification.adapter.channel.email.SmtpConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.PURPOSE;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.SCHEME;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.TYPE;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.consumer;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.policy;
import static io.saasforge.app.credential.smtp.SmtpCredentialPolicy.scope;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.digest;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** Reads the deployment's legacy server independently of the operator's approval manifest. */
public final class SmtpCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    private static final String PREFIX = "NOTIFICATION_EMAIL_";
    private static final String HISTORICAL_YAML_USERNAME = "notification@saasforge.example";
    private static final long LEGACY_CONNECTION_ID = 2026110917000001L;
    private static final int MAX_BYTES = 64 * 1024;
    private static final JsonMapper JSON = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();

    @Override public String batchCode() { return SmtpCredentialCutover.BATCH; }

    @Override
    public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, new ThreadLocal<>());
    }

    record Reference(String environmentVariable, String file) {
        Reference {
            environmentVariable = hasText(environmentVariable) ? environmentVariable : null;
            file = hasText(file) ? file : null;
            if ((environmentVariable == null) == (file == null)
                    || environmentVariable != null && !environmentVariable.matches("[A-Z][A-Z0-9_]{0,127}")
                    || file != null && !Path.of(file).isAbsolute()) throw failure("SMTP_LEGACY_MATERIAL_REFERENCE_INVALID");
        }

        boolean available(Function<String, String> environment) {
            if (environmentVariable != null) return hasText(environment.apply(environmentVariable));
            return Files.isRegularFile(Path.of(file)) && Files.isReadable(Path.of(file));
        }

        String read(Function<String, String> environment) throws IOException {
            if (environmentVariable != null) {
                String value = environment.apply(environmentVariable);
                if (!hasText(value) || value.length() > MAX_BYTES) throw failure("SMTP_LEGACY_MATERIAL_UNAVAILABLE");
                return value;
            }
            byte[] bytes = readBounded(Path.of(file));
            try {
                String value = StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
                return value.replaceFirst("\\r?\\n\\z", "");
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    record LegacyDeployment(Boolean enabled, String providerCode, String host, Integer port, Boolean sslEnabled,
            Boolean startTlsEnabled, Boolean authEnabled, Reference username, Reference password) {
        SmtpConnection connection() {
            var properties = new EmailChannelProperties();
            properties.setOwnerScope(MetadataScope.GLOBAL);
            properties.setConnectionId(LEGACY_CONNECTION_ID);
            properties.setProviderCode(providerCode);
            properties.setHost(host);
            properties.setPort(Objects.requireNonNull(port));
            properties.setSslEnabled(Objects.requireNonNull(sslEnabled));
            properties.setStartTlsEnabled(Objects.requireNonNull(startTlsEnabled));
            return SmtpConnection.from(properties);
        }
    }

    private record Candidate(Authorization authorization, SmtpConnection connection, LegacyDeployment deployment,
            boolean historicalYamlUsername) { }

    private record Source(Function<String, String> environment, ThreadLocal<Candidate> frozen) implements CredentialAdoptionSource {
        @Override public String batchCode() { return SmtpCredentialCutover.BATCH; }
        @Override public String stageVersion() { return SmtpCredentialCutover.STAGE; }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            var deployment = deployment();
            if (deployment.enabled() == null || deployment.enabled() && deployment.authEnabled() == null) {
                throw failure("SMTP_LEGACY_INVENTORY_INVALID");
            }
            if (!deployment.enabled()) {
                if (SmtpCredentialCutover.eligibleDelivery(jdbc)) throw failure("SMTP_LEGACY_ELIGIBLE_CONNECTION_MISSING");
                return List.of();
            }
            if (!deployment.authEnabled()) return List.of();
            var connection = deployment.connection();
            if (Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists (select 1 from message_delivery d left join message_request r
                        on r.id=d.request_id and r.tenant_id=d.tenant_id
                        left join message_channel_account a on a.id=d.channel_account_id and a.tenant_id=d.tenant_id
                            and a.app_id=r.source_app_id and a.channel='EMAIL' and a.status='ENABLED'
                        where d.channel='EMAIL' and d.status in ('PENDING','RETRYING','SENDING')
                            and (r.id is null or d.provider_code is not null and d.provider_code<>?
                                or d.channel_account_id is not null and (a.id is null or a.provider_code<>?)))
                    """, Boolean.class, connection.providerCode(), connection.providerCode()))) {
                throw failure("SMTP_LEGACY_ELIGIBLE_CONNECTION_MISMATCH");
            }
            var owner = scope(connection);
            boolean historicalYamlUsername = !hasText(environment.apply(SmtpCredentialCutover.INVENTORY))
                    && deployment.username() != null && deployment.username().file() == null
                    && environment.apply(PREFIX + "USERNAME") == null
                    && environment.apply("SAASFORGE_" + PREFIX + "USERNAME") == null;
            var references = List.of(historicalYamlUsername ? "HISTORICAL_APPLICATION_YAML_DEFAULT"
                    : Objects.toString(deployment.username(), ""), Objects.toString(deployment.password(), ""));
            String revision = "v" + connection.revision() + "-" + digest(List.of(policy(connection), references));
            var origin = (deployment.username() != null && deployment.username().file() != null
                    || deployment.password() != null && deployment.password().file() != null)
                    ? MaterialOrigin.CONTROLLED_FILE : MaterialOrigin.DEPLOYMENT_VARIABLE;
            var authorization = new Authorization(new SourceCoordinate(TYPE, owner, connection.id(), null, null, revision),
                    origin, owner, new BindingPlan(owner, TYPE, PURPOSE, policy(connection), SCHEME, 1, true));
            if (TransactionSynchronizationManager.isSynchronizationActive()
                    && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                frozen.set(new Candidate(authorization, connection, deployment, historicalYamlUsername));
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { frozen.remove(); }
                });
            }
            return List.of(new InventoryItem(authorization, (historicalYamlUsername || available(deployment.username())) && available(deployment.password())));
        }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job, message_request, message_delivery, message_channel_account,
                        notification_smtp_credential_binding in share row exclusive mode
                    """);
        }

        @Override public boolean quiescent(JdbcTemplate jdbc) { return SmtpCredentialCutover.quiescent(jdbc); }

        @Override
        public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            var candidate = candidate(authorization);
            var deployment = candidate.deployment();
            try {
                String username = candidate.historicalYamlUsername() ? HISTORICAL_YAML_USERNAME : deployment.username().read(environment);
                return new CredentialMaterial.UsernamePassword(username, deployment.password().read(environment));
            } catch (IOException | RuntimeException invalid) {
                throw failure("SMTP_LEGACY_MATERIAL_UNAVAILABLE");
            }
        }

        @Override public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return SmtpCredentialPolicy.consumer(candidate(authorization).connection());
        }

        @Override
        public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var connection = candidate(authorization).connection();
            if (!SmtpCredentialPolicy.matches(connection, binding)) throw failure("SMTP_LEGACY_BINDING_MISMATCH");
            new SmtpCredentialSlots(jdbc).insert(connection, binding);
        }

        @Override
        public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var connection = candidate(authorization).connection();
            return SmtpCredentialPolicy.matches(connection, binding)
                    && new SmtpCredentialSlots(jdbc).find(connection).filter(binding.id()::equals).isPresent();
        }

        @Override
        public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            return source.owner().equals(binding.scope()) && source.owner().equals(binding.consumerScope())
                    && source.resourceId().equals(binding.consumer().id()) && TYPE.equals(binding.consumer().type())
                    && PURPOSE.equals(binding.purpose()) && new SmtpCredentialSlots(jdbc).remove(binding);
        }

        @Override
        public void finishCutover(JdbcTemplate jdbc) {
            var current = frozen.get();
            if (current == null) throw failure("SMTP_LEGACY_INVENTORY_UNFENCED");
            var connection = current.connection();
            jdbc.update("""
                    update message_delivery set smtp_connection_id=?,smtp_connection_revision=?,smtp_policy_digest=?
                    where channel='EMAIL' and status in ('PENDING','RETRYING') and smtp_connection_id is null
                    """, connection.id(), connection.revision(), policy(connection).securityConfigurationDigest());
        }

        private Candidate candidate(Authorization authorization) {
            var candidate = frozen.get();
            if (candidate == null || !candidate.authorization().equals(authorization)) throw failure("SMTP_LEGACY_INVENTORY_UNFENCED");
            return candidate;
        }

        private LegacyDeployment deployment() {
            String inventory = environment.apply(SmtpCredentialCutover.INVENTORY);
            try {
                if (hasText(inventory)) {
                    byte[] bytes = readBounded(Path.of(inventory));
                    try {
                        return JSON.readValue(bytes, LegacyDeployment.class);
                    } finally {
                        Arrays.fill(bytes, (byte) 0);
                    }
                }
                var defaults = new EmailChannelProperties();
                boolean enabled = flag("ENABLED", null);
                if (!enabled) return new LegacyDeployment(false, null, null, null, null, null, null, null, null);
                return new LegacyDeployment(true, value("PROVIDER_CODE", defaults.getProviderCode()),
                        value("HOST", defaults.getHost()), Integer.valueOf(value("PORT", Integer.toString(defaults.getPort()))),
                        flag("SSL_ENABLED", true), flag("START_TLS_ENABLED", false), flag("AUTH_ENABLED", true),
                        reference("USERNAME"), reference("PASSWORD"));
            } catch (IOException | RuntimeException invalid) {
                throw failure("SMTP_LEGACY_INVENTORY_UNAVAILABLE");
            }
        }

        private Reference reference(String name) {
            String file = value(name + "_FILE", null);
            if (hasText(file)) {
                if (hasText(value(name, null))) throw failure("SMTP_LEGACY_MATERIAL_AMBIGUOUS");
                return new Reference(null, file);
            }
            return new Reference(hasText(environment.apply("SAASFORGE_" + PREFIX + name)) ? "SAASFORGE_" + PREFIX + name : PREFIX + name, null);
        }

        private boolean available(Reference reference) { return reference != null && reference.available(environment); }

        private boolean flag(String name, Boolean defaultValue) {
            String value = value(name, defaultValue == null ? null : defaultValue.toString());
            if ("true".equalsIgnoreCase(value)) return true;
            if ("false".equalsIgnoreCase(value)) return false;
            throw failure("SMTP_LEGACY_INVENTORY_INVALID");
        }

        private String value(String name, String fallback) {
            String direct = environment.apply("SAASFORGE_" + PREFIX + name);
            String placeholder = environment.apply(PREFIX + name);
            if (hasText(direct) && hasText(placeholder) && !direct.equals(placeholder)) throw failure("SMTP_LEGACY_INVENTORY_AMBIGUOUS");
            return hasText(direct) ? direct : hasText(placeholder) ? placeholder : fallback;
        }
    }

    private static boolean hasText(String value) { return value != null && !value.isBlank(); }

    private static byte[] readBounded(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] data = input.readNBytes(MAX_BYTES + 1);
            if (data.length > MAX_BYTES) {
                Arrays.fill(data, (byte) 0);
                throw failure("SMTP_LEGACY_FILE_TOO_LARGE");
            }
            return data;
        }
    }
}
