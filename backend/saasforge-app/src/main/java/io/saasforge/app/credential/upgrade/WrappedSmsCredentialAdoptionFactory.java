package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding;
import io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialCutover;
import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialConsumerRef;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.notification.adapter.channel.sms.aliyun.AliyunWrappedSmsProperties;
import io.saasforge.notification.port.sms.aliyun.AliyunWrappedSmsRoute;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.PURPOSE;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.SCHEME;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.TYPE;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.consumer;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.policy;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialBinding.scope;
import static io.saasforge.app.credential.wrappedsms.WrappedSmsCredentialCutover.LEGACY_PREFIX;

public final class WrappedSmsCredentialAdoptionFactory implements CredentialAdoptionSource.Factory {
    private static final int MAX_BYTES = 64 * 1024;
    private static final tools.jackson.databind.ObjectMapper JSON = io.saasforge.common.json.JsonContractSupport.strictMapper();

    @Override public String batchCode() { return WrappedSmsCredentialCutover.BATCH; }

    @Override public CredentialAdoptionSource create(Function<String, String> environment) {
        return new Source(environment, new ThreadLocal<>());
    }

    record MaterialReference(String environmentVariable, String file) {
        MaterialReference {
            if ((environmentVariable == null) == (file == null)
                    || environmentVariable != null && !environmentVariable.matches("[A-Z][A-Z0-9_]{0,127}")
                    || file != null && !Path.of(file).isAbsolute()) throw failure("WRAPPED_SMS_LEGACY_REFERENCE_INVALID");
        }

        boolean available(Function<String, String> environment) {
            return environmentVariable != null ? hasText(environment.apply(environmentVariable))
                    : Files.isRegularFile(Path.of(file)) && Files.isReadable(Path.of(file));
        }

        String read(Function<String, String> environment) throws IOException {
            if (environmentVariable != null) {
                String value = environment.apply(environmentVariable);
                if (!hasText(value) || value.length() > MAX_BYTES) throw failure("WRAPPED_SMS_LEGACY_MATERIAL_UNAVAILABLE");
                return value;
            }
            byte[] bytes = readBounded(Path.of(file));
            try {
                return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString()
                        .replaceFirst("\\r?\\n\\z", "");
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    record LegacyDeployment(Boolean enabled, String providerCode, String endpoint, String apiCode,
            String requestTimeout, Boolean globalEnabled, String globalProviderCode, String globalEndpoint, String globalApiCode,
            String globalFrom, String globalSmsType, String globalRegion, String globalEndpointOverride,
            Long globalValidityPeriod, String globalChannelId, MaterialReference token) {

        List<AliyunWrappedSmsRoute> routes() {
            if (enabled == null || enabled && globalEnabled == null) throw failure("WRAPPED_SMS_LEGACY_INVENTORY_INVALID");
            if (!enabled) return List.of();
            var properties = new AliyunWrappedSmsProperties();
            properties.setEnabled(true);
            properties.setProviderCode(providerCode);
            properties.setEndpoint(endpoint);
            properties.setApiCode(apiCode);
            properties.setRequestTimeout(DurationStyle.detectAndParse(requestTimeout));
            properties.setGlobalEnabled(globalEnabled);
            properties.setGlobalProviderCode(globalProviderCode);
            properties.setGlobalEndpoint(globalEndpoint);
            properties.setGlobalApiCode(globalApiCode);
            properties.setGlobalFrom(globalFrom);
            properties.setGlobalSmsType(globalSmsType);
            properties.setGlobalRegion(globalRegion);
            properties.setGlobalEndpointOverride(globalEndpointOverride);
            properties.setGlobalValidityPeriod(globalValidityPeriod);
            properties.setGlobalChannelId(globalChannelId);
            return WrappedSmsCredentialBinding.routes(properties);
        }
    }

    private record Candidate(AliyunWrappedSmsRoute route, CredentialAdoptionSource.Authorization authorization) { }

    private record Inventory(List<Candidate> candidates, MaterialReference token) { }

    private record Source(Function<String, String> environment, ThreadLocal<Inventory> frozen) implements CredentialAdoptionSource {
        @Override public String batchCode() { return WrappedSmsCredentialCutover.BATCH; }
        @Override public String stageVersion() { return WrappedSmsCredentialCutover.STAGE; }

        @Override
        public List<InventoryItem> inventory(JdbcTemplate jdbc) {
            Inventory inventory = inventory();
            if (TransactionSynchronizationManager.isSynchronizationActive()
                    && !TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
                frozen.set(inventory);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) { frozen.remove(); }
                });
            }
            boolean available = inventory.token() != null && inventory.token().available(environment);
            return inventory.candidates().stream().map(candidate -> new InventoryItem(candidate.authorization(), available)).toList();
        }

