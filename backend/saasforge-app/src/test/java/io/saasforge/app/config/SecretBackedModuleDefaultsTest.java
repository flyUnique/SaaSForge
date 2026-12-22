package io.saasforge.app.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class SecretBackedModuleDefaultsTest {

    @Test
    void externalAutomationDefaultMatchesApplicationConfiguration() {
        Properties properties = loadApplicationProperties();

        assertThat(properties.getProperty("saasforge.external-automation.enabled"))
                .isIn("true", "${EXTERNAL_AUTOMATION_ENABLED:true}");
    }

    @Test
    void fileParsingRequiresNoModuleSwitch() {
        Properties properties = loadApplicationProperties();

        assertThat(properties.getProperty("saasforge.file-parsing.enabled"))
                .isNull();
    }

    @Test
    void fileParsingEnablesLocalPdfRenderingForLocalOnlySecondaryAppProfilesByDefault() {
        Properties properties = loadApplicationProperties();

        assertThat(properties.getProperty("saasforge.file-parsing.preprocess.local-pdf-rendering-enabled"))
                .isEqualTo("${FILE_PARSING_PREPROCESS_LOCAL_PDF_RENDERING_ENABLED:true}");
    }

    @Test
    void fileParsingUsesASeparateBoundedVirtualThreadLaneByDefault() {
        Properties properties = loadApplicationProperties();

        assertThat(properties.getProperty("saasforge.file-parsing.execution.virtual-threads-enabled"))
                .isEqualTo("${FILE_PARSING_EXECUTION_VIRTUAL_THREADS_ENABLED:true}");
        assertThat(placeholderDefaultAsLong(
                properties.getProperty("saasforge.file-parsing.execution.max-concurrent-jobs")
        )).isEqualTo(16);
        assertThat(placeholderDefaultAsLong(
                properties.getProperty("saasforge.file-parsing.execution.max-concurrent-jobs-per-tenant")
        )).isEqualTo(8);
        assertThat(placeholderDefaultAsLong(
                properties.getProperty("saasforge.file-parsing.execution.max-concurrent-ai-calls")
        )).isEqualTo(12);
        assertThat(placeholderDefaultAsLong(
                properties.getProperty("saasforge.file-parsing.execution.max-concurrent-ai-calls-per-tenant")
        )).isEqualTo(4);
        assertThat(placeholderDefaultAsLong(
                properties.getProperty("saasforge.file-parsing.execution.max-concurrent-pdf-renders")
        )).isEqualTo(4);
    }

    @Test
    void multipartUploadsDoNotPreemptFileParsingInputPolicyByDefault() {
        Properties properties = loadApplicationProperties();

        assertThat(properties.getProperty("spring.servlet.multipart.max-file-size"))
                .isEqualTo("${SPRING_SERVLET_MULTIPART_MAX_FILE_SIZE:50MB}");
        assertThat(properties.getProperty("spring.servlet.multipart.max-request-size"))
                .isEqualTo("${SPRING_SERVLET_MULTIPART_MAX_REQUEST_SIZE:52MB}");
        assertThat(properties.getProperty("saasforge.file.max-size-bytes"))
                .isEqualTo("${FILE_MAX_SIZE_BYTES:52428800}");
    }

    @Test
    void aliyunWrappedSmsChannelIsDisabledByDefaultWithoutSecretToken() {
        Properties properties = loadApplicationProperties();

        assertThat(properties.getProperty("saasforge.notification.sms.aliyun-wrapper.enabled"))
                .isEqualTo("${NOTIFICATION_SMS_ALIYUN_WRAPPER_ENABLED:false}");
    }

    @Test
    void apolloConfigIsDisabledByDefaultAndRequiresExplicitImport() {
        Properties properties = loadApplicationProperties();

        assertThat(properties.getProperty("spring.config.import"))
                .isEqualTo("${SPRING_CONFIG_IMPORT:}");
        assertThat(properties.getProperty("app.id"))
                .isEqualTo("${APOLLO_APP_ID:saasforge}");
        assertThat(properties.getProperty("env"))
                .isEqualTo("${APOLLO_ENV:DEV}");
        assertThat(properties.getProperty("apollo.meta"))
                .isEqualTo("${APOLLO_META:}");
        assertThat(properties.getProperty("apollo.cluster"))
                .isEqualTo("${APOLLO_CLUSTER:default}");
        assertThat(properties.getProperty("saasforge.apollo.enabled"))
                .isEqualTo("${APOLLO_ENABLED:false}");
        assertThat(properties.getProperty("saasforge.apollo.app-id")).isNull();
        assertThat(properties.getProperty("saasforge.apollo.namespaces")).isNull();
    }

    @Test
    void apolloEnvironmentExamplesKeepApolloDisabledByDefault() throws IOException {
        for (String templatePath : List.of(
                "config/env/.env.local.example",
                "config/env/.env.test.example",
                "config/env/.env.prod.example"
        )) {
            String content = Files.readString(findProjectFile(templatePath));
            assertThat(content).contains("SPRING_CONFIG_IMPORT=");
            assertThat(content).contains("APOLLO_ENABLED=false");
            assertThat(content).contains("APOLLO_APP_ID=saasforge");
            assertThat(content).doesNotContain("APOLLO_NAMESPACES=");
        }
    }

    private static Properties loadApplicationProperties() {
        YamlPropertiesFactoryBean factory = new YamlPropertiesFactoryBean();
        factory.setResources(new FileSystemResource(findMainApplicationYaml()));
        factory.afterPropertiesSet();
        return factory.getObject();
    }

    private static Path findMainApplicationYaml() {
        Path cwd = Path.of(System.getProperty("user.dir"));
        for (Path candidate : new Path[] {
                cwd.resolve("src/main/resources/application.yml"),
                cwd.resolve("saasforge-app/src/main/resources/application.yml"),
                cwd.resolve("backend/saasforge-app/src/main/resources/application.yml")
        }) {
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("main application.yml not found from " + cwd);
    }

    private static Path findProjectFile(String relativePath) {
        Path cwd = Path.of(System.getProperty("user.dir"));
        for (Path candidate : new Path[] {
                cwd.resolve(relativePath),
                cwd.resolve("..").resolve(relativePath),
                cwd.resolve("../..").resolve(relativePath)
        }) {
            if (Files.exists(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException(relativePath + " not found from " + cwd);
    }

    private static long placeholderDefaultAsLong(String value) {
        assertThat(value).isNotBlank();
        int delimiter = value.lastIndexOf(':');
        if (value.startsWith("${") && delimiter >= 0 && value.endsWith("}")) {
            return Long.parseLong(value.substring(delimiter + 1, value.length() - 1));
        }
        return Long.parseLong(value);
    }
}
