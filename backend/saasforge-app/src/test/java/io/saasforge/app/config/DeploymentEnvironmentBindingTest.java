package io.saasforge.app.config;

import io.saasforge.app.auth.client.AuthClientProperties;
import io.saasforge.app.auth.config.AuthConfiguration;
import io.saasforge.app.auth.otp.LoginAttemptTokenService;
import io.saasforge.app.auth.otp.OtpLoginApplicationService;
import io.saasforge.app.auth.token.AuthProperties;
import io.saasforge.app.metadatarelease.config.MetadataReleaseProperties;
import io.saasforge.authsession.config.AuthSessionProperties;
import io.saasforge.esign.adapter.provider.esignbao.EsignbaoProperties;
import io.saasforge.esign.autoconfigure.EsignProviderAutoConfiguration;
import io.saasforge.esign.domain.EsignProvider;
import io.saasforge.esign.port.EsignProviderPort;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.messaging.autoconfigure.MessagingProperties;
import io.saasforge.notification.adapter.channel.sms.tencent.TencentCloudSmsProperties;
import io.saasforge.pdf.PdfProperties;
import io.saasforge.scheduledtask.adapter.scheduler.xxl.ScheduledTaskXxlJobProperties;
import io.saasforge.scheduledtask.autoconfigure.ScheduledTaskXxlJobValidationAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.support.ResourcePropertySource;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DeploymentEnvironmentBindingTest {

    @Test
    void deploymentVariablesBindAndEnableTheAdapters() {
        assertAdapterBindings(runner(variables()));
    }

    @Test
    void defaultDeploymentLeavesOtpLoginDisabled() {
        runner(Map.of())
                .withUserConfiguration(AuthConfiguration.class)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(LoginAttemptTokenService.class);
                    assertThat(context).doesNotHaveBean(OtpLoginApplicationService.class);
                });
    }

    @Test
    void deploymentVariablesAlsoBindWithApolloProperties() throws IOException {
        var apollo = new ResourcePropertySource(
                "apollo", new FileSystemResource("../../config/apollo/PRO/application.properties")
        );
        assertAdapterBindings(runner(variables())
                .withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(apollo)));
    }

    private static Map<String, Object> variables() {
        return Map.ofEntries(
                Map.entry("SCHEDULED_TASK_XXL_JOB_ENABLED", "true"),
                Map.entry("SCHEDULED_TASK_XXL_JOB_ADMIN_ADDRESSES", "http://127.0.0.1:28080"),
                Map.entry("SCHEDULED_TASK_XXL_JOB_ADMIN_JOB_GROUP_ID", "3"),
                Map.entry("SCHEDULED_TASK_XXL_JOB_EXECUTOR_PORT", "29999"),
                Map.entry("SCHEDULED_TASK_XXL_JOB_EXECUTOR_ACCESS_TOKEN", "synthetic-xxl-token"),
                Map.entry("ESIGN_PROVIDER", "esignbao"),
                Map.entry("ESIGN_ESIGNBAO_BASE_URL", "https://esign.example.invalid"),
                Map.entry("ESIGN_ESIGNBAO_APP_ID", "fixture-esign-app"),
                Map.entry("ESIGN_ESIGNBAO_APP_SECRET", "synthetic-esign-material"),
                Map.entry("ESIGN_ESIGNBAO_ALLOWED_DOWNLOAD_HOSTS", "cdn.example.invalid,cdn2.example.invalid"),
                Map.entry("ESIGN_ESIGNBAO_ALLOWED_UPLOAD_HOSTS", "upload.example.invalid"),
                Map.entry("ESIGN_ESIGNBAO_REQUEST_TIMEOUT", "4s"),
                Map.entry("AUTH_CLIENT_ADDITIONAL_ALLOWED_ORIGINS", "platform-admin-web=http://127.0.0.1:15273"),
                Map.entry("METADATA_RELEASE_ALLOW_LOOPBACK_HTTP", "true"),
                Map.entry("NOTIFICATION_SMS_TENCENT_ENABLED", "true"),
                Map.entry("NOTIFICATION_SMS_TENCENT_SDK_APP_ID", "123456"),
                Map.entry("PDF_STRICT_UNKNOWN_FIELDS", "true"),
                Map.entry("AUTH_OTP_LOGIN_SECRET", "synthetic-otp-key-with-at-least-32-bytes"),
                Map.entry("AUTH_SESSION_REFRESH_TOKEN_PEPPER", "synthetic-refresh-pepper"),
                Map.entry("MESSAGING_CREDENTIAL_ACTIVE_KEY_VERSION", "v2"),
                Map.entry("MESSAGING_CONSUMER_WORKER_GROUP", "custom-workers"),
                Map.entry("MESSAGING_NODE_REF", "obsolete-node"),
                Map.entry("FILE_PARSING_RESOURCE_CONCURRENCY", "6")
        );
    }

    private static void assertAdapterBindings(ApplicationContextRunner runner) {
        runner.run(context -> {
            assertThat(context).hasSingleBean(ScheduledTaskXxlJobProperties.class);
            var xxl = context.getBean(ScheduledTaskXxlJobProperties.class);
            assertThat(xxl.getAdmin().getAddresses()).isEqualTo("http://127.0.0.1:28080");
            assertThat(xxl.getAdmin().getJobGroupId()).isEqualTo(3);
            assertThat(xxl.getExecutor().getPort()).isEqualTo(29999);
            assertThat(xxl.getExecutor().getAccessToken()).isEqualTo("synthetic-xxl-token");
            assertThat(xxl.getExecutor().getAppname()).isEqualTo("saasforge-scheduled-task");

            assertThat(context).hasSingleBean(EsignProviderPort.class);
            assertThat(context.getBean(EsignProviderPort.class).provider()).isEqualTo(EsignProvider.ESIGNBAO);
            var esign = context.getBean(EsignbaoProperties.class);
            assertThat(esign.allowedDownloadHosts()).containsExactlyInAnyOrder("cdn.example.invalid", "cdn2.example.invalid");
            assertThat(esign.allowedUploadHosts()).containsExactly("upload.example.invalid");
            assertThat(esign.requestTimeout()).isEqualTo(Duration.ofSeconds(4));

            assertThat(context.getBean(AuthClientProperties.class).additionalAllowedOriginsFor("platform-admin-web"))
                    .containsExactly("http://127.0.0.1:15273");
            assertThat(context.getBean(MetadataReleaseProperties.class).isAllowLoopbackHttp()).isTrue();
            var sms = context.getBean(TencentCloudSmsProperties.class);
            assertThat(sms.isEnabled()).isTrue();
            assertThat(sms.getSdkAppId()).isEqualTo("123456");
            assertThat(context.getBean(PdfProperties.class).isStrictUnknownFields()).isTrue();
            assertThat(context.getBean(AuthProperties.class).otpLoginSecret())
                    .isEqualTo("synthetic-otp-key-with-at-least-32-bytes");
            assertThat(context.getBean(AuthSessionProperties.class).getRefreshTokenPepper())
                    .isEqualTo("synthetic-refresh-pepper");
            assertThat(context.getEnvironment().getProperty("saasforge.messaging.credentials.active-key-version")).isNull();
            assertThat(context.getBean(MessagingProperties.class).consumer().workerGroup()).isEqualTo("custom-workers");
            assertThat(context.getEnvironment().getProperty("saasforge.messaging.consumer.node-ref")).isNull();
            assertThat(context.getBean(FileParsingProperties.class).getResourceConcurrency()).isEqualTo(6);
        });
    }

    @Test
    void retiredVariablesDoNotSetTheApiKeyPepperOrFlywayPolicy() {
        runner(Map.of(
                "AUTH_API_KEY_PEPPER", "obsolete-synthetic-pepper",
                "FLYWAY_BASELINE_ON_MIGRATE", "true",
                "FLYWAY_VALIDATE_ON_MIGRATE", "false",
                "FLYWAY_OUT_OF_ORDER", "true"
        )).run(context -> {
            assertThat(context.getEnvironment().getProperty("saasforge.security.api-key.pepper")).isEmpty();
            assertThat(context.getEnvironment().getProperty("spring.flyway.baseline-on-migrate")).isEqualTo("false");
            assertThat(context.getEnvironment().getProperty("spring.flyway.validate-on-migrate")).isEqualTo("true");
            assertThat(context.getEnvironment().getProperty("spring.flyway.out-of-order")).isEqualTo("false");
        });
    }

    private static ApplicationContextRunner runner(Map<String, Object> variables) {
        return new ApplicationContextRunner()
                .withInitializer(context -> {
                    var environment = context.getEnvironment();
                    environment.getPropertySources().replace(
                            StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                            new SystemEnvironmentPropertySource(
                                    StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, variables
                            )
                    );
                    var yaml = new YamlPropertiesFactoryBean();
                    yaml.setResources(new FileSystemResource("src/main/resources/application.yml"));
                    yaml.afterPropertiesSet();
                    environment.getPropertySources().addLast(new PropertiesPropertySource("appYaml", yaml.getObject()));
                })
                .withConfiguration(AutoConfigurations.of(
                        ScheduledTaskXxlJobValidationAutoConfiguration.class, EsignProviderAutoConfiguration.class
                ))
                .withUserConfiguration(DeploymentProperties.class);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({
            AuthClientProperties.class, AuthProperties.class, AuthSessionProperties.class,
            MetadataReleaseProperties.class, TencentCloudSmsProperties.class, PdfProperties.class,
            FileParsingProperties.class, MessagingProperties.class
    })
    static class DeploymentProperties {
    }
}