        @Override
        public void lockInventory(JdbcTemplate jdbc) {
            jdbc.execute("""
                    lock table async_job, message_request, message_delivery, message_template, message_channel_account,
                        notification_wrapped_sms_credential_binding in share row exclusive mode
                    """);
        }

        @Override
        public boolean quiescent(JdbcTemplate jdbc) {
            var inventory = frozen.get();
            if (inventory == null) inventory = inventory();
            return WrappedSmsCredentialCutover.quiescent(jdbc, !inventory.candidates().isEmpty(),
                    inventory.candidates().size() == 2);
        }

        @Override
        public CredentialMaterial readMaterial(JdbcTemplate jdbc, Authorization authorization) {
            candidate(authorization);
            try {
                return new CredentialMaterial.ApiKey(frozen.get().token().read(environment));
            } catch (IOException | RuntimeException invalid) {
                throw failure("WRAPPED_SMS_LEGACY_MATERIAL_UNAVAILABLE");
            }
        }

        @Override
        public CredentialConsumerRef consumer(JdbcTemplate jdbc, Authorization authorization) {
            return WrappedSmsCredentialBinding.consumer(candidate(authorization).route());
        }

        @Override
        public void attachBinding(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var route = candidate(authorization).route();
            if (!WrappedSmsCredentialBinding.matches(route, binding)) throw failure("WRAPPED_SMS_LEGACY_BINDING_MISMATCH");
            new WrappedSmsCredentialBinding(jdbc).insert(route, binding);
        }

        @Override
        public boolean bindingMatches(JdbcTemplate jdbc, Authorization authorization, CredentialBinding binding) {
            var route = candidate(authorization).route();
            return WrappedSmsCredentialBinding.matches(route, binding)
                    && new WrappedSmsCredentialBinding(jdbc).find(route).filter(binding.id()::equals).isPresent();
        }

        @Override
        public boolean retireStagedBinding(JdbcTemplate jdbc, SourceCoordinate source, CredentialBinding binding) {
            return source.owner().equals(binding.scope()) && source.owner().equals(binding.consumerScope())
                    && source.resourceId().equals(binding.consumer().id()) && TYPE.equals(binding.consumer().type())
                    && PURPOSE.equals(binding.purpose()) && SCHEME == binding.scheme()
                    && new WrappedSmsCredentialBinding(jdbc).remove(binding);
        }

        private Candidate candidate(Authorization authorization) {
            var inventory = frozen.get();
            if (inventory == null) throw failure("WRAPPED_SMS_LEGACY_INVENTORY_UNFENCED");
            return inventory.candidates().stream().filter(value -> value.authorization().equals(authorization)).findFirst()
                    .orElseThrow(() -> failure("WRAPPED_SMS_LEGACY_INVENTORY_UNFENCED"));
        }

