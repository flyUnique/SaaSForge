package io.saasforge.managedfunction.application;

import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.FunctionDefinitionProvider;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FunctionDefinitionRegistryTest {

    @Test
    void registersDefinitionsFromProviders() {
        FunctionDefinition echo = definition("demo.echo");
        FunctionDefinitionRegistry registry = new FunctionDefinitionRegistry(List.of(() -> List.of(echo)));

        assertThat(registry.find("demo.echo")).contains(echo);
        assertThat(registry.find("missing")).isEmpty();
    }

    @Test
    void rejectsDuplicateFunctionCodes() {
        FunctionDefinition first = definition("demo.echo");
        FunctionDefinition second = definition("demo.echo");

        assertThatThrownBy(() -> new FunctionDefinitionRegistry(List.of(
                () -> List.of(first),
                () -> List.of(second)
        )))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("demo.echo");
    }

    @Test
    void rejectsEmptyAllowedModes() {
        assertThatThrownBy(() -> new FunctionDefinition(
                "demo.echo",
                Set.of(),
                Set.of(ManagedFunctionTransport.LOCAL),
                Duration.ofSeconds(5),
                1024,
                1024,
                input -> true,
                output -> true
        ))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("allowedModes");
    }

    @Test
    void returnsEmptyForBlankFunctionCode() {
        FunctionDefinitionRegistry registry = new FunctionDefinitionRegistry(List.of(
                (FunctionDefinitionProvider) () -> List.of(definition("demo.echo"))
        ));

        assertThat(registry.find(" ")).isEmpty();
        assertThat(registry.find(null)).isEmpty();
    }

    private static FunctionDefinition definition(String code) {
        return new FunctionDefinition(
                code,
                Set.of(InvocationMode.SYNC),
                Set.of(ManagedFunctionTransport.LOCAL),
                Duration.ofSeconds(5),
                1024,
                1024,
                input -> true,
                output -> true
        );
    }
}
