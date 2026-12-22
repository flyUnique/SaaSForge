package io.saasforge.app.web.config;

import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;


@Configuration
@EnableConfigurationProperties(WebDateTimeProperties.class)
public class WebJsonConfiguration implements WebMvcConfigurer {

    private final ObjectMapper objectMapper;
    private final WebDateTimeProperties properties;
    private final ObjectProvider<JacksonModule> modules;

    public WebJsonConfiguration(ObjectMapper objectMapper, WebDateTimeProperties properties, ObjectProvider<JacksonModule> modules) {
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.modules = modules;
    }

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder converters) {
        if (!(objectMapper instanceof JsonMapper jsonMapper)) {
            throw new IllegalArgumentException("Web JSON requires a native JsonMapper");
        }
        JsonMapper webPrototype = jsonMapper.rebuild()
                .addModules(modules.orderedStream().toList())
                .build();
        JsonMapper webObjectMapper = WebJsonMapper.copyOf(webPrototype, properties);
        converters.withJsonConverter(new JacksonJsonHttpMessageConverter(webObjectMapper));
    }

}
