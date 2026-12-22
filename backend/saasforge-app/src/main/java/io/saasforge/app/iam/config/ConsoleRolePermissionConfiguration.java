package io.saasforge.app.iam.config;

import io.saasforge.iam.port.IamRolePermissionCatalog;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;

@Configuration(proxyBeanMethods = false)
public class ConsoleRolePermissionConfiguration {
    @Bean
    IamRolePermissionCatalog consoleRolePermissionCatalog(JsonMapper mapper) throws IOException {
        try (var input = new ClassPathResource("iam/console-menus.json").getInputStream()) {
            return new ConsoleRolePermissionCatalog(mapper.readTree(input));
        }
    }
}
