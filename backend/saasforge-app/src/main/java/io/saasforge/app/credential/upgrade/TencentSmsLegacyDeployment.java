package io.saasforge.app.credential.upgrade;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.JSON;
import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.failure;

/** A bounded operator export of the predecessor's effective Spring property sources, in actual precedence order. */
record TencentSmsLegacyDeployment(String deploymentRevision, List<PropertySource> propertySources) {
    static final String INPUT = "SAASFORGE_TENCENT_SMS_LEGACY_EFFECTIVE_INPUT";
    private static final String PREFIX = "saasforge.notification.sms.tencent";
    private static final String ID = PREFIX + ".secret-id";
    private static final String KEY = PREFIX + ".secret-key";
    private static final Set<String> SETTINGS = Set.of(PREFIX + ".enabled", PREFIX + ".provider-code", PREFIX + ".sdk-app-id",
            PREFIX + ".sign", PREFIX + ".sender-id");
    private static final Set<String> MATERIAL = Set.of(ID, KEY);

    TencentSmsLegacyDeployment {
        if (deploymentRevision == null || !deploymentRevision.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
                || propertySources == null || propertySources.isEmpty() || propertySources.size() > 32
                || !propertySources.stream().map(PropertySource::name).allMatch(new HashSet<>()::add)) {
            throw failure("TENCENT_SMS_LEGACY_DEPLOYMENT_INVALID");
        }
        propertySources = List.copyOf(propertySources);
    }

    static TencentSmsLegacyDeployment load(Function<String, String> environment) {
        try {
            byte[] bytes = readBounded(Path.of(environment.apply(INPUT)), 64 * 1024);
            try {
                return JSON.readValue(bytes, TencentSmsLegacyDeployment.class);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (IOException | RuntimeException invalid) {
            throw failure("TENCENT_SMS_LEGACY_DEPLOYMENT_INVALID");
        }
    }

    TencentCloudSmsProperties settings() {
        try {
            var sources = propertySources.stream()
                    .<ConfigurationPropertySource>map(source -> new MapConfigurationPropertySource(source.settings())).toList();
            var binder = new Binder(sources);
            String enabled = binder.bind(PREFIX + ".enabled", String.class).orElse("");
            if (!"true".equalsIgnoreCase(enabled) && !"false".equalsIgnoreCase(enabled)) {
                throw failure("TENCENT_SMS_LEGACY_DEPLOYMENT_INVALID");
            }
            return binder.bind(PREFIX, Bindable.of(TencentCloudSmsProperties.class)).get();
        } catch (RuntimeException invalid) {
            throw failure("TENCENT_SMS_LEGACY_DEPLOYMENT_INVALID");
        }
    }

    SelectedMaterial material() {
        return new SelectedMaterial(select(ID), select(KEY));
    }

    private MaterialCoordinate select(String key) {
        for (var source : propertySources) {
            var reference = source.material().get(key);
            if (reference != null) return new MaterialCoordinate(source.name(), reference);
        }
        return null;
    }

    private static byte[] readBounded(Path path, int limit) throws IOException {
        if (!path.isAbsolute() || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException();
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length <= limit) return bytes;
            Arrays.fill(bytes, (byte) 0);
            throw new IOException();
        }
    }

    record PropertySource(String name, Map<String, String> settings, Map<String, MaterialReference> material) {
        PropertySource {
            if (name == null || !name.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}") || settings == null || material == null
                    || !SETTINGS.containsAll(settings.keySet()) || !MATERIAL.containsAll(material.keySet())
                    || settings.values().stream().anyMatch(value -> value == null || value.length() > 256 || value.contains("${"))) {
                throw failure("TENCENT_SMS_LEGACY_DEPLOYMENT_INVALID");
            }
            settings = Map.copyOf(settings);
            material = Map.copyOf(material);
        }
    }

    record MaterialReference(String environmentVariable, String file) {
        MaterialReference {
            if ((environmentVariable == null) == (file == null)
                    || environmentVariable != null && !environmentVariable.matches("[A-Z][A-Z0-9_]{0,127}")
                    || file != null && (!Path.of(file).isAbsolute() || file.length() > 1024)) {
                throw failure("TENCENT_SMS_LEGACY_REFERENCE_INVALID");
            }
        }

        boolean available(Function<String, String> environment) {
            return file == null ? hasText(environment.apply(environmentVariable))
                    : Files.isRegularFile(Path.of(file), LinkOption.NOFOLLOW_LINKS) && Files.isReadable(Path.of(file));
        }

        String read(Function<String, String> environment) throws IOException {
            if (file == null) {
                String value = environment.apply(environmentVariable);
                if (!hasText(value) || value.length() > 8192) throw new IOException();
                return value;
            }
            byte[] bytes = readBounded(Path.of(file), 8192);
            try {
                return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().replaceFirst("\\r?\\n\\z", "");
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        }

        private static boolean hasText(String value) {
            return value != null && !value.isBlank();
        }
    }

    record MaterialCoordinate(String source, MaterialReference reference) {
        String identity() {
            return Sha256Digests.framed(source, reference.environmentVariable() == null ? "FILE" : "ENV",
                    reference.environmentVariable() == null ? reference.file() : reference.environmentVariable());
        }
    }

    record SelectedMaterial(MaterialCoordinate accessId, MaterialCoordinate secretKey) {
        boolean available(Function<String, String> environment) {
            return accessId != null && secretKey != null
                    && accessId.reference().available(environment) && secretKey.reference().available(environment);
        }

        CredentialAdoptionSource.MaterialOrigin origin() {
            return accessId != null && accessId.reference().file() != null || secretKey != null && secretKey.reference().file() != null
                    ? CredentialAdoptionSource.MaterialOrigin.CONTROLLED_FILE : CredentialAdoptionSource.MaterialOrigin.DEPLOYMENT_VARIABLE;
        }

        String identity() {
            return Sha256Digests.framed(accessId == null ? "" : accessId.identity(), secretKey == null ? "" : secretKey.identity());
        }
    }
}