        private Inventory inventory() {
            try {
                var deployment = deployment();
                var reference = deployment.token();
                MaterialOrigin origin = reference != null && reference.file() != null
                        ? MaterialOrigin.CONTROLLED_FILE : MaterialOrigin.DEPLOYMENT_VARIABLE;
                List<Candidate> candidates = deployment.routes().stream().map(route -> {
                    var owner = scope(route);
                    String revision = "v1-" + Sha256Digests.framed(route.policyDigest(), Objects.toString(reference, ""));
                    var authorization = new Authorization(new SourceCoordinate(TYPE, owner, route.id(), null, null, revision),
                            origin, owner, new BindingPlan(owner, TYPE, PURPOSE, policy(route), SCHEME, 1, false));
                    return new Candidate(route, authorization);
                }).toList();
                return new Inventory(candidates, reference);
            } catch (IOException | RuntimeException invalid) {
                throw failure("WRAPPED_SMS_LEGACY_INVENTORY_UNAVAILABLE");
            }
        }

        private LegacyDeployment deployment() throws IOException {
            String inventory = environment.apply(WrappedSmsCredentialCutover.INVENTORY);
            if (hasText(inventory)) {
                byte[] bytes = readBounded(Path.of(inventory));
                try {
                    return JSON.readValue(bytes, LegacyDeployment.class);
                } finally {
                    Arrays.fill(bytes, (byte) 0);
                }
            }
            if (!flag("ENABLED", null)) {
                return new LegacyDeployment(false, null, null, null, null, false, null, null, null, null,
                        null, null, null, null, null, null);
            }
            String validity = value("GLOBAL_VALIDITY_PERIOD", null);
            // Legacy deployment values must be supplied by the environment or inventory.
            return new LegacyDeployment(true, value("PROVIDER_CODE", "aliyun-wrapper-sms"),
                    value("ENDPOINT", null), value("API_CODE", null),
                    value("REQUEST_TIMEOUT", "10s"), flag("GLOBAL_ENABLED", false), value("GLOBAL_PROVIDER_CODE", "aliyun-global-sms"),
                    value("GLOBAL_ENDPOINT", null), value("GLOBAL_API_CODE", null), value("GLOBAL_FROM", null), value("GLOBAL_SMS_TYPE", "NOTIFY"),
                    value("GLOBAL_REGION", "ap-southeast-5"),
                    value("GLOBAL_ENDPOINT_OVERRIDE", "dysmsapi.ap-southeast-5.aliyuncs.com"),
                    validity == null ? null : Long.valueOf(validity), value("GLOBAL_CHANNEL_ID", null), tokenReference());
        }

        private MaterialReference tokenReference() {
            // Refuse contradictory effective deployment sources before selecting the exact reference.
            value("TOKEN", null);
            String direct = "SAASFORGE_" + LEGACY_PREFIX + "TOKEN";
            return new MaterialReference(hasText(environment.apply(direct)) ? direct : LEGACY_PREFIX + "TOKEN", null);
        }

        private boolean flag(String name, Boolean fallback) {
            String value = value(name, fallback == null ? null : fallback.toString());
            if ("true".equalsIgnoreCase(value)) return true;
            if ("false".equalsIgnoreCase(value)) return false;
            throw failure("WRAPPED_SMS_LEGACY_INVENTORY_INVALID");
        }

        private String value(String name, String fallback) {
            String direct = environment.apply("SAASFORGE_" + LEGACY_PREFIX + name);
            String placeholder = environment.apply(LEGACY_PREFIX + name);
            if (hasText(direct) && hasText(placeholder) && !direct.equals(placeholder)) {
                throw failure("WRAPPED_SMS_LEGACY_INVENTORY_AMBIGUOUS");
            }
            return hasText(direct) ? direct : hasText(placeholder) ? placeholder : fallback;
        }
    }

    private static boolean hasText(String value) { return value != null && !value.isBlank(); }

    private static byte[] readBounded(Path path) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                Arrays.fill(bytes, (byte) 0);
                throw failure("WRAPPED_SMS_LEGACY_FILE_TOO_LARGE");
            }
            return bytes;
        }
    }

}
