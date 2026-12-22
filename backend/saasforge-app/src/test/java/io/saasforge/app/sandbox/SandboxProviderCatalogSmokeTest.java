package io.saasforge.app.sandbox;

import io.saasforge.app.SaaSForgeApplication;
import io.saasforge.managedfunction.adapter.session.aliyun.AliyunFcSessionController;
import io.saasforge.sandbox.cloudfunction.CloudFunctionCredentials;
import io.saasforge.managedfunction.port.ManagedFunctionControlPlaneCredentialResolver;
import io.saasforge.sandbox.cloudfunction.CloudFunctionProviderBindingCodec;
import io.saasforge.sandbox.e2b.protocol.E2bProtocolManifest;
import io.saasforge.sandbox.opensandbox.OpenSandboxProviderBindingCodec;
import io.saasforge.sandbox.provider.SandboxProviderBinding;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

@Testcontainers(disabledWithoutDocker = true)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        classes = SaaSForgeApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "saasforge.redis.enabled=false",
                "saasforge.messaging.enabled=false",
                "saasforge.ocr.enabled=false",
                "saasforge.ai.enabled=false",
                "saasforge.sandbox.enabled=true",
                "saasforge.sandbox.opensandbox.enabled=true",
                "saasforge.sandbox.e2b.enabled=true",
                "saasforge.sandbox.cloud-function.enabled=true",
                "saasforge.managed-function.control-plane-credentials.enabled=true",
                "saasforge.managed-function.control-plane-credentials.references[test-fc].account-id=123456789",
                "saasforge.managed-function.control-plane-credentials.references[test-fc].access-key-id-env=TEST_FC_KEY_ID",
                "saasforge.managed-function.control-plane-credentials.references[test-fc].access-key-secret-env=TEST_FC_KEY_SECRET",
                "saasforge.sandbox.credentials.active-key-version=v1",
                "saasforge.sandbox.credentials.keys-by-version.v1="
                        + "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
        }
)
@Import(SandboxApplicationTestConfiguration.class)
class SandboxProviderCatalogSmokeTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private SandboxProviderRegistry providers;

    @Autowired
    private AliyunFcSessionController aliyunSessionController;

    @Autowired
    private ManagedFunctionControlPlaneCredentialResolver credentialResolver;

    @Autowired
    private CloudFunctionCredentials cloudCredentials;

    @Test
    void applicationRegistersProviderAdaptersAndProductionCredentialResolverWithoutClaimingLiveReadiness() {
        assertThat(providers.listRegistered())
                .extracting(SandboxProviderBinding::providerCode, SandboxProviderBinding::protocolVersion)
                .containsExactlyInAnyOrder(
                        tuple(OpenSandboxProviderBindingCodec.PROVIDER_CODE,
                                OpenSandboxProviderBindingCodec.PROTOCOL_VERSION),
                        tuple("e2b", E2bProtocolManifest.current().protocolVersion()),
                        tuple(CloudFunctionProviderBindingCodec.PROVIDER_CODE,
                                CloudFunctionProviderBindingCodec.PROTOCOL_VERSION)
                );
        assertThat(providers.listRegistered())
                .allSatisfy(binding -> {
                    assertThat(binding.provider().conformanceDeclaration().completeBaselineDeclared()).isTrue();
                    binding.provider().conformanceDeclaration().validateRuntimeBaseline();
                });
        assertThat(aliyunSessionController).isNotNull();
        assertThat(cloudCredentials).isNotNull();
        assertThatThrownBy(() -> credentialResolver.resolve("test-fc"))
                .hasMessageContaining("MANAGED_FUNCTION_CREDENTIAL_ACCESS_DENIED");
    }
}
