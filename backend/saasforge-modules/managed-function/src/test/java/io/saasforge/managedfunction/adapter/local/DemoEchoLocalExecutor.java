package io.saasforge.managedfunction.adapter.local;

import io.saasforge.managedfunction.port.LocalFunctionExecutor;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class DemoEchoLocalExecutor implements LocalFunctionExecutor {

    public static final String FUNCTION_CODE = "demo.echo";

    @Override
    public boolean supports(String functionCode) {
        return FUNCTION_CODE.equals(functionCode);
    }

    @Override
    public Map<String, Object> execute(Map<String, Object> input) {
        Objects.requireNonNull(input, "input must not be null");
        Object message = input.get("message");
        if (!(message instanceof String text) || text.isBlank()) {
            throw new IllegalArgumentException("demo.echo requires non-blank input.message");
        }
        Map<String, Object> output = new LinkedHashMap<>();
        output.put("message", text);
        return output;
    }
}
