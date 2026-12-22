package io.saasforge.managedfunction.adapter.local;

import io.saasforge.managedfunction.application.FunctionDefinition;
import io.saasforge.managedfunction.domain.InvocationMode;
import io.saasforge.managedfunction.domain.ManagedFunctionTransport;
import io.saasforge.managedfunction.port.FunctionDefinitionProvider;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class DemoEchoFunctionDefinitionProvider implements FunctionDefinitionProvider {

    @Override
    public List<FunctionDefinition> definitions() {
        return List.of(new FunctionDefinition(
                DemoEchoLocalExecutor.FUNCTION_CODE,
                Set.of(InvocationMode.SYNC, InvocationMode.ASYNC),
                Set.of(ManagedFunctionTransport.LOCAL, ManagedFunctionTransport.DIRECT_HTTP),
                Duration.ofSeconds(30),
                65_536,
                65_536,
                DemoEchoFunctionDefinitionProvider::validInput,
                DemoEchoFunctionDefinitionProvider::validOutput
        ));
    }

    private static boolean validInput(Map<String, Object> input) {
        Object message = input.get("message");
        return message instanceof String text && !text.isBlank();
    }

    private static boolean validOutput(Map<String, Object> output) {
        Object message = output.get("message");
        return message instanceof String text && !text.isBlank();
    }
}
