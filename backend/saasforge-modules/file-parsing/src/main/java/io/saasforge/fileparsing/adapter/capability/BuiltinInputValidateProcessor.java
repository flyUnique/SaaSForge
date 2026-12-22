package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseInputInspection;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;

import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public class BuiltinInputValidateProcessor implements FileParseStageProcessor {

    private static final String INPUT_VALIDATE_PURPOSE = "file-parse-input-validate";
    private static final String OCTET_STREAM = "application/octet-stream";
    private static final Set<String> SNIFFABLE_CONTENT_TYPES = Set.of(
            "application/pdf",
            "application/zip",
            "image/jpeg",
            "image/png",
            "image/webp"
    );

    private final FileParseInputAdapterRegistry inputAdapterRegistry;
    private final FileParseArtifactPort artifactPort;

    public BuiltinInputValidateProcessor(FileParseInputAdapterRegistry inputAdapterRegistry) {
        this(inputAdapterRegistry, null);
    }

    public BuiltinInputValidateProcessor(
            FileParseInputAdapterRegistry inputAdapterRegistry,
            FileParseArtifactPort artifactPort
    ) {
        this.inputAdapterRegistry = Objects.requireNonNull(inputAdapterRegistry, "inputAdapterRegistry must not be null");
        this.artifactPort = artifactPort;
    }

    @Override
    public io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor descriptor() {
        return io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor.builder(
                        "builtin.input-validate", "1", FileParseStageCode.INPUT_VALIDATE)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS))
                .build();
    }

    @Override
    public String processorCode() {
        return "builtin.input-validate";
    }

    @Override
    public String processorVersion() {
        return "1";
    }

    @Override
    public FileParseStageCode stageCode() {
        return FileParseStageCode.INPUT_VALIDATE;
    }

    @Override
    public Set<FileParseExecutionTarget> allowedTargets() {
        return Set.of(FileParseExecutionTarget.IN_PROCESS);
    }

    @Override
    public boolean skippable() {
        return false;
    }

    @Override
    public long maximumInputBytes() {
        return 20L * 1024L * 1024L;
    }

    @Override
    public long maximumOutputBytes() {
        return 16L * 1024L;
    }

    @Override
    public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != stageCode()) {
            throw new IllegalArgumentException("input validate processor received wrong stage");
        }
        Map<String, Object> inputs = context.safeInputs();
        String contentType = requiredText(inputs, "inputContentType");
        String canonicalContentType = canonicalContentType(contentType);
        Set<String> allowedContentTypes = allowedContentTypes(inputs.get("allowedContentTypes"));
        Map<String, Long> maxBytesByContentType = maxBytesByContentType(context);
        List<FileParseArtifact> workspaceInputs = workspaceInputArtifacts(context);
        if (!workspaceInputs.isEmpty()) {
            return validateWorkspaceInputs(context, inputs, allowedContentTypes, maxBytesByContentType, workspaceInputs);
        }

        byte[] header = headerBytes(inputs.get("inputHeaderBase64"));
        String effectiveContentType = effectiveContentType(canonicalContentType, header, allowedContentTypes);
        validateSize(
                optionalLong(inputs.get("inputSizeBytes"), 0L),
                maxBytesForContentType(effectiveContentType, optionalLong(inputs.get("maxBytes"), Long.MAX_VALUE), maxBytesByContentType)
        );
        validateAllowedContentType(effectiveContentType, allowedContentTypes);
        FileParseInputInspection inspection = inputAdapterRegistry.require(effectiveContentType)
                .inspect(effectiveContentType, header);
        validateInspection(inputs, inspection);

        Map<String, Object> output = new LinkedHashMap<>(inputs);
        output.remove("inputHeaderBase64");
        output.put("inputContentType", inspection.canonicalContentType());
        output.put("inputContentTypes", List.of(inspection.canonicalContentType()));
        output.put("inputFileCount", 1);
        output.put("inputTotalSizeBytes", optionalLong(inputs.get("inputSizeBytes"), 0L));
        output.put("inputPageCount", inspection.pageCount());
        output.put("inputMaxPixelsPerPage", inspection.maxPixelsPerPage());
        output.put("inputLocallyProcessable", inspection.locallyProcessable());
        return FileParseProcessorResult.success(output);
    }

    private FileParseProcessorResult validateWorkspaceInputs(
            FileParseProcessorContext context,
            Map<String, Object> inputs,
            Set<String> allowedContentTypes,
            Map<String, Long> maxBytesByContentType,
            List<FileParseArtifact> workspaceInputs
    ) {
        if (artifactPort == null) {
            throw new IllegalStateException("file parse input validate artifact port is unavailable");
        }
        long maxBytes = optionalLong(inputs.get("maxBytes"), Long.MAX_VALUE);
        int maxPages = optionalInt(inputs.get("maxPages"), Integer.MAX_VALUE);
        long maxPixelsPerPage = optionalLong(inputs.get("maxPixelsPerPage"), Long.MAX_VALUE);
        int totalPages = 0;
        long totalSizeBytes = 0L;
        long highestPixelsPerPage = 0L;
        boolean locallyProcessable = true;
        Set<String> inspectedContentTypes = new java.util.TreeSet<>();
        String firstContentType = null;

        for (FileParseArtifact artifact : workspaceInputs) {
            String artifactContentType = canonicalContentType(artifact.contentType());
            validateSize(artifact.sizeBytes(), maxBytes);
            totalSizeBytes = Math.addExact(totalSizeBytes, artifact.sizeBytes());
            validateSize(totalSizeBytes, maxBytes);

            FileParseArtifactContent content = artifactPort.readContent(new ReadFileParseArtifactContentCommand(
                    context.tenantId(),
                    context.sourceAppId(),
                    context.requestId(),
                    artifact.fileCode(),
                    artifact.artifactRole(),
                    INPUT_VALIDATE_PURPOSE,
                    readAllowedContentTypes(artifactContentType, allowedContentTypes),
                    context.storageProof()
            ));
            requireContentMatches(artifact, content, artifactContentType);
            String effectiveContentType = effectiveContentType(artifactContentType, content.bytes(), allowedContentTypes);
            validateSize(artifact.sizeBytes(), maxBytesForContentType(effectiveContentType, maxBytes, maxBytesByContentType));
            validateAllowedContentType(effectiveContentType, allowedContentTypes);
            FileParseInputInspection inspection = inputAdapterRegistry.require(effectiveContentType)
                    .inspect(effectiveContentType, content.bytes());
            validateInspection(maxPages, maxPixelsPerPage, inspection);
            totalPages = Math.addExact(totalPages, inspection.pageCount());
            if (totalPages > maxPages) {
                throw new IllegalArgumentException("input pages exceed profile policy");
            }
            highestPixelsPerPage = Math.max(highestPixelsPerPage, inspection.maxPixelsPerPage());
            locallyProcessable = locallyProcessable && inspection.locallyProcessable();
            inspectedContentTypes.add(inspection.canonicalContentType());
            if (firstContentType == null) {
                firstContentType = inspection.canonicalContentType();
            }
        }

        Map<String, Object> output = new LinkedHashMap<>(inputs);
        output.remove("inputHeaderBase64");
        output.put("inputContentType", firstContentType);
        output.put("inputContentTypes", List.copyOf(inspectedContentTypes));
        output.put("inputFileCount", workspaceInputs.size());
        output.put("inputTotalSizeBytes", totalSizeBytes);
        output.put("inputSizeBytes", totalSizeBytes);
        output.put("inputPageCount", totalPages);
        output.put("inputMaxPixelsPerPage", highestPixelsPerPage);
        output.put("inputLocallyProcessable", locallyProcessable);
        return FileParseProcessorResult.success(output);
    }

    private static void validateSize(long inputSizeBytes, long maxBytes) {
        if (inputSizeBytes < 0) {
            throw new IllegalArgumentException("input size must not be negative");
        }
        if (inputSizeBytes > maxBytes) {
            throw new IllegalArgumentException("input size exceeds profile policy");
        }
    }

    private static long maxBytesForContentType(
            String contentType,
            long defaultMaxBytes,
            Map<String, Long> maxBytesByContentType
    ) {
        return maxBytesByContentType.getOrDefault(contentType, defaultMaxBytes);
    }

    private static void validateInspection(Map<String, Object> inputs, FileParseInputInspection inspection) {
        int maxPages = optionalInt(inputs.get("maxPages"), Integer.MAX_VALUE);
        long maxPixelsPerPage = optionalLong(inputs.get("maxPixelsPerPage"), Long.MAX_VALUE);
        validateInspection(maxPages, maxPixelsPerPage, inspection);
    }

    private static void validateInspection(
            int maxPages,
            long maxPixelsPerPage,
            FileParseInputInspection inspection
    ) {
        if (inspection.pageCount() > maxPages) {
            throw new IllegalArgumentException("input pages exceed profile policy");
        }
        if (inspection.maxPixelsPerPage() > maxPixelsPerPage) {
            throw new IllegalArgumentException("input pixels exceed profile policy");
        }
    }

    private static void validateAllowedContentType(String contentType, Set<String> allowedContentTypes) {
        if (!allowedContentTypes.isEmpty() && !allowedContentTypes.contains(contentType)) {
            throw new IllegalArgumentException("input content type is not allowed");
        }
    }

    private static List<FileParseArtifact> workspaceInputArtifacts(FileParseProcessorContext context) {
        if (context.workspace() == null) {
            return List.of();
        }
        return context.workspace().artifacts().stream()
                .filter(artifact -> artifact.artifactRole() == FileParseArtifactRole.INPUT)
                .sorted(java.util.Comparator.comparing(FileParseArtifact::artifactId))
                .toList();
    }

    private static Set<String> readAllowedContentTypes(String artifactContentType, Set<String> allowedContentTypes) {
        if (allowedContentTypes.isEmpty()) {
            return Set.of(artifactContentType);
        }
        if (isSniffableGenericContentType(artifactContentType, allowedContentTypes)) {
            java.util.LinkedHashSet<String> values = new java.util.LinkedHashSet<>(allowedContentTypes);
            values.add(artifactContentType);
            return Set.copyOf(values);
        }
        return allowedContentTypes;
    }

    private static String effectiveContentType(
            String declaredContentType,
            byte[] bytes,
            Set<String> allowedContentTypes
    ) {
        if (!OCTET_STREAM.equals(declaredContentType)) {
            return declaredContentType;
        }
        String detectedContentType = FileParseZipInspector.detectContentType(bytes);
        if (SNIFFABLE_CONTENT_TYPES.contains(detectedContentType)
                && (allowedContentTypes.isEmpty() || allowedContentTypes.contains(detectedContentType))) {
            return detectedContentType;
        }
        return declaredContentType;
    }

    private static boolean isSniffableGenericContentType(
            String declaredContentType,
            Set<String> allowedContentTypes
    ) {
        return OCTET_STREAM.equals(declaredContentType)
                && (allowedContentTypes.isEmpty()
                || allowedContentTypes.stream().anyMatch(SNIFFABLE_CONTENT_TYPES::contains));
    }

    private static void requireContentMatches(
            FileParseArtifact artifact,
            FileParseArtifactContent content,
            String artifactContentType
    ) {
        if (content == null) {
            throw new IllegalStateException("file parse input validate content port returned null");
        }
        if (!artifact.fileCode().equals(content.fileCode())) {
            throw new IllegalStateException("file parse input validate fileCode conflicts with workspace artifact");
        }
        if (!artifactContentType.equals(canonicalContentType(content.contentType()))) {
            throw new IllegalStateException("file parse input validate content type conflicts with workspace artifact");
        }
        if (artifact.sizeBytes() != content.sizeBytes()) {
            throw new IllegalStateException("file parse input validate size conflicts with workspace artifact");
        }
        if (!artifact.checksumSha256().equalsIgnoreCase(content.checksumSha256())) {
            throw new IllegalStateException("file parse input validate checksum conflicts with workspace artifact");
        }
    }

    private static byte[] headerBytes(Object value) {
        if (value instanceof byte[] bytes) {
            return bytes.clone();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Base64.getDecoder().decode(text);
        }
        throw new IllegalArgumentException("inputHeaderBase64 must not be blank");
    }

    private static Set<String> allowedContentTypes(Object value) {
        if (value == null) {
            return Set.of();
        }
        if (value instanceof Collection<?> values) {
            return values.stream()
                    .map(Object::toString)
                    .map(BuiltinInputValidateProcessor::canonicalContentType)
                    .collect(Collectors.toUnmodifiableSet());
        }
        throw new IllegalArgumentException("allowedContentTypes must be a collection");
    }

    private static Map<String, Long> maxBytesByContentType(FileParseProcessorContext context) {
        Map<String, Long> values = readMaxBytesByContentType(context.safeInputs().get("maxBytesByContentType"));
        if (!values.isEmpty()) {
            return values;
        }
        return readMaxBytesByContentType(context.safeParameters().get("maxBytesByContentType"));
    }

    private static Map<String, Long> readMaxBytesByContentType(Object value) {
        if (value == null) {
            return Map.of();
        }
        if (value instanceof Map<?, ?> values) {
            Map<String, Long> limits = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : values.entrySet()) {
                String contentType = canonicalContentType(Objects.toString(entry.getKey(), ""));
                long maxBytes = optionalLong(entry.getValue(), Long.MAX_VALUE);
                if (maxBytes < 0) {
                    throw new IllegalArgumentException("content type max bytes must not be negative");
                }
                limits.put(contentType, maxBytes);
            }
            return Map.copyOf(limits);
        }
        throw new IllegalArgumentException("maxBytesByContentType must be an object");
    }

    private static String requiredText(Map<String, Object> values, String fieldName) {
        Object value = values.get(fieldName);
        if (value == null || value.toString().isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.toString();
    }

    private static int optionalInt(Object value, int defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Integer.parseInt(text);
        }
        throw new IllegalArgumentException("numeric policy field is invalid");
    }

    private static long optionalLong(Object value, long defaultValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String text && !text.isBlank()) {
            return Long.parseLong(text);
        }
        throw new IllegalArgumentException("numeric policy field is invalid");
    }

    private static String canonicalContentType(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        String canonical = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        if (canonical.isBlank()) {
            throw new IllegalArgumentException("contentType must not be blank");
        }
        if ("application/x-zip-compressed".equals(canonical)
                || "application/zip-compressed".equals(canonical)
                || "application/x-zip".equals(canonical)
                || "multipart/x-zip".equals(canonical)) {
            return "application/zip";
        }
        return canonical;
    }
}
