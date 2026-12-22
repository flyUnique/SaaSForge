package io.saasforge.app.credential.upgrade;

import io.saasforge.common.json.JsonContractSupport;
import org.flywaydb.core.Flyway;
import org.springframework.boot.support.SpringApplicationJsonEnvironmentPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static io.saasforge.app.credential.upgrade.CredentialConsumerAdoptionCommand.Phase;
import static io.saasforge.app.credential.upgrade.FileParseDeliveryAdoptionFixture.proof;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertAll;

public final class ManagedFunctionLocalAdoptionFixture {
    private ManagedFunctionLocalAdoptionFixture() { }

    public static void migrate(Flyway flyway, String baseUrl, String key) {
        var source = flyway.getConfiguration().getDataSource();
        flyway.migrate();
        var jdbc = new JdbcTemplate(source);
        jdbc.update("""
                insert into managed_function_route(id,app_id,function_code,route_config_version,created_at,updated_at,version_no,metadata_scope)
                values(49761,null,'ai.chat-completion','local-v1',now(),now(),0,'GLOBAL')
                """);
        jdbc.update("""
                insert into managed_function_route_target(id,route_id,code,transport,invocation_mode,weight,enabled,timeout_ms,
                    created_at,updated_at,platform,session_routing_type)
                values(49762,49761,'local','LOCAL','SYNC',1,true,10000,now(),now(),'GENERIC','NONE')
                """);
        try {
            var file = Files.createTempFile("saasforge-managed-local-fixture-", ".json");
            try {
                Files.writeString(file, """
                        {"cloud":[],"localDisabled":{"enabledEnv":"UNRELATED_FLAG"}}
                        """);
                var fakeDisabled = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(),
                        "UNRELATED_FLAG", "false", "AI_ENABLED", "true", "AI_PROTOCOL", "managed-function");
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ManagedFunctionCredentialAdoptionFactory()
                        .create(new CredentialAdoptionEnvironment(fakeDisabled)).inventory(jdbc)).hasMessageContaining("MANAGED_FUNCTION_LEGACY_REFERENCES_INVALID");
                var disabled = new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), null,
                        new ManagedFunctionCredentialAdoptionFactory.DisabledLocalDeployment("AI_ENABLED", null));
                Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(disabled));
                var disabledDeployment = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(),
                        "AI_ENABLED", "false");
                assertThat(new ManagedFunctionCredentialAdoptionFactory().create(new CredentialAdoptionEnvironment(disabledDeployment)).inventory(jdbc)).isEmpty();
                var contradictory = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(),
                        "AI_ENABLED", "false", "SAASFORGE_AI_ENABLED", "true", "AI_PROTOCOL", "managed-function");
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ManagedFunctionCredentialAdoptionFactory()
                        .create(new CredentialAdoptionEnvironment(contradictory)).inventory(jdbc)).hasMessageContaining("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_CONFLICT");
                var overridingJson = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(),
                        "AI_ENABLED", "false", "SPRING_APPLICATION_JSON", """
                        {"saasforge.ai.enabled":true}
                        """);
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ManagedFunctionCredentialAdoptionFactory()
                        .create(new CredentialAdoptionEnvironment(overridingJson)).inventory(jdbc)).hasMessageContaining("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_CONFLICT");
                assertAll("Spring JSON legacy LOCAL aliases",
                        () -> assertJsonPlaceholderConflict(jdbc, file, "AI_ENABLED", "false", "true"),
                        () -> assertJsonPlaceholderConflict(jdbc, file, "AI_PROTOCOL", "openai-compatible", "managed-function"));
                var jsonDisabled = new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), null,
                        new ManagedFunctionCredentialAdoptionFactory.DisabledLocalDeployment("SPRING_APPLICATION_JSON", null));
                Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(jsonDisabled));
                var jsonDisabledEnvironment = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(),
                        "SPRING_APPLICATION_JSON", "{\"AI_ENABLED\":false}");
                assertThat(new ManagedFunctionCredentialAdoptionFactory().create(new CredentialAdoptionEnvironment(jsonDisabledEnvironment)).inventory(jdbc)).isEmpty();
                var unconfirmed = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(),
                        "AI_ENABLED", "true");
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ManagedFunctionCredentialAdoptionFactory()
                        .create(new CredentialAdoptionEnvironment(unconfirmed)).inventory(jdbc)).hasMessageContaining("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_REQUIRED");
                var reference = new ManagedFunctionCredentialAdoptionFactory.LocalReference("fixture-local", baseUrl, "ai.chat-completion",
                        "LOCAL_FIXTURE_KEY", null, null);
                Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(
                        new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), reference)));
                var environment = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(), "LOCAL_FIXTURE_KEY", key);
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> new ManagedFunctionCredentialAdoptionFactory()
                        .create(name -> null).inventory(jdbc)).hasMessageContaining("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_REQUIRED");
                var adapter = new ManagedFunctionCredentialAdoptionFactory().create(new CredentialAdoptionEnvironment(environment));
                var command = FileParseDeliveryAdoptionFixture.command(source, adapter);
                var manifest = new CredentialConsumerAdoptionCommand.Manifest(adapter.inventory(jdbc).stream()
                        .map(CredentialAdoptionSource.InventoryItem::authorization).toList());
                assertThat(manifest.authorizations()).hasSize(1);
                var staged = FileParseDeliveryAdoptionFixture.restage(command, manifest, proof());
                assertThat(staged.state()).as(staged.code()).isEqualTo("STAGED");
                long attempt = Long.parseLong(staged.attemptId());
                assertThat(command.run(Phase.IMPORT, manifest, proof(), attempt).state()).isEqualTo("IMPORTED");
                assertThat(command.run(Phase.VERIFY, manifest, proof(), attempt).state()).isEqualTo("VERIFIED");
                assertThat(command.run(Phase.CUTOVER, manifest, proof(), attempt).state()).isEqualTo("CUTOVER");
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("MANAGED_FUNCTION_LOCAL_FIXTURE_FAILED", failure);
        }
    }

    static void assertActualSpringConfiguration(JdbcTemplate jdbc, Path file) throws IOException {
        assertAll("actual Spring canonical and placeholder precedence",
                () -> assertSpringCase(jdbc, file, "saasforge.ai.PROTOCOL", "managed-function", "true", "openai-compatible",
                        null, "AI_PROTOCOL", true, "managed-function", false),
                () -> assertSpringCase(jdbc, file, "saasforge.ai.ENABLED", "true", "false", "managed-function",
                        "AI_ENABLED", null, true, "managed-function", false),
                () -> assertSpringCase(jdbc, file, "saasforge.ai.EnAbLeD", "true", "false", "managed-function",
                        "AI_ENABLED", null, true, "managed-function", false),
                () -> assertSpringCase(jdbc, file, "SAASFORGE_AI_PROTOCOL", "openai-compatible", "true", "managed-function",
                        null, "SPRING_APPLICATION_JSON", true, "managed-function", false),
                () -> assertSpringCase(jdbc, file, "SAASFORGE_AI_ENABLED", "false", "true", "managed-function",
                        "SPRING_APPLICATION_JSON", null, true, "managed-function", false),
                () -> assertSpringCase(jdbc, file, "SAASFORGE_AI_PROTOCOL", "managed-function", "true", "openai-compatible",
                        null, "AI_PROTOCOL", true, "openai-compatible", true),
                () -> assertSpringCase(jdbc, file, "saasforge.ai.EnAbLeD", "false", "true", "managed-function",
                        "SPRING_APPLICATION_JSON", null, false, "managed-function", true),
                () -> assertSpringCase(jdbc, file, "saasforge.ai.PROTOCOL", "openai-compatible", "true", "managed-function",
                        null, "SPRING_APPLICATION_JSON", true, "openai-compatible", true),
                () -> assertPlaceholderCase(jdbc, file, "${DEPLOYMENT_AI_GATE:false}", Map.of("DEPLOYMENT_AI_GATE", "true"), true),
                () -> assertPlaceholderCase(jdbc, file, "${DEPLOYMENT_AI_GATE:false}", Map.of("DEPLOYMENT_AI_GATE", "false"), false),
                () -> assertPlaceholderCase(jdbc, file, "${DEPLOYMENT_AI_GATE:false}", Map.of(), false),
                () -> assertPlaceholderCase(jdbc, file, "${DEPLOYMENT_AI_GATE:false}",
                        Map.of("DEPLOYMENT_AI_GATE", "${DEPLOYMENT_AI_INNER:false}", "DEPLOYMENT_AI_INNER", "true"), true),
                () -> assertPlaceholderCase(jdbc, file, "${deployment.ai-gate:false}", Map.of("DEPLOYMENT_AI_GATE", "true"), true),
                () -> assertPlaceholderCase(jdbc, file, "${deployment.ai-gate:true}", Map.of("DEPLOYMENT_AI_GATE", "false"), false),
                () -> assertPlaceholderIsolation(jdbc, file),
                () -> assertEnumeratedCase(jdbc, file, "saasforge_ai_enabled", "true", false),
                () -> assertEnumeratedCase(jdbc, file, "SaaSForge_Ai_Enabled", "true", false),
                () -> assertEnumeratedCase(jdbc, file, "saasforge_ai_enabled_", "true", false),
                () -> assertOpaqueEnvironmentRejected(jdbc, file),
                () -> assertEnumeratedOrderCase(jdbc, file, true),
                () -> assertEnumeratedOrderCase(jdbc, file, false),
                () -> assertInvalidPlaceholder(jdbc, file, "{broken-fixture-sensitive-value"),
                () -> assertInvalidPlaceholder(jdbc, file, "{\"saasforge.ai.enabled\":\"${DEPLOYMENT_AI_GATE:false}\"}"));
    }

    private static void assertSpringCase(JdbcTemplate jdbc, Path file, String jsonName, String jsonValue,
            String enabled, String protocol, String enabledSource, String protocolSource,
            boolean expectedEnabled, String expectedProtocol, boolean accepted) throws IOException {
        Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(
                new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), null,
                        new ManagedFunctionCredentialAdoptionFactory.DisabledLocalDeployment(enabledSource, protocolSource))));
        var env = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(),
                "AI_ENABLED", enabled, "AI_PROTOCOL", protocol,
                "SPRING_APPLICATION_JSON", JsonContractSupport.strictMapper().writeValueAsString(Map.of(jsonName, jsonValue)));
        assertSpringEnvironment(jdbc, env, jsonName, expectedEnabled, expectedProtocol, accepted);
    }

    private static void assertPlaceholderCase(JdbcTemplate jdbc, Path file, String placeholder,
            Map<String, String> variables, boolean enabled) throws IOException {
        Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(
                new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), null,
                        new ManagedFunctionCredentialAdoptionFactory.DisabledLocalDeployment("SPRING_APPLICATION_JSON", null))));
        var env = new LinkedHashMap<String, String>(variables);
        env.put("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString());
        env.put("AI_PROTOCOL", "managed-function");
        env.put("SPRING_APPLICATION_JSON", JsonContractSupport.strictMapper().writeValueAsString(
                Map.of("saasforge.ai.enabled", placeholder)));
        assertSpringEnvironment(jdbc, env, "predecessor deployment placeholder", enabled, "managed-function", !enabled);
    }

    private static void assertEnumeratedCase(JdbcTemplate jdbc, Path file, String name,
            String value, boolean accepted) throws IOException {
        Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(
                new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), null,
                        new ManagedFunctionCredentialAdoptionFactory.DisabledLocalDeployment("AI_ENABLED", null))));
        var env = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(),
                "AI_ENABLED", "false", "AI_PROTOCOL", "managed-function", name, value);
        assertSpringEnvironment(jdbc, env, name, true, "managed-function", accepted);
    }

    private static void assertEnumeratedOrderCase(JdbcTemplate jdbc, Path file, boolean firstEnabled) throws IOException {
        Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(
                new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), null,
                        new ManagedFunctionCredentialAdoptionFactory.DisabledLocalDeployment("AI_ENABLED", null))));
        var env = new LinkedHashMap<String, String>();
        env.put("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString());
        env.put("AI_ENABLED", "false");
        env.put("AI_PROTOCOL", "managed-function");
        env.put("saasforge_ai_enabled", Boolean.toString(firstEnabled));
        env.put("SaaSForge_Ai_Enabled", Boolean.toString(!firstEnabled));
        assertSpringEnvironment(jdbc, env, "ordered conflicting aliases", firstEnabled, "managed-function", false);
        assertThat(catchThrowable(() -> new ManagedFunctionCredentialAdoptionFactory()
                .create(new CredentialAdoptionEnvironment(env)).inventory(jdbc)))
                .hasMessage("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_" + (firstEnabled ? "CONFLICT" : "REQUIRED"));
    }

    private static void assertOpaqueEnvironmentRejected(JdbcTemplate jdbc, Path file) throws IOException {
        Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(
                new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), null,
                        new ManagedFunctionCredentialAdoptionFactory.DisabledLocalDeployment("AI_ENABLED", null))));
        var env = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(), "AI_ENABLED", "false");
        assertThat(catchThrowable(() -> new ManagedFunctionCredentialAdoptionFactory().create(env::get).inventory(jdbc)))
                .hasMessage("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_REQUIRED").hasNoCause();
    }

    private static void assertPlaceholderIsolation(JdbcTemplate jdbc, Path file) throws IOException {
        String previous = System.getProperty("DEPLOYMENT_AI_GATE");
        try {
            System.setProperty("DEPLOYMENT_AI_GATE", "true");
            assertPlaceholderCase(jdbc, file, "${DEPLOYMENT_AI_GATE:false}", Map.of(), false);
        } finally {
            if (previous == null) System.clearProperty("DEPLOYMENT_AI_GATE");
            else System.setProperty("DEPLOYMENT_AI_GATE", previous);
        }
    }

    private static void assertInvalidPlaceholder(JdbcTemplate jdbc, Path file, String json) throws IOException {
        Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(
                new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), null,
                        new ManagedFunctionCredentialAdoptionFactory.DisabledLocalDeployment("SPRING_APPLICATION_JSON", null))));
        var env = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(),
                "SPRING_APPLICATION_JSON", json, "AI_PROTOCOL", "managed-function",
                "DEPLOYMENT_AI_GATE", "${DEPLOYMENT_AI_GATE:fixture-sensitive-value}");
        assertThat(catchThrowable(() -> new ManagedFunctionCredentialAdoptionFactory().create(new CredentialAdoptionEnvironment(env)).inventory(jdbc)))
                .hasMessage("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_INVALID").hasNoCause();
    }

    private static void assertSpringEnvironment(JdbcTemplate jdbc, Map<String, String> env, String jsonName,
            boolean expectedEnabled, String expectedProtocol, boolean accepted) throws IOException {
        var spring = new StandardEnvironment();
        spring.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        String environment = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        spring.getPropertySources().replace(environment, new SystemEnvironmentPropertySource(environment, new LinkedHashMap<>(env)));
        for (var source : new org.springframework.boot.env.YamlPropertySourceLoader().load("actual-application",
                new org.springframework.core.io.FileSystemResource("src/main/resources/application.yml"))) {
            spring.getPropertySources().addLast(source);
        }
        new SpringApplicationJsonEnvironmentPostProcessor().postProcessEnvironment(spring, null);
        org.springframework.boot.context.properties.source.ConfigurationPropertySources.attach(spring);
        var binder = org.springframework.boot.context.properties.bind.Binder.get(spring);
        assertThat(binder.bind("saasforge.ai.enabled", Boolean.class).get()).as(jsonName).isEqualTo(expectedEnabled);
        assertThat(binder.bind("saasforge.ai.protocol", String.class).get()).as(jsonName).isEqualTo(expectedProtocol);
        var failure = catchThrowable(() -> new ManagedFunctionCredentialAdoptionFactory().create(new CredentialAdoptionEnvironment(env)).inventory(jdbc));
        if (accepted) assertThat(failure).as("actual disabled source: %s", jsonName).isNull();
        else assertThat(failure).as("actual enabled managed-function: %s", jsonName)
                .hasMessageContaining("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT");
    }

    private static void assertJsonPlaceholderConflict(JdbcTemplate jdbc, Path file, String alias,
            String deployed, String overridden) throws IOException {
        boolean enabled = "AI_ENABLED".equals(alias);
        var disabled = new ManagedFunctionCredentialAdoptionFactory.Deployment(List.of(), null,
                new ManagedFunctionCredentialAdoptionFactory.DisabledLocalDeployment(enabled ? alias : null, enabled ? null : alias));
        Files.write(file, JsonContractSupport.strictMapper().writeValueAsBytes(disabled));
        String json = JsonContractSupport.strictMapper().writeValueAsString(Map.of(alias, overridden));
        var env = Map.of("SAASFORGE_MANAGED_FUNCTION_LEGACY_REFERENCES_FILE", file.toString(), alias, deployed,
                enabled ? "AI_PROTOCOL" : "AI_ENABLED", enabled ? "managed-function" : "true", "SPRING_APPLICATION_JSON", json);
        var spring = new StandardEnvironment();
        String environment = StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME;
        spring.getPropertySources().replace(environment, new SystemEnvironmentPropertySource(
                environment, Map.copyOf(env)));
        new SpringApplicationJsonEnvironmentPostProcessor().postProcessEnvironment(spring, null);
        assertThat(spring.resolveRequiredPlaceholders("${AI_ENABLED:false}")).isEqualTo("true");
        assertThat(spring.resolveRequiredPlaceholders("${AI_PROTOCOL:openai-compatible}")).isEqualTo("managed-function");
        var failure = catchThrowable(() -> new ManagedFunctionCredentialAdoptionFactory().create(new CredentialAdoptionEnvironment(env)).inventory(jdbc));
        assertThat(failure).as("Spring JSON alias %s", alias)
                .hasMessageContaining("MANAGED_FUNCTION_LEGACY_LOCAL_DEPLOYMENT_CONFLICT");
    }
}
