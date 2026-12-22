package io.saasforge.app.metadatarelease.config;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.autoconfigure.AgentFoundationAutoConfiguration;
import io.saasforge.app.web.config.WebDateTimeProperties;
import io.saasforge.app.web.config.WebJsonConfiguration;
import io.saasforge.app.web.config.WebJsonMapper;
import io.saasforge.metadata.installation.NativeMetadataRevision;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataReleaseJsonConfigurationTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner().withConfiguration(
            AutoConfigurations.of(MetadataReleaseJsonConfiguration.class, JacksonAutoConfiguration.class));

    @Test
    void bootObjectMapperPreservesClosedCounterWireShapeBeyondJavascriptSafeInteger() {
        context.run(application -> {
            var mapper = application.getBean(ObjectMapper.class);
            var revision = new NativeMetadataRevision.Counter(9007199254740993L);
            var encoded = mapper.readTree(mapper.writeValueAsString(revision));
            assertThat(encoded.size()).isEqualTo(2);
            assertThat(encoded.path("kind").asText()).isEqualTo("COUNTER");
            assertThat(encoded.path("value").isTextual()).isTrue();
            assertThat(encoded.path("value").asText()).isEqualTo("9007199254740993");
            assertThat(mapper.readValue(encoded.toString(), NativeMetadataRevision.class)).isEqualTo(revision);
        });
    }

    @Test
    void webCopyRetainsStateDigestModuleAndRejectsUnclosedRevisionInput() {
        context.run(application -> {
            var mapper = WebJsonMapper.copyOf(application.getBean(ObjectMapper.class), new WebDateTimeProperties());
            var revision = new NativeMetadataRevision.StateDigest("b".repeat(64));
            var encoded = mapper.readTree(mapper.writeValueAsString(revision));
            assertThat(encoded.size()).isEqualTo(2);
            assertThat(encoded.path("kind").asText()).isEqualTo("STATE_DIGEST");
            assertThat(encoded.path("value").asText()).isEqualTo(revision.value());
            assertThat(mapper.readValue(encoded.toString(), NativeMetadataRevision.StateDigest.class)).isEqualTo(revision);
            assertThatThrownBy(() -> mapper.readValue("{\"kind\":\"COUNTER\",\"value\":9007199254740993}",
                    NativeMetadataRevision.class)).isInstanceOf(tools.jackson.core.JacksonException.class);
            assertThatThrownBy(() -> mapper.readValue("{\"kind\":\"COUNTER\",\"value\":\"1\",\"extra\":true}",
                    NativeMetadataRevision.class)).isInstanceOf(tools.jackson.core.JacksonException.class);
        });
    }

    @Test
    void webConvertersComposeModuleBeansWithTheFoundationMapperWithoutMutatingIt() {
        new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentFoundationAutoConfiguration.class,
                MetadataReleaseJsonConfiguration.class, JacksonAutoConfiguration.class))
                .withUserConfiguration(WebJsonConfiguration.class).run(application -> {
                    var general = application.getBean(ObjectMapper.class);
                    var generalModules = java.util.Set.copyOf(general.registeredModules());
                    var converters = HttpMessageConverters.forServer().registerDefaults();
                    application.getBean(WebJsonConfiguration.class).configureMessageConverters(converters);
                    var web = java.util.stream.StreamSupport.stream(converters.build().spliterator(), false)
                            .filter(JacksonJsonHttpMessageConverter.class::isInstance)
                            .map(JacksonJsonHttpMessageConverter.class::cast)
                            .findFirst().orElseThrow().getMapper();
                    var counter = web.readTree(web.writeValueAsString(new NativeMetadataRevision.Counter(9_007_199_254_740_993L)));
                    assertThat(counter.size()).isEqualTo(2);
                    assertThat(counter.path("kind").asText()).isEqualTo("COUNTER");
                    assertThat(counter.path("value").isTextual()).isTrue();
                    assertThat(counter.path("value").asText()).isEqualTo("9007199254740993");
                    var digest = web.readTree(web.writeValueAsString(new NativeMetadataRevision.StateDigest("c".repeat(64))));
                    assertThat(digest.size()).isEqualTo(2);
                    assertThat(digest.path("kind").asText()).isEqualTo("STATE_DIGEST");
                    assertThat(digest.path("value").asText()).isEqualTo("c".repeat(64));
                    assertThat(web.readValue(counter.toString(), NativeMetadataRevision.class))
                            .isEqualTo(new NativeMetadataRevision.Counter(9_007_199_254_740_993L));
                    assertThatThrownBy(() -> web.readValue("{\"kind\":\"COUNTER\",\"value\":1}", NativeMetadataRevision.class))
                            .isInstanceOf(tools.jackson.core.JacksonException.class);
                    assertThatThrownBy(() -> web.readValue("{\"kind\":\"COUNTER\",\"value\":\"1\",\"extra\":true}", NativeMetadataRevision.class))
                            .isInstanceOf(tools.jackson.core.JacksonException.class);
                    assertThat(java.util.Set.copyOf(general.registeredModules())).isEqualTo(generalModules);
                    assertThat(general.writeValueAsString(9_007_199_254_740_993L)).isEqualTo("9007199254740993");
                });
    }
}
