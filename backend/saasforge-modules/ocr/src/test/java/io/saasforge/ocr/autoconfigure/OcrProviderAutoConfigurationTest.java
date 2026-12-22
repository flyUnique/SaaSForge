package io.saasforge.ocr.autoconfigure;

import com.aliyun.ocr_api20210707.Client;
import com.tencentcloudapi.ocr.v20181119.OcrClient;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.OcrCapabilityException;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrNativeCredentials;
import io.saasforge.ocr.port.OcrProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.time.Clock;
import java.time.Duration;
import java.net.URI;
import java.net.http.HttpClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrProviderAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(OcrProviderAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withBean(Clock.class, Clock::systemUTC)
            .withPropertyValues("saasforge.ocr.enabled=true");

    @Test
    void managedNativeProvidersCoexistAndRequireTheSynchronousOwner() {
        var credentials = org.mockito.Mockito.mock(OcrNativeCredentials.class);
        runner.withBean(OcrNativeCredentials.class, () -> credentials)
                .withPropertyValues("saasforge.ocr.provider=aliyun", "saasforge.ocr.aliyun.managed-enabled=true",
                        "saasforge.ocr.tencent.managed-enabled=true")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var providers = context.getBean(OcrProviderRegistry.class);
                    assertThat(providers.require("aliyun").nativeBinding()).isEmpty();
                    assertThat(providers.require("tencent").nativeBinding()).isEmpty();
                    var command = new SynchronousOcrCommand(OcrRecognitionType.GENERAL_TEXT,
                            URI.create("https://files.example.test/source.png"), "source.png", "image/png");
                    var service = new SynchronousOcrRecognitionService(providers);
                    assertThatThrownBy(() -> service.recognizeWithManagedResource(command, (code, profile, call) -> {
                        assertThat(code).isEqualTo("aliyun");
                        throw new OcrCapabilityException("FIXTURE_OWNER_REQUIRED", "Controlled fixture requires an owner", false);
                    })).isInstanceOfSatisfying(OcrCapabilityException.class, failure ->
                            assertThat(failure.errorCode()).isEqualTo("FIXTURE_OWNER_REQUIRED"));
                    org.mockito.Mockito.verify(credentials).requireTarget(new OcrNativeCredentials.Target(
                            io.saasforge.credential.core.model.CredentialMaterial.CloudVendor.ALIYUN,
                            URI.create("https://ocr-api.cn-hangzhou.aliyuncs.com"), "cn-hangzhou"));
                    org.mockito.Mockito.verify(credentials).requireTarget(new OcrNativeCredentials.Target(
                            io.saasforge.credential.core.model.CredentialMaterial.CloudVendor.TENCENT,
                            URI.create("https://ocr.tencentcloudapi.com"), "ap-hongkong"));
                    org.mockito.Mockito.verifyNoMoreInteractions(credentials);
                });
    }

    @Test
    void managedSignedProvidersUseTheExactRegisteredHuaweiManifestAndNoPlaintextSettings() {
        var credentials = org.mockito.Mockito.mock(OcrNativeCredentials.class);
        var target = new OcrNativeCredentials.Target(
                io.saasforge.credential.core.model.CredentialMaterial.CloudVendor.HUAWEI,
                URI.create("https://ocr.cn-north-4.myhuaweicloud.com"), "cn-north-4", "registered-project",
                new OcrNativeCredentials.Selection(41L, 3L),
                OcrNativeCredentials.huaweiOptionsDigest("GENERAL_TEXT", false, true));
        var binding = new OcrNativeCredentials.BindingIdentity(41L, 3L, 73L, 2L);
        org.mockito.Mockito.when(credentials.bindingIdentity(target)).thenReturn(binding);
        runner.withBean(OcrNativeCredentials.class, () -> credentials)
                .withPropertyValues("saasforge.ocr.provider=volcengine", "saasforge.ocr.volcengine.managed-enabled=true",
                        "saasforge.ocr.huawei.managed-enabled=true", "saasforge.ocr.huawei.project-id=registered-project",
                        "saasforge.ocr.huawei.provider-id=41", "saasforge.ocr.huawei.provider-revision=3")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var registry = context.getBean(OcrProviderRegistry.class);
                    assertThat(registry.require("volcengine").requiresManagedCredentialProof()).isTrue();
                    assertThat(registry.require("huawei").requiresManagedCredentialProof()).isTrue();
                    assertThat(registry.require("huawei").nativeBinding()).isPresent();
                    org.mockito.Mockito.verify(credentials).bindingIdentity(target);
                });
    }

    @Test
    void refusesLegacyHuaweiSessionTokenInManagedMode() {
        runner.withBean(OcrNativeCredentials.class, () -> org.mockito.Mockito.mock(OcrNativeCredentials.class))
                .withPropertyValues("saasforge.ocr.provider=huawei", "saasforge.ocr.huawei.managed-enabled=true",
                        "saasforge.ocr.huawei.project-id=registered-project", "saasforge.ocr.huawei.session-token=synthetic-old-token")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasRootCauseMessage("Legacy Huawei OCR material cannot be used in managed mode"));
    }

    @Test
    void managedNativeModeRequiresAnExplicitCredentialPort() {
        runner.withPropertyValues("saasforge.ocr.provider=tencent", "saasforge.ocr.tencent.managed-enabled=true")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasRootCauseMessage("Managed native OCR credentials are unavailable"));
    }

    @Test
    void refusesLegacySecretsInTheManagedNativeMode() {
        runner.withBean(OcrNativeCredentials.class, () -> org.mockito.Mockito.mock(OcrNativeCredentials.class))
                .withPropertyValues("saasforge.ocr.provider=tencent", "saasforge.ocr.tencent.managed-enabled=true",
                        "saasforge.ocr.tencent.secret-id=synthetic-legacy-id", "saasforge.ocr.tencent.secret-key=synthetic-legacy-key")
                .run(context -> assertThat(context).hasFailed().getFailure()
                        .hasRootCauseMessage("Legacy Tencent OCR material cannot be used in managed mode"));
    }

    @Test
    void legacyAuthorizationCannotCreateAnAuthenticatedCustomProvider() {
        runner.withPropertyValues("saasforge.ocr.custom-http.auth-mode=ANONYMOUS", "saasforge.ocr.custom-http.base-url=https://ocr.example.test/recognize",
                        "saasforge.ocr.custom-http.authorization=synthetic-legacy-header")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void assemblesManagedCustomOcrFromSafeRegisteredEndpoint() {
        var endpoint = java.net.URI.create("https://ocr.example.test/recognize");
        var credentials = org.mockito.Mockito.mock(io.saasforge.common.http.ProviderHttpCredentials.class);
        var protocol = io.saasforge.common.http.ProviderHttpCredentials.Protocol.CUSTOM_OCR;
        org.mockito.Mockito.when(credentials.httpClient()).thenReturn(HttpClient.newHttpClient());
        org.mockito.Mockito.when(credentials.requireRoute(37L, 2L, protocol, "custom-http", endpoint))
                .thenReturn(new io.saasforge.common.http.ProviderHttpCredentials.Route(37L, 2L,
                        io.saasforge.metadata.MetadataOwner.global(), protocol, "custom-http", endpoint));
        runner.withBean(io.saasforge.common.http.ProviderHttpCredentials.class, () -> credentials)
                .withPropertyValues("saasforge.ocr.provider=custom-http", "saasforge.ocr.custom-http.auth-mode=AUTHENTICATED", "saasforge.ocr.custom-http.base-url=" + endpoint,
                        "saasforge.ocr.custom-http.provider-id=37", "saasforge.ocr.custom-http.provider-revision=2")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var provider = context.getBean(OcrProviderRegistry.class).require("custom-http");
                    assertThat(provider.requiresHttpCredentialProof()).isTrue();
                    assertThat(provider.nativeBinding()).isPresent();
                });
    }

    @Test
    void registersAppScopedProfilesFromServerConfiguration() {
        runner.withBean(OcrProvider.class, () -> externalProvider("huawei"))
                .withPropertyValues("saasforge.ocr.profiles[0].source-app-id=11",
                        "saasforge.ocr.profiles[0].code=text", "saasforge.ocr.profiles[0].version=v1",
                        "saasforge.ocr.profiles[0].provider-code=huawei",
                        "saasforge.ocr.profiles[0].options.operation=GENERAL_TEXT",
                        "saasforge.ocr.profiles[1].source-app-id=22",
                        "saasforge.ocr.profiles[1].code=text", "saasforge.ocr.profiles[1].version=v1",
                        "saasforge.ocr.profiles[1].provider-code=huawei",
                        "saasforge.ocr.profiles[1].options.operation=BANK_RECEIPT")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var profiles = context.getBean(io.saasforge.ocr.application.OcrExecutionProfileRegistry.class);
                    assertThat(profiles.freeze(11L, new io.saasforge.ocr.application.OcrProfileSelection("text", "v1")).options())
                            .containsEntry("operation", "GENERAL_TEXT");
                    assertThat(profiles.freeze(22L, new io.saasforge.ocr.application.OcrProfileSelection("text", "v1")).options())
                            .containsEntry("operation", "BANK_RECEIPT");
                });
    }

    @Test
    void registersHuaweiAndLocalAlongsideExistingProviders() {
        runner.withPropertyValues("saasforge.ocr.huawei.access-key-id=synthetic-ak",
                        "saasforge.ocr.request-timeout=1250ms",
                        "saasforge.ocr.aliyun.access-key-id=synthetic-ak", "saasforge.ocr.aliyun.access-key-secret=synthetic-sk",
                        "saasforge.ocr.tencent.secret-id=synthetic-ak", "saasforge.ocr.tencent.secret-key=synthetic-sk",
                        "saasforge.ocr.custom-http.auth-mode=ANONYMOUS",
                        "saasforge.ocr.custom-http.base-url=http://127.0.0.1:19098/ocr",
                        "saasforge.ocr.huawei.secret-access-key=synthetic-sk",
                        "saasforge.ocr.huawei.project-id=synthetic-project",
                        "saasforge.ocr.local.endpoint=http://127.0.0.1:19099/tr-run/",
                        "saasforge.ocr.local.source-allowed-hosts=files.example.test",
                        "saasforge.ocr.volcengine.access-key-id=synthetic-ak",
                        "saasforge.ocr.volcengine.secret-access-key=synthetic-sk")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(OcrProviderRegistry.class).providerCodes())
                            .containsExactlyInAnyOrder("huawei", "local", "volcengine", "aliyun", "tencent", "custom-http");
                    for (String code : List.of("huawei", "local")) {
                        var client = (HttpClient) ReflectionTestUtils.getField(context.getBean(OcrProviderRegistry.class).require(code), "client");
                        assertThat(client.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
                        assertThat(client.connectTimeout()).contains(Duration.ofMillis(1250));
                    }
                    assertThatThrownBy(() -> context.getBean(OcrProviderRegistry.class).select(null))
                            .isInstanceOf(OcrCapabilityException.class);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"saasforge.ocr.huawei.project-id=", "saasforge.ocr.huawei.project-id=../other",
            "saasforge.ocr.huawei.endpoint=https://ocr.example.test/path", "saasforge.ocr.huawei.endpoint=http://public.example.test",
            "saasforge.ocr.huawei.endpoint=https://user:secret@ocr.example.test", "saasforge.ocr.huawei.endpoint=https://ocr.example.test?q=secret",
            "saasforge.ocr.huawei.endpoint=https://ocr.example.test#fragment", "saasforge.ocr.huawei.text-operation=unknown"})
    void rejectsInvalidHuaweiConfiguration(String property) {
        runner.withPropertyValues("saasforge.ocr.huawei.access-key-id=synthetic-ak", "saasforge.ocr.huawei.secret-access-key=synthetic-sk",
                        "saasforge.ocr.huawei.project-id=synthetic-project", property).run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"saasforge.ocr.local.source-allowed-hosts=", "saasforge.ocr.local.source-allowed-hosts=*.example.test",
            "saasforge.ocr.local.source-allowed-hosts=example.test:8080", "saasforge.ocr.local.maximum-source-bytes=10485761",
            "saasforge.ocr.local.maximum-source-bytes=0", "saasforge.ocr.local.source-timeout=121s", "saasforge.ocr.local.source-timeout=0s",
            "saasforge.ocr.local.endpoint=https://user:secret@ocr.example.test/ocr", "saasforge.ocr.local.endpoint=http://ocr.example.test/ocr?q=secret",
            "saasforge.ocr.local.protocol=unknown"})
    void rejectsInvalidLocalConfiguration(String property) {
        runner.withPropertyValues("saasforge.ocr.local.endpoint=http://127.0.0.1:19099/tr-run/",
                        "saasforge.ocr.local.source-allowed-hosts=files.example.test", property).run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"saasforge.ocr.huawei.project-id=synthetic-project", "saasforge.ocr.huawei.session-token=synthetic-token",
            "saasforge.ocr.local.authorization=synthetic-authorization"})
    void incompleteNativeConfigurationFailsEvenWithoutDeploymentDefault(String property) {
        runner.withPropertyValues(property).run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"huawei", "local"})
    void newNativeProvidersRespectExternalOverridesAndDoNotNeedUnusedCredentials(String code) {
        runner.withBean(OcrProvider.class, () -> externalProvider(code)).withPropertyValues("saasforge.ocr.provider=" + code)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(OcrProviderRegistry.class).select(null).providerCode()).isEqualTo(code);
                });
    }

    @Test
    void allowsSeveralConfiguredProvidersWithoutADeploymentDefault() {
        runner.withPropertyValues("saasforge.ocr.aliyun.access-key-id=test-access-id",
                        "saasforge.ocr.aliyun.access-key-secret=test-access-secret",
                        "saasforge.ocr.volcengine.access-key-id=test-access-id",
                        "saasforge.ocr.volcengine.secret-access-key=test-secret-key")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(OcrProviderRegistry.class);
                    assertThat(context.getBean(OcrProviderRegistry.class).providerCodes()).containsExactlyInAnyOrder("aliyun", "volcengine");
                    assertThatThrownBy(() -> context.getBean(OcrProviderRegistry.class).select(null))
                            .isInstanceOf(OcrCapabilityException.class);
                });
    }

    @Test
    void allowsSeveralExternalProvidersWithoutSelectingOneAtStartup() {
        runner.withBean("firstOcrProvider", OcrProvider.class, () -> externalProvider("first"))
                .withBean("secondOcrProvider", OcrProvider.class, () -> externalProvider("second"))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(OcrProviderRegistry.class);
                    assertThat(context.getBean(OcrProviderRegistry.class).providerCodes()).containsExactlyInAnyOrder("first", "second");
                });
    }

    @Test
    void selectsVolcengineWithBoundedTimeoutAndNoRedirects() {
        runner.withPropertyValues("saasforge.ocr.provider=volcengine", "saasforge.ocr.request-timeout=1250ms",
                        "saasforge.ocr.volcengine.access-key-id=test-access-id",
                        "saasforge.ocr.volcengine.secret-access-key=test-secret-key")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(OcrProviderRegistry.class);
                    OcrProvider provider = context.getBean(OcrProviderRegistry.class).require("volcengine");
                    assertThat(provider.providerCode()).isEqualTo("volcengine");
                    HttpClient client = (HttpClient) ReflectionTestUtils.getField(provider, "client");
                    assertThat(client.connectTimeout()).contains(Duration.ofMillis(1250));
                    assertThat(client.followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"saasforge.ocr.volcengine.region=", "saasforge.ocr.volcengine.endpoint=relative",
            "saasforge.ocr.volcengine.endpoint=http://public.example.test", "saasforge.ocr.volcengine.endpoint=https://visual.volcengineapi.com/path",
            "saasforge.ocr.volcengine.endpoint=https://user:password@visual.volcengineapi.com",
            "saasforge.ocr.volcengine.endpoint=https://visual.volcengineapi.com?query=true",
            "saasforge.ocr.volcengine.endpoint=https://visual.volcengineapi.com#fragment"})
    void rejectsInvalidVolcengineSettingsAtStartup(String property) {
        runner.withPropertyValues("saasforge.ocr.provider=volcengine", "saasforge.ocr.volcengine.access-key-id=test-id",
                        "saasforge.ocr.volcengine.secret-access-key=test-secret", property)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void passesConfiguredTimeoutToAliyunConnectionAndReadOperations() {
        runner.withPropertyValues("saasforge.ocr.provider=aliyun", "saasforge.ocr.request-timeout=1250ms",
                        "saasforge.ocr.aliyun.access-key-id=test-access-id",
                        "saasforge.ocr.aliyun.access-key-secret=test-access-secret")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(OcrProviderRegistry.class);
                    Client client = (Client) ReflectionTestUtils.getField(context.getBean(OcrProviderRegistry.class).require("aliyun"), "client");
                    assertThat(client._connectTimeout).isEqualTo(1250);
                    assertThat(client._readTimeout).isEqualTo(1250);
                });
    }

    @Test
    void passesConfiguredTimeoutToTencentWithoutRoundingDownToUnlimited() {
        runner.withPropertyValues("saasforge.ocr.provider=tencent", "saasforge.ocr.request-timeout=1250ms",
                        "saasforge.ocr.tencent.secret-id=test-secret-id",
                        "saasforge.ocr.tencent.secret-key=test-secret-key")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(OcrProviderRegistry.class);
                    OcrClient client = (OcrClient) ReflectionTestUtils.getField(context.getBean(OcrProviderRegistry.class).require("tencent"), "client");
                    assertThat(client.getClientProfile().getHttpProfile().getConnTimeout()).isEqualTo(2);
                    assertThat(client.getClientProfile().getHttpProfile().getReadTimeout()).isEqualTo(2);
                    assertThat(client.getClientProfile().getHttpProfile().getWriteTimeout()).isEqualTo(2);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"saasforge.ocr.request-timeout=0s", "saasforge.ocr.request-timeout=-1s",
            "saasforge.ocr.max-attempts=0"})
    void validatesCommonPropertiesInTheProductionBeanLifecycle(String invalidProperty) {
        runner.withBean(OcrProvider.class, OcrProviderAutoConfigurationTest::externalProvider)
                .withPropertyValues(invalidProperty)
                .run(context -> assertThat(context).hasFailed());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "unknown-provider", "aliyun", "tencent", "custom-http", "volcengine", "huawei", "local"})
    void rejectsMissingOrIncompleteBuiltInProviderConfiguration(String provider) {
        runner.withPropertyValues("saasforge.ocr.provider=" + provider)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void preservesExternalProviderInjectionWithoutBuiltInProviderCredentials() {
        OcrProvider external = externalProvider();
        runner.withBean(OcrProvider.class, () -> external).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(OcrProvider.class);
            assertThat(context.getBean(OcrProvider.class)).isSameAs(external);
            assertThat(context.getBean(OcrProviderRegistry.class).select(null)).isSameAs(external);
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"aliyun", "volcengine"})
    void doesNotRequireUnusedCredentialsWhenAnExternalProviderOverridesTheConfiguredProvider(String provider) {
        OcrProvider external = externalProvider();
        runner.withPropertyValues("saasforge.ocr.provider=" + provider)
                .withBean(OcrProvider.class, () -> external).run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(OcrProvider.class);
                    assertThat(context.getBean(OcrProvider.class)).isSameAs(external);
                    assertThat(context.getBean(OcrProviderRegistry.class).select(null)).isSameAs(external);
                });
    }

    @Test
    void registersAllConfiguredNativeProvidersAndUsesOnlyTheDeclaredDefault() {
        runner.withPropertyValues("saasforge.ocr.provider= TENCENT ",
                        "saasforge.ocr.aliyun.access-key-id=test-id", "saasforge.ocr.aliyun.access-key-secret=test-secret",
                        "saasforge.ocr.tencent.secret-id=test-id", "saasforge.ocr.tencent.secret-key=test-secret",
                        "saasforge.ocr.volcengine.access-key-id=test-id", "saasforge.ocr.volcengine.secret-access-key=test-secret",
                        "saasforge.ocr.custom-http.auth-mode=ANONYMOUS",
                        "saasforge.ocr.custom-http.base-url=http://127.0.0.1:8080")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(OcrProviderRegistry.class);
                    var providers = context.getBean(OcrProviderRegistry.class);
                    assertThat(providers.providerCodes()).containsExactlyInAnyOrder("aliyun", "tencent", "volcengine", "custom-http");
                    assertThat(providers.select(null).providerCode()).isEqualTo("tencent");
                    assertThat(providers.select("volcengine").providerCode()).isEqualTo("volcengine");
                });
    }

    @Test
    void combinesExternalAndNativeProvidersWithoutTheGlobalSpiBeanSuppressingNativeRegistration() {
        OcrProvider external = externalProvider();
        runner.withBean(OcrProvider.class, () -> external)
                .withPropertyValues("saasforge.ocr.provider=volcengine", "saasforge.ocr.volcengine.access-key-id=test-id",
                        "saasforge.ocr.volcengine.secret-access-key=test-secret")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    var providers = context.getBean(OcrProviderRegistry.class);
                    assertThat(providers.providerCodes()).containsExactlyInAnyOrder("external", "volcengine");
                    assertThat(providers.select(null).providerCode()).isEqualTo("volcengine");
                    assertThat(providers.require("external")).isSameAs(external);
                });
    }

    @Test
    void sameCodeExternalOverrideDoesNotValidateUnusedNativeCredentials() {
        OcrProvider external = externalProvider("volcengine");
        runner.withBean(OcrProvider.class, () -> external)
                .withPropertyValues("saasforge.ocr.provider=volcengine", "saasforge.ocr.volcengine.access-key-id=partial-id")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(OcrProviderRegistry.class).require("volcengine")).isSameAs(external);
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"saasforge.ocr.aliyun.access-key-id=partial-id", "saasforge.ocr.tencent.secret-key=partial-key",
            "saasforge.ocr.volcengine.session-token=partial-token", "saasforge.ocr.custom-http.authorization=partial-auth"})
    void rejectsIncompleteAdditionalNativeConfigurationEvenWhenAnotherVendorIsTheDefault(String incomplete) {
        runner.withBean(OcrProvider.class, OcrProviderAutoConfigurationTest::externalProvider)
                .withPropertyValues("saasforge.ocr.provider=external", incomplete)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsDuplicateExternalCodesAfterCanonicalization() {
        runner.withBean("firstProvider", OcrProvider.class, () -> externalProvider("same"))
                .withBean("secondProvider", OcrProvider.class, () -> externalProvider(" SAME "))
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void rejectsUnregisteredDefaultWithMultipleExternalProviders() {
        runner.withBean("firstProvider", OcrProvider.class, () -> externalProvider("first"))
                .withBean("secondProvider", OcrProvider.class, () -> externalProvider("second"))
                .withPropertyValues("saasforge.ocr.provider=missing")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void doesNotApplyLegacyExternalDefaultFallbackWhenNativeCredentialsAreConfigured() {
        runner.withBean(OcrProvider.class, OcrProviderAutoConfigurationTest::externalProvider)
                .withPropertyValues("saasforge.ocr.provider=missing", "saasforge.ocr.volcengine.access-key-id=test-id",
                        "saasforge.ocr.volcengine.secret-access-key=test-secret")
                .run(context -> assertThat(context).hasFailed());
    }

    private static OcrProvider externalProvider() {
        return externalProvider("external");
    }

    private static OcrProvider externalProvider(String code) {
        return new OcrProvider() {
            @Override public String providerCode() { return code; }
            @Override public OcrProviderResult recognize(OcrProviderRequest request) {
                return new OcrProviderResult("request", "GENERAL_TEXT", List.of(), List.of(), List.of(), List.of());
            }
        };
    }
}
