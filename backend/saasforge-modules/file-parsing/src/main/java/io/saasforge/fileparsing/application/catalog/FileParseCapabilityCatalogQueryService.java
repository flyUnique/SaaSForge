package io.saasforge.fileparsing.application.catalog;

import io.saasforge.fileparsing.core.business.FileParseBusinessHandler;
import io.saasforge.fileparsing.core.business.FileParseBusinessHandlerRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionPolicyRegistry;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseInputAdapterRegistry;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import tools.jackson.databind.JsonNode;
import io.saasforge.fileparsing.port.FileParseExecutionPolicy;
import io.saasforge.fileparsing.port.FileParseStageProcessor;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class FileParseCapabilityCatalogQueryService {

    private final FileParseBusinessHandlerRegistry businessHandlerRegistry;
    private final FileParseProcessorRegistry processorRegistry;
    private final FileParseExecutionPolicyRegistry executionPolicyRegistry;
    private final FileParseInputAdapterRegistry inputAdapterRegistry;

    public FileParseCapabilityCatalogQueryService(
            FileParseBusinessHandlerRegistry businessHandlerRegistry,
            FileParseProcessorRegistry processorRegistry,
            FileParseExecutionPolicyRegistry executionPolicyRegistry,
            FileParseInputAdapterRegistry inputAdapterRegistry
    ) {
        this.businessHandlerRegistry = Objects.requireNonNull(businessHandlerRegistry, "businessHandlerRegistry");
        this.processorRegistry = Objects.requireNonNull(processorRegistry, "processorRegistry");
        this.executionPolicyRegistry = Objects.requireNonNull(executionPolicyRegistry, "executionPolicyRegistry");
        this.inputAdapterRegistry = Objects.requireNonNull(inputAdapterRegistry, "inputAdapterRegistry");
    }

    public record ToolOption(io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor descriptor,
            boolean requiresTargetBinding) {
        public ToolOption { Objects.requireNonNull(descriptor); }
    }

    /** Registered software capabilities only. Exact configured targets are qualified separately by the server compiler. */
    public io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage<ToolOption> tools(
            io.saasforge.fileparsing.core.toolflow.tool.FileParseToolRegistry tools, FileParseStageCode stage,
            io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.PortGrant capability,
            io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPageQuery page) {
        var values = tools.list().stream().map(io.saasforge.fileparsing.port.toolflow.FileParseTool::descriptor)
                .filter(value -> stage == null || value.allowedStages().contains(stage))
                .filter(value -> capability == null || value.portGrants().contains(capability))
                .map(value -> new ToolOption(value, value.effectClass()
                        != io.saasforge.fileparsing.core.toolflow.tool.FileParseToolDescriptor.EffectClass.PURE)).toList();
        int from = Math.toIntExact(Math.min(values.size(), page.offset()));
        int to = Math.toIntExact(Math.min(values.size(), page.offset() + page.pageSize()));
        return new io.saasforge.fileparsing.application.toolflow.query.FileParseFlowViews.FlowPage<>(
                values.subList(from, to), values.size(), page.pageNo(), page.pageSize());
    }

    public FileParseCapabilityCatalog catalog() {
        List<BusinessHandlerOption> handlers = businessHandlerRegistry.list().stream()
                .sorted(Comparator.comparing(FileParseBusinessHandler::handlerCode))
                .map(handler -> new BusinessHandlerOption(handler.handlerCode()))
                .toList();
        List<ProcessorOption> processors = processorRegistry.list().stream()
                .sorted(Comparator
                        .comparingInt((FileParseStageProcessor processor) -> processor.stageCode().ordinal())
                        .thenComparing(FileParseStageProcessor::processorCode)
                        .thenComparing(FileParseStageProcessor::processorVersion))
                .map(processor -> new ProcessorOption(
                        processor.processorCode(),
                        processor.processorVersion(),
                        processor.stageCode(),
                        Set.copyOf(processor.allowedTargets()),
                        processor.skippable(),
                        processor.descriptor().inputArtifactRoles().stream().map(Enum::name).collect(java.util.stream.Collectors.toUnmodifiableSet()),
                        processor.descriptor().outputArtifactRoles().stream().map(Enum::name).collect(java.util.stream.Collectors.toUnmodifiableSet()),
                        processor.descriptor().safeParameterSchema(),
                        processor.descriptor().mayCreateCheckpointTypes().stream().map(Enum::name).collect(java.util.stream.Collectors.toUnmodifiableSet()),
                        processor.descriptor().mayCreateGroups(),
                        processor.descriptor().mayCreateCandidateItems()
                ))
                .toList();
        List<RoutePolicyOption> routePolicies = executionPolicyRegistry.list().stream()
                .sorted(Comparator.comparing(FileParseExecutionPolicy::policyCode))
                .map(policy -> new RoutePolicyOption(policy.policyCode()))
                .toList();
        return new FileParseCapabilityCatalog(
                handlers,
                processors,
                routePolicies,
                inputAdapterRegistry.listContentTypes()
        );
    }

    public record FileParseCapabilityCatalog(
            List<BusinessHandlerOption> businessHandlers,
            List<ProcessorOption> processors,
            List<RoutePolicyOption> routePolicies,
            List<String> contentTypes
    ) {
        public FileParseCapabilityCatalog {
            businessHandlers = List.copyOf(Objects.requireNonNull(businessHandlers, "businessHandlers"));
            processors = List.copyOf(Objects.requireNonNull(processors, "processors"));
            routePolicies = List.copyOf(Objects.requireNonNull(routePolicies, "routePolicies"));
            contentTypes = List.copyOf(Objects.requireNonNull(contentTypes, "contentTypes"));
        }
    }

    public record BusinessHandlerOption(String handlerCode) {
        public BusinessHandlerOption {
            requireText(handlerCode, "handlerCode must not be blank");
        }
    }

    public record ProcessorOption(
            String processorCode,
            String processorVersion,
            FileParseStageCode stageCode,
            Set<FileParseExecutionTarget> allowedTargets,
            boolean skippable,
            Set<String> inputArtifactRoles,
            Set<String> outputArtifactRoles,
            JsonNode safeParameterSchema,
            Set<String> mayCreateCheckpointTypes,
            boolean mayCreateGroups,
            boolean mayCreateCandidateItems
    ) {
        public ProcessorOption(
                String processorCode,
                String processorVersion,
                FileParseStageCode stageCode,
                Set<FileParseExecutionTarget> allowedTargets,
                boolean skippable
        ) {
            this(
                    processorCode,
                    processorVersion,
                    stageCode,
                    allowedTargets,
                    skippable,
                    Set.of(),
                    Set.of(),
                    tools.jackson.databind.node.JsonNodeFactory.instance.objectNode().put("type", "object"),
                    Set.of(),
                    false,
                    false
            );
        }

        public ProcessorOption {
            requireText(processorCode, "processorCode must not be blank");
            requireText(processorVersion, "processorVersion must not be blank");
            Objects.requireNonNull(stageCode, "stageCode must not be null");
            allowedTargets = Set.copyOf(Objects.requireNonNull(allowedTargets, "allowedTargets"));
            if (allowedTargets.isEmpty()) {
                throw new IllegalArgumentException("allowedTargets must not be empty");
            }
            inputArtifactRoles = Set.copyOf(Objects.requireNonNull(inputArtifactRoles, "inputArtifactRoles"));
            outputArtifactRoles = Set.copyOf(Objects.requireNonNull(outputArtifactRoles, "outputArtifactRoles"));
            safeParameterSchema = Objects.requireNonNull(safeParameterSchema, "safeParameterSchema").deepCopy();
            mayCreateCheckpointTypes = Set.copyOf(Objects.requireNonNull(mayCreateCheckpointTypes, "mayCreateCheckpointTypes"));
        }

        @Override
        public JsonNode safeParameterSchema() {
            return safeParameterSchema.deepCopy();
        }
    }

    public record RoutePolicyOption(String policyCode) {
        public RoutePolicyOption {
            requireText(policyCode, "policyCode must not be blank");
        }
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(message);
        }
    }
}
