package io.saasforge.fileparsing.adapter.managedfunction;

import io.saasforge.fileparsing.core.stage.FileParseExecutionPlan;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseExecutionPolicy;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class ManagedFunctionFileParseExecutionPolicy implements FileParseExecutionPolicy {

    public static final String POLICY_CODE = "managed-function-auto-v1";

    private static final int DEFAULT_MAXIMUM_PAGES = 20;
    private static final int DEFAULT_MAXIMUM_ARTIFACTS = 64;
    private static final long DEFAULT_MAXIMUM_BYTES = 20L * 1024L * 1024L;
    private static final long DEFAULT_TIMEOUT_SECONDS = 300L;

    private static final Set<String> LOCAL_IMAGE_CONTENT_TYPES = Set.of(
            "image/jpeg",
            "image/png",
            "image/webp"
    );

    @Override
    public String policyCode() {
        return POLICY_CODE;
    }

    @Override public Set<FileParseExecutionTarget> targetsForDefinition(
            io.saasforge.fileparsing.core.stage.FileParseDefinitionRoutingContext definition) {
        java.util.Objects.requireNonNull(definition);
        return switch (definition.stageCode()) {
            case PREPROCESS -> definition.inputPolicy().allowedContentTypes().stream().anyMatch(LOCAL_IMAGE_CONTENT_TYPES::contains)
                    ? Set.of(FileParseExecutionTarget.IN_PROCESS, FileParseExecutionTarget.MANAGED_FUNCTION)
                    : Set.of(FileParseExecutionTarget.MANAGED_FUNCTION);
            case EXTRACT -> Set.of(FileParseExecutionTarget.MANAGED_FUNCTION);
            default -> Set.of(FileParseExecutionTarget.IN_PROCESS);
        };
    }

    @Override
    public FileParseExecutionPlan resolve(FileParseProcessorContext context) {
        return switch (context.stageCode()) {
            case PREPROCESS -> preprocessPlan(context.safeInputs(), context.safeParameters());
            case EXTRACT -> managedPlan(
                    FileParseFunctionDefinitionProvider.DOCUMENT_EXTRACT_FUNCTION_CODE,
                    context.safeInputs(),
                    context.safeParameters()
            );
            default -> new FileParseExecutionPlan(POLICY_CODE, FileParseExecutionTarget.IN_PROCESS, context.safeParameters());
        };
    }

    private FileParseExecutionPlan preprocessPlan(Map<String, Object> safeInputs, Map<String, Object> safeParameters) {
        FileParseExecutionTarget target = canProcessLocally(safeInputs)
                ? FileParseExecutionTarget.IN_PROCESS
                : FileParseExecutionTarget.MANAGED_FUNCTION;
        return new FileParseExecutionPlan(
                POLICY_CODE,
                target,
                safeFunctionParameters(
                        FileParseFunctionDefinitionProvider.DOCUMENT_PREPROCESS_FUNCTION_CODE,
                        safeInputs,
                        safeParameters
                )
        );
    }

    private FileParseExecutionPlan managedPlan(
            String functionCode,
            Map<String, Object> safeInputs,
            Map<String, Object> safeParameters
    ) {
        return new FileParseExecutionPlan(
                POLICY_CODE,
                FileParseExecutionTarget.MANAGED_FUNCTION,
                safeFunctionParameters(functionCode, safeInputs, safeParameters)
        );
    }

    private boolean canProcessLocally(Map<String, Object> safeInputs) {
        String contentType = contentType(safeInputs.get("inputContentType"));
        return LOCAL_IMAGE_CONTENT_TYPES.contains(contentType)
                && booleanValue(safeInputs.get("inputLocallyProcessable"))
                && withinMaximumPages(safeInputs.get("inputPageCount"))
                && withinMaximumBytes(safeInputs.get("inputSizeBytes"));
    }

    private static Map<String, Object> safeFunctionParameters(
            String functionCode,
            Map<String, Object> safeInputs,
            Map<String, Object> safeParameters
    ) {
        Map<String, Object> values = new LinkedHashMap<>(safeParameters);
        int maximumPages = cappedInt(
                safeParameters,
                "maximumPages",
                cappedInt(safeInputs, "maxPages", DEFAULT_MAXIMUM_PAGES)
        );
        long maximumBytes = cappedLong(
                safeParameters,
                "maximumBytes",
                cappedLong(safeInputs, "maxBytes", DEFAULT_MAXIMUM_BYTES)
        );
        values.put("functionCode", functionCode);
        values.put("contractVersion", FileParseStageEnvelopeCodec.CONTRACT_VERSION);
        values.put("maximumPages", maximumPages);
        values.put("maximumArtifacts", cappedInt(safeParameters, "maximumArtifacts", DEFAULT_MAXIMUM_ARTIFACTS));
        values.put("maximumBytes", maximumBytes);
        values.put("timeoutSeconds", cappedLong(safeParameters, "timeoutSeconds", DEFAULT_TIMEOUT_SECONDS));
        String invocationMode = configuredInvocationMode(safeParameters);
        if (!invocationMode.isBlank()) {
            values.put("invocationMode", invocationMode);
        }
        return Map.copyOf(values);
    }

    private static String configuredInvocationMode(Map<String, Object> safeParameters) {
        Object value = safeParameters.get("invocationMode");
        if (value == null || value.toString().isBlank()) {
            return "";
        }
        String mode = value.toString().trim().toUpperCase(Locale.ROOT);
        if (!mode.equals("SYNC") && !mode.equals("ASYNC")) {
            throw new IllegalArgumentException("invocationMode must be SYNC or ASYNC");
        }
        return mode;
    }

    private static String contentType(Object value) {
        if (value == null || value.toString().isBlank()) {
            return "";
        }
        return value.toString().trim().toLowerCase(Locale.ROOT);
    }

    private static boolean booleanValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value != null && Boolean.parseBoolean(value.toString());
    }

    private static boolean withinMaximumPages(Object value) {
        if (value == null || value.toString().isBlank()) {
            return true;
        }
        return intValue(value) <= 20;
    }

    private static boolean withinMaximumBytes(Object value) {
        if (value == null || value.toString().isBlank()) {
            return true;
        }
        return longValue(value) <= 20L * 1024L * 1024L;
    }

    private static int intValue(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        return Integer.parseInt(value.toString());
    }

    private static long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return Long.parseLong(value.toString());
    }

    private static int cappedInt(Map<String, Object> safeParameters, String key, int fallback) {
        Object value = safeParameters.get(key);
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        return (int) Math.min(fallback, Math.max(1L, longValue(value)));
    }

    private static long cappedLong(Map<String, Object> safeParameters, String key, long fallback) {
        Object value = safeParameters.get(key);
        if (value == null || value.toString().isBlank()) {
            return fallback;
        }
        return Math.min(fallback, Math.max(1L, longValue(value)));
    }
}
