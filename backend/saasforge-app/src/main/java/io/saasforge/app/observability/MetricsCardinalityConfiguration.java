package io.saasforge.app.observability;

import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

@Configuration(proxyBeanMethods = false)
public class MetricsCardinalityConfiguration {

    private static final Set<String> ALLOWED_HTTP_METHODS = Set.of(
            "GET",
            "HEAD",
            "POST",
            "PUT",
            "PATCH",
            "DELETE",
            "OPTIONS",
            "TRACE",
            "CONNECT"
    );

    @Bean
    public MeterFilter httpMethodTagCardinalityFilter() {
        return MeterFilter.replaceTagValues(
                "method",
                method -> ALLOWED_HTTP_METHODS.contains(method) ? method : "UNKNOWN"
        );
    }
}
