package io.saasforge.app.web.page;

import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.app.web.config.WebDateTimeProperties;
import io.saasforge.app.web.config.WebJsonConfiguration;
import io.saasforge.app.web.response.WebResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

class PageResultJsonTest {

    @Test
    void serializesPageResultTotalAsStringInWebResponse() throws Exception {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
        var converters = HttpMessageConverters.forServer().registerDefaults();
        new WebJsonConfiguration(objectMapper, new WebDateTimeProperties(),
                new StaticListableBeanFactory().getBeanProvider(JacksonModule.class)).configureMessageConverters(converters);

        PageResult<String> page = PageResult.of(List.of("item-1"), 9_007_199_254_740_993L, PageRequest.of(1, 20));
        String json = jsonConverter(converters).getMapper()
                .writeValueAsString(WebResponse.success(page));

        assertThat(json).contains("\"items\":[\"item-1\"]");
        assertThat(json).contains("\"total\":\"9007199254740993\"");
        assertThat(json).contains("\"pageNo\":1");
        assertThat(json).contains("\"pageSize\":20");
        assertThat(json).contains("\"totalPages\":\"450359962737050\"");
        assertThat(json).contains("\"hasNext\":true");
    }

    @Test
    void serializesLocalDateAsIsoStringInWebResponse() throws Exception {
        ObjectMapper objectMapper = new tools.jackson.databind.json.JsonMapper();
        var converters = HttpMessageConverters.forServer().registerDefaults();
        new WebJsonConfiguration(objectMapper, new WebDateTimeProperties(),
                new StaticListableBeanFactory().getBeanProvider(JacksonModule.class)).configureMessageConverters(converters);

        String json = jsonConverter(converters).getMapper().writeValueAsString(
                WebResponse.success(new DateResponse(LocalDate.of(2026, 8, 20)))
        );

        assertThat(json).contains("\"validUntil\":\"2026-08-20\"");
    }

    private record DateResponse(LocalDate validUntil) {
    }

    private static JacksonJsonHttpMessageConverter jsonConverter(HttpMessageConverters.ServerBuilder builder) {
        return StreamSupport.stream(builder.build().spliterator(), false)
                .filter(JacksonJsonHttpMessageConverter.class::isInstance)
                .map(JacksonJsonHttpMessageConverter.class::cast)
                .findFirst().orElseThrow();
    }
}
