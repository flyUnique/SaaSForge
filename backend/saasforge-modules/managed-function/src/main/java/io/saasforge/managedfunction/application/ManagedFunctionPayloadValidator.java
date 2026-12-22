package io.saasforge.managedfunction.application;

import tools.jackson.databind.ObjectMapper;

import java.io.OutputStream;
import java.util.Map;
import java.util.Objects;

/** Validates the actual protocol JSON without allocating an unbounded encoded payload. */
public final class ManagedFunctionPayloadValidator {

    private final ObjectMapper objectMapper;

    public ManagedFunctionPayloadValidator(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public void validateInput(FunctionDefinition definition, Map<String, Object> input) {
        if (input == null || !definition.inputValidator().test(input)) {
            throw invalid("INPUT_INVALID", "input failed schema validation", definition);
        }
        validateBytes(input, definition.maxInputBytes(), "INPUT", definition);
    }

    public void validateOutput(FunctionDefinition definition, Map<String, Object> output) {
        if (output == null || !definition.outputValidator().test(output)) {
            throw invalid("OUTPUT_INVALID", "output failed schema validation", definition);
        }
        validateBytes(output, definition.maxOutputBytes(), "OUTPUT", definition);
    }

    private void validateBytes(Map<String, Object> payload, int limit, String type, FunctionDefinition definition) {
        CountingOutputStream counter = new CountingOutputStream(limit);
        try {
            objectMapper.writeValue(counter, payload);
        } catch (RuntimeException exception) {
            if (!counter.exceeded) {
                throw invalid(type + "_INVALID", "payload cannot be encoded as protocol JSON", definition);
            }
        }
        if (counter.exceeded) {
            throw invalid(type + "_TOO_LARGE", "payload exceeds max" + (type.equals("INPUT") ? "Input" : "Output")
                    + "Bytes", definition);
        }
    }

    private static IllegalArgumentException invalid(String code, String message, FunctionDefinition definition) {
        return new IllegalArgumentException(code + ": " + message + " for " + definition.functionCode());
    }

    private static final class CountingOutputStream extends OutputStream {
        private final int limit;
        private long count;
        private boolean exceeded;

        private CountingOutputStream(int limit) {
            this.limit = limit;
        }

        @Override
        public void write(int value) {
            count(1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            count(length);
        }

        private void count(int length) {
            count += length;
            if (count > limit) {
                exceeded = true;
                throw new IllegalArgumentException("JSON payload size limit exceeded");
            }
        }
    }
}
