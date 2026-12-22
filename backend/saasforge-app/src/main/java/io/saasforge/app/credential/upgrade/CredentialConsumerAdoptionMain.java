package io.saasforge.app.credential.upgrade;

import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.MaintenanceProof;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Manifest;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Report;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.core.type.TypeReference;

import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.JSON;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

public final class CredentialConsumerAdoptionMain {
    private static final Set<String> OPTIONS = Set.of("--batch", "--manifest", "--execution-reference",
            "--maintenance-expires-at", "--attempt", "--supersedes");
    private static final int MAX_MANIFEST_BYTES = 8 * 1024 * 1024;

    private CredentialConsumerAdoptionMain() { }

    public static void main(String[] arguments) {
        int status = run(arguments, new CredentialAdoptionEnvironment(System.getenv()), System.out);
        if (status != 0) System.exit(status);
    }

    static int run(String[] arguments, Function<String, String> environment, PrintStream output) {
        return run(arguments, environment, output, ServiceLoader.load(CredentialAdoptionSource.Factory.class));
    }

    static int run(String[] arguments, Function<String, String> environment, PrintStream output,
            Iterable<CredentialAdoptionSource.Factory> factories) {
        try {
            if (arguments.length == 1 && "--help".equals(arguments[0])) {
                output.println("credential-upgrade.sh adopt <preflight|stage|restage|import|verify|cutover> --batch CODE --manifest PATH");
                output.println("Mutating phases also require --execution-reference credential-adoption:run-id --maintenance-expires-at UTC_INSTANT.");
                output.println("Import, verify and cutover require --attempt ID. Restage requires --supersedes ID.");
                output.println("credential-upgrade.sh adopt im-provider --execution-reference credential-adoption:run-id --maintenance-expires-at UTC_INSTANT");
                return 0;
            }
            if (arguments.length > 0 && "im-provider".equals(arguments[0])) {
                var options = options(arguments);
                if (!options.keySet().equals(Set.of("--execution-reference", "--maintenance-expires-at"))) {
                    throw failure("ADOPTION_ARGUMENT_INVALID");
                }
                var proof = maintenanceProof(options);
                var report = NativeImProviderCredentialAdoption.run(database(environment),
                        keys(environment.apply("SAASFORGE_CREDENTIAL_UPGRADE_NEW_KEYS")),
                        environment.apply("SAASFORGE_CREDENTIAL_UPGRADE_NEW_ACTIVE_VERSION"), Clock.systemUTC(),
                        MybatisPlusIdGenerator::nextId, proof);
                writeReport(report, output);
                return 0;
            }
            if (arguments.length < 1 || !arguments[0].matches("preflight|stage|restage|import|verify|cutover")) {
                throw failure("ADOPTION_COMMAND_REQUIRED");
            }
            var phase = Phase.valueOf(arguments[0].toUpperCase(Locale.ROOT));
            var options = options(arguments);
            String batch = options.get("--batch");
            if (batch == null || !batch.matches("[A-Z][A-Z0-9_]{0,63}$") || !options.containsKey("--manifest")) {
                throw failure("ADOPTION_ARGUMENT_INVALID");
            }
            var proof = phase == Phase.PREFLIGHT ? null : maintenanceProof(options);
            Long attemptId = attemptId(phase, options);
            var adapter = adapter(factories, environment, batch);
            var manifest = manifest(Path.of(options.get("--manifest")));
            var report = new CredentialConsumerAdoptionCommand(database(environment), adapter,
                    keys(environment.apply("SAASFORGE_CREDENTIAL_UPGRADE_NEW_KEYS")),
                    environment.apply("SAASFORGE_CREDENTIAL_UPGRADE_NEW_ACTIVE_VERSION"), Clock.systemUTC(),
                    MybatisPlusIdGenerator::nextId).run(phase, manifest, proof, attemptId);
            writeReport(report, output);
            return report.ready() ? 0 : 2;
        } catch (Throwable denied) {
            String code = denied instanceof java.util.ServiceConfigurationError ? "ADOPTION_ADAPTER_INVALID"
                    : CredentialConsumerAdoptionCommand.safeCode(denied);
            writeReport(CredentialConsumerAdoptionCommand.rejected(code), output);
            return 2;
        }
    }

