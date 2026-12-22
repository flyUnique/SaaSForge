package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.SandboxStageExecutorPort;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

public final class FileParseProcessorRegistry {

    private final Map<ProcessorKey, FileParseStageProcessor> processors;
    private final Optional<SandboxStageExecutorPort> sandboxExecutor;

    public FileParseProcessorRegistry(
            Collection<FileParseStageProcessor> processors,
            Optional<SandboxStageExecutorPort> sandboxExecutor
    ) {
        Map<ProcessorKey, FileParseStageProcessor> indexed = new LinkedHashMap<>();
        if (processors != null) {
            for (FileParseStageProcessor processor : processors) {
                Objects.requireNonNull(processor, "stage processor must not be null");
                FileParseProcessorDescriptor descriptor = descriptor(processor);
                String processorCode = requireCode(descriptor.processorCode(), "processor code must be non-blank and trimmed");
                String processorVersion = requireCode(descriptor.processorVersion(), "processor version must be non-blank and trimmed");
                Set<FileParseExecutionTarget> allowedTargets = descriptor.supportedTargets();
                if (allowedTargets == null || allowedTargets.isEmpty() || containsNull(allowedTargets)) {
                    throw new IllegalArgumentException("processor allowed targets must not be empty");
                }
                ProcessorKey key = new ProcessorKey(processorCode, processorVersion);
                if (indexed.putIfAbsent(key, processor) != null) {
                    throw new IllegalArgumentException("duplicate stage processor: " + processorCode + "@" + processorVersion);
                }
            }
        }
        this.processors = Map.copyOf(indexed);
        this.sandboxExecutor = sandboxExecutor == null ? Optional.empty() : sandboxExecutor;
    }

    public List<FileParseStageProcessor> list() {
        return List.copyOf(processors.values());
    }

    public Optional<FileParseStageProcessor> resolve(
            String processorCode,
            String processorVersion,
            FileParseExecutionTarget target
    ) {
        if (processorCode == null || processorCode.isBlank()
                || processorVersion == null || processorVersion.isBlank()
                || target == null) {
            return Optional.empty();
        }
        FileParseStageProcessor processor = processors.get(new ProcessorKey(processorCode, processorVersion));
        if (processor == null || !processor.descriptor().supportedTargets().contains(target)) {
            return Optional.empty();
        }
        if (target == FileParseExecutionTarget.SANDBOX && sandboxExecutor.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(processor);
    }

    public Optional<FileParseStageProcessor> find(String processorCode, String processorVersion) {
        if (processorCode == null || processorCode.isBlank()
                || processorVersion == null || processorVersion.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(processors.get(new ProcessorKey(processorCode, processorVersion)));
    }

    public FileParseStageProcessor require(
            String processorCode,
            String processorVersion,
            FileParseExecutionTarget target
    ) {
        return resolve(processorCode, processorVersion, target)
                .orElseThrow(() -> new IllegalArgumentException(
                        "file parse stage processor unavailable: " + processorCode + "@" + processorVersion + " target=" + target
                ));
    }

    public Optional<SandboxStageExecutorPort> sandboxExecutor() {
        return sandboxExecutor;
    }

    private static String requireCode(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
        return value;
    }

    private static boolean containsNull(Set<FileParseExecutionTarget> values) {
        for (FileParseExecutionTarget value : values) {
            if (value == null) {
                return true;
            }
        }
        return false;
    }

    private static FileParseProcessorDescriptor descriptor(FileParseStageProcessor processor) {
        try {
            FileParseProcessorDescriptor descriptor = processor.descriptor();
            if (descriptor == null) {
                throw new IllegalArgumentException("processor descriptor must not be null");
            }
            return descriptor;
        } catch (IllegalArgumentException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("processor descriptor must be declared", exception);
        }
    }

    private record ProcessorKey(String processorCode, String processorVersion) {
    }
}
