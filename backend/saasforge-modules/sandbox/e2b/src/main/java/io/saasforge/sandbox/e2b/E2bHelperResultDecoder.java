package io.saasforge.sandbox.e2b;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import process.ProcessOuterClass;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Locale;

final class E2bHelperResultDecoder {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();

    private E2bHelperResultDecoder() { }

    static JsonNode decode(List<ProcessOuterClass.ProcessEvent> events, int maximumBytes, boolean mutating) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        boolean exited = false;
        for (ProcessOuterClass.ProcessEvent event : events) {
            if (event.hasData() && event.getData().hasStdout()) {
                byte[] bytes = event.getData().getStdout().toByteArray();
                if (output.size() > maximumBytes - bytes.length) {
                    throw new E2bDataPlaneException("E2B helper response is too large", 0, "protocol_error", mutating);
                }
                output.writeBytes(bytes);
            }
            if (event.hasEnd()) { exited = event.getEnd().getExited() && event.getEnd().getExitCode() == 0; }
        }
        if (!exited) {
            throw new E2bDataPlaneException("E2B helper did not complete; verify the required template dependencies",
                    0, "template_dependency_missing", mutating);
        }
        try {
            JsonNode result = JSON.readTree(output.toByteArray());
            if (result == null || !result.isObject()) {
                throw new E2bDataPlaneException("E2B helper returned an invalid result", 0, "protocol_error", mutating);
            }
            if (result.has("error") && !result.path("error").isNull()) {
                String code = result.path("error").asText("helper_failed").toLowerCase(Locale.ROOT);
                if (!code.matches("[a-z0-9_]{1,128}")) { code = "helper_failed"; }
                throw new E2bDataPlaneException("E2B helper rejected the request", 0, code,
                        result.path("acceptanceUnknown").asBoolean(mutating));
            }
            return result;
        } catch (JacksonException exception) {
            throw new E2bDataPlaneException("E2B helper returned an invalid result", exception, mutating);
        }
    }
}