    private static Map<String, String> options(String[] arguments) {
        var result = new HashMap<String, String>();
        for (int index = 1; index < arguments.length; index += 2) {
            String name = arguments[index];
            if (index + 1 >= arguments.length || !OPTIONS.contains(name)
                    || result.putIfAbsent(name, arguments[index + 1]) != null) {
                throw failure("ADOPTION_ARGUMENT_INVALID");
            }
        }
        return result;
    }

    private static Long attemptId(Phase phase, Map<String, String> options) {
        String expected = phase == Phase.RESTAGE ? "--supersedes" : "--attempt";
        String unexpected = phase == Phase.RESTAGE ? "--attempt" : "--supersedes";
        if (options.containsKey(unexpected) || !phase.requiresAttempt() && options.containsKey(expected)) {
            throw failure("ADOPTION_ARGUMENT_INVALID");
        }
        if (!phase.requiresAttempt()) return null;
        String value = options.get(expected);
        try {
            if (value != null && value.matches("[1-9][0-9]{0,18}")) return Long.valueOf(value);
        } catch (NumberFormatException invalid) {
            throw failure("ADOPTION_ATTEMPT_REQUIRED");
        }
        throw failure("ADOPTION_ATTEMPT_REQUIRED");
    }

    private static MaintenanceProof maintenanceProof(Map<String, String> options) {
        try {
            return new MaintenanceProof(options.get("--execution-reference"),
                    Instant.parse(options.get("--maintenance-expires-at")));
        } catch (RuntimeException invalid) {
            throw failure("MAINTENANCE_REQUIRED");
        }
    }

    private static CredentialAdoptionSource adapter(Iterable<CredentialAdoptionSource.Factory> factories,
            Function<String, String> environment, String batch) {
        CredentialAdoptionSource.Factory selected = null;
        for (var factory : factories) {
            if (!batch.equals(factory.batchCode())) continue;
            if (selected != null) throw failure("ADOPTION_DUPLICATE_ADAPTER");
            selected = factory;
        }
        if (selected == null) throw failure("ADOPTION_ADAPTER_REQUIRED");
        var adapter = selected.create(environment);
        if (adapter == null || !batch.equals(adapter.batchCode())) throw failure("ADOPTION_ADAPTER_INVALID");
        return adapter;
    }

    private static Manifest manifest(Path path) {
        try (InputStream input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_MANIFEST_BYTES + 1);
            try {
                if (bytes.length > MAX_MANIFEST_BYTES) throw failure("MANIFEST_TOO_LARGE");
                return JSON.readValue(bytes, Manifest.class);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (java.io.IOException | tools.jackson.core.JacksonException invalid) {
            throw failure("MANIFEST_INVALID");
        }
    }

    private static Map<String, String> keys(String value) {
        if (value == null || value.isBlank()) return Map.of();
        if (value.length() > 65536) throw failure("ADOPTION_KEYRING_INVALID");
        try {
            var tree = JSON.readTree(value);
            if (!tree.isObject()) throw failure("ADOPTION_KEYRING_INVALID");
            var keys = JSON.convertValue(tree, new TypeReference<Map<String, String>>() { });
            if (keys.size() > 100 || keys.keySet().stream().anyMatch(key -> !key.matches("[A-Za-z0-9._-]{1,64}"))) {
                throw failure("ADOPTION_KEYRING_INVALID");
            }
            return keys;
        } catch (tools.jackson.core.JacksonException invalid) {
            throw failure("ADOPTION_KEYRING_INVALID");
        }
    }

    private static String requiredEnvironment(Function<String, String> environment, String name) {
        String value = environment.apply(name);
        if (value == null || value.isBlank()) throw failure("ADOPTION_DATABASE_CONFIGURATION_REQUIRED");
        return value;
    }

    private static DriverManagerDataSource database(Function<String, String> environment) {
        String url = requiredEnvironment(environment, "SAASFORGE_CREDENTIAL_UPGRADE_JDBC_URL");
        if (!url.startsWith("jdbc:postgresql:")) throw failure("ADOPTION_POSTGRESQL_REQUIRED");
        return new DriverManagerDataSource(url,
                requiredEnvironment(environment, "SAASFORGE_CREDENTIAL_UPGRADE_USERNAME"),
                requiredEnvironment(environment, "SAASFORGE_CREDENTIAL_UPGRADE_PASSWORD"));
    }

    static void writeReport(Report report, PrintStream output) {
        output.println(JSON.writeValueAsString(report));
    }
}
