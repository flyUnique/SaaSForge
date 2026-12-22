package io.saasforge.app.messaging;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/** Shared test-process protocol; explicit fixture resources take precedence over the host environment. */
final class AcceptanceCommandLoop {
    private AcceptanceCommandLoop() { }

    @FunctionalInterface
    interface Command {
        Object execute(ConfigurableApplicationContext context, String[] arguments) throws Exception;
    }

    static ConfigurableEnvironment environment(Map<String, Object> settings, ConfigurableEnvironment environment) {
        environment.getPropertySources().addFirst(new MapPropertySource("acceptanceResources", Map.copyOf(settings)));
        return environment;
    }

    static void run(String[] arguments, Command handler, Class<?>... sources) throws Exception {
        Path directory = Path.of(arguments[0]);
        Properties properties = new Properties();
        try (var input = Files.newInputStream(directory.resolve("application.properties"))) {
            properties.load(input);
        }
        Map<String, Object> settings = new LinkedHashMap<>();
        properties.forEach((key, value) -> settings.put(key.toString(), value));
        SpringApplication application = new SpringApplication(sources);
        application.setWebApplicationType(WebApplicationType.NONE);
        application.setEnvironment(environment(settings, new StandardEnvironment()));
        try (var context = application.run();
             var commands = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            ObjectMapper json = context.getBean(ObjectMapper.class);
            Files.writeString(directory.resolve("ready"), Long.toString(ProcessHandle.current().pid()));
            String line;
            while ((line = commands.readLine()) != null) {
                String[] command = line.split("\t", -1);
                Object response;
                try {
                    response = handler.execute(context, command);
                } catch (Exception failure) {
                    failure.printStackTrace();
                    response = Map.of("error", failure.toString());
                }
                Path temporary = directory.resolve(command[0] + ".tmp");
                Files.writeString(temporary, json.writeValueAsString(response));
                Files.move(temporary, directory.resolve(command[0] + ".json"));
            }
        }
    }
}
