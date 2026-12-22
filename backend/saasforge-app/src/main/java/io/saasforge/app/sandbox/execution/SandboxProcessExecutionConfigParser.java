package io.saasforge.app.sandbox.execution;

import tools.jackson.databind.JsonNode;
import io.saasforge.sandbox.core.scope.SandboxResourceScopes;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxProcessLimits;
import io.saasforge.sandbox.provider.SandboxProviderRequests.SandboxWorkspacePath;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SandboxProcessExecutionConfigParser {

    private static final int MAX_WORKSPACE_PATH_CHARS_FOR_IDEMPOTENCY = 64;
    private static final String DEFAULT_REQUEST_PATH = "workspace/request.json";
    private static final String DEFAULT_REQUEST_CONTENT_TYPE = "application/json";

    private SandboxProcessExecutionConfigParser() {
    }

    public static SandboxProcessExecutionConfig parse(JsonNode config, String defaultRequestClassification) {
        return parse(
                config,
                DEFAULT_REQUEST_PATH,
                DEFAULT_REQUEST_CONTENT_TYPE,
                defaultRequestClassification
        );
    }

    public static SandboxProcessExecutionConfig parse(
            JsonNode config,
            String defaultRequestPath,
            String defaultRequestContentType,
            String defaultRequestClassification
    ) {
        if (config == null || !config.isObject()) {
            throw new IllegalArgumentException("sandbox execution config must be an object");
        }
        JsonNode template = requiredObject(config, "template");
        JsonNode profile = requiredObject(config, "profile");
        JsonNode providerRoute = requiredObject(config, "providerRoute");
        JsonNode process = requiredObject(config, "process");
        JsonNode request = optionalObject(config, "request");
        return new SandboxProcessExecutionConfig(
                requiredTextField(template, "code"),
                requiredPositiveInt(template, "version"),
                requiredTextField(profile, "code"),
                requiredPositiveInt(profile, "version"),
                requiredTextField(providerRoute, "code"),
                requiredPositiveInt(providerRoute, "version"),
                requiredTextField(process, "executable"),
                requiredTextList(process, "args"),
                optionalWorkspacePath(process, "cwd", "workspace"),
                stringMap(process.path("environmentLiterals"), "environment literal"),
                limits(requiredObject(process, "limits")),
                optionalWorkspacePath(request, "path", defaultRequestPath),
                optionalText(request, "contentType", defaultRequestContentType),
                optionalText(request, "classification", defaultRequestClassification),
                outputPaths(config.path("outputPaths")),
                Duration.ofMillis(requiredPositiveLong(config, "waitTimeoutMillis"))
        );
    }

    public static SandboxProcessExecutionConfig parseScoped(JsonNode config, String defaultRequestClassification) {
        requireAllowedFields(config, Set.of("template", "profile", "providerRoute", "process", "request", "outputPaths", "waitTimeoutMillis"), "sandbox");
        for (String reference : List.of("template", "profile", "providerRoute")) {
            requireAllowedFields(requiredObject(config, reference), Set.of("scope", "code", "version"), reference);
        }
        JsonNode process = requiredObject(config, "process");
        requireAllowedFields(process, Set.of("executable", "args", "cwd", "environmentLiterals", "limits"), "process");
        requireAllowedFields(requiredObject(process, "limits"), Set.of("cpuCount", "memoryBytes", "outputBytes", "wallClockTimeoutMillis"), "limits");
        JsonNode request = optionalObject(config, "request");
        if (request != null) { requireAllowedFields(request, Set.of("path", "contentType", "classification"), "request"); }
        SandboxProcessExecutionConfig parsed = parse(config, defaultRequestClassification);
        SandboxResourceScopes scopes = new SandboxResourceScopes(
                scope(config, "template"), scope(config, "profile"), scope(config, "providerRoute"));
        return new SandboxProcessExecutionConfig(parsed.templateCode(), parsed.templateVersion(),
                parsed.profileCode(), parsed.profileVersion(), parsed.providerRouteCode(), parsed.providerRouteVersion(),
                parsed.executable(), parsed.args(), parsed.cwd(), parsed.environmentLiterals(),
                parsed.limits(), parsed.requestPath(), parsed.requestContentType(), parsed.requestClassification(),
                parsed.outputPaths(), parsed.waitTimeout(), scopes);
    }

    private static void requireAllowedFields(JsonNode object, Set<String> allowed, String name) {
        if (object == null || !object.isObject()) { throw new IllegalArgumentException(name + " must be an object"); }
        object.propertyNames().iterator().forEachRemaining(field -> {
            if (!allowed.contains(field)) { throw new IllegalArgumentException("Unknown " + name + " field: " + field); }
        });
    }

    private static MetadataScope scope(JsonNode config, String reference) {
        return MetadataScope.valueOf(requiredTextField(requiredObject(config, reference), "scope"));
    }

    public static String safeFilename(String path) {
        String normalizedPath = workspacePath(path);
        String filename = normalizedPath.substring(normalizedPath.lastIndexOf('/') + 1)
                .replaceAll("[^A-Za-z0-9._-]", "_");
        return filename.isBlank() ? "request.json" : filename;
    }

    private static SandboxProcessLimits limits(JsonNode limits) {
        return new SandboxProcessLimits(
                requiredPositiveInt(limits, "cpuCount"),
                requiredPositiveLong(limits, "memoryBytes"),
                requiredPositiveLong(limits, "outputBytes"),
                Duration.ofMillis(requiredPositiveLong(limits, "wallClockTimeoutMillis"))
        );
    }

    private static Map<String, String> stringMap(JsonNode node, String fieldName) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return Map.of();
        }
        if (!node.isObject()) {
            throw new IllegalArgumentException(fieldName + " map must be an object");
        }
        Map<String, String> values = new LinkedHashMap<>();
        node.properties().iterator().forEachRemaining(entry -> values.put(
                requireText(entry.getKey(), fieldName + " key"),
                requiredTextValue(entry.getValue(), fieldName + " value")
        ));
        return values;
    }

    private static List<String> outputPaths(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw new IllegalArgumentException("outputPaths must be an array");
        }
        List<String> paths = new ArrayList<>();
        node.forEach(path -> {
            String value = workspacePath(requiredTextValue(path, "output path"));
            if (value.contains("*")) {
                throw new IllegalArgumentException("sandbox execution archives exact output paths only");
            }
            paths.add(value);
        });
        return List.copyOf(new LinkedHashSet<>(paths));
    }

    private static JsonNode requiredObject(JsonNode node, String fieldName) {
        JsonNode child = node == null ? null : node.path(fieldName);
        if (child == null || !child.isObject()) {
            throw new IllegalArgumentException(fieldName + " must be an object");
        }
        return child;
    }

    private static JsonNode optionalObject(JsonNode node, String fieldName) {
        JsonNode child = node == null ? null : node.path(fieldName);
        if (child == null || child.isMissingNode() || child.isNull()) {
            return null;
        }
        if (!child.isObject()) {
            throw new IllegalArgumentException(fieldName + " must be an object");
        }
        return child;
    }

    private static String optionalWorkspacePath(JsonNode node, String fieldName, String defaultValue) {
        JsonNode child = node == null ? null : node.path(fieldName);
        if (child == null || child.isMissingNode() || child.isNull()) {
            return workspacePath(defaultValue);
        }
        return workspacePath(requiredTextValue(child, fieldName));
    }

    private static String workspacePath(String value) {
        String path = requireText(value, "workspace path").replace('\\', '/');
        if (path.length() > MAX_WORKSPACE_PATH_CHARS_FOR_IDEMPOTENCY) {
            throw new IllegalArgumentException("workspace path is too long for sandbox idempotency keys");
        }
        return new SandboxWorkspacePath(path).value();
    }

    private static String optionalText(JsonNode node, String fieldName, String defaultValue) {
        JsonNode child = node == null ? null : node.path(fieldName);
        if (child == null || child.isMissingNode() || child.isNull()) {
            return requireText(defaultValue, fieldName);
        }
        return requiredTextValue(child, fieldName);
    }

    private static String requiredTextField(JsonNode node, String fieldName) {
        JsonNode child = node == null ? null : node.path(fieldName);
        return requiredTextValue(child, fieldName);
    }

    private static String requiredTextValue(JsonNode node, String fieldName) {
        if (node == null || !node.isTextual() || node.textValue().isBlank()) {
            throw new IllegalArgumentException(fieldName + " must be text");
        }
        return node.textValue().strip();
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must be text");
        }
        return value.strip();
    }

    private static List<String> requiredTextList(JsonNode node, String fieldName) {
        JsonNode child = node == null ? null : node.path(fieldName);
        if (child == null || !child.isArray() || child.isEmpty()) {
            throw new IllegalArgumentException(fieldName + " must be a nonempty array");
        }
        List<String> values = new ArrayList<>();
        child.forEach(value -> values.add(requiredTextValue(value, fieldName + " item")));
        return List.copyOf(values);
    }

    private static int requiredPositiveInt(JsonNode node, String fieldName) {
        JsonNode child = node == null ? null : node.path(fieldName);
        if (child == null || !child.isIntegralNumber() || !child.canConvertToInt() || child.asInt() <= 0) {
            throw new IllegalArgumentException(fieldName + " must be a positive integer");
        }
        return child.asInt();
    }

    private static long requiredPositiveLong(JsonNode node, String fieldName) {
        JsonNode child = node == null ? null : node.path(fieldName);
        if (child == null || !child.isIntegralNumber() || !child.canConvertToLong() || child.asLong() <= 0) {
            throw new IllegalArgumentException(fieldName + " must be a positive long");
        }
        return child.asLong();
    }
}
