package io.saasforge.fileparsing.core.stage;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;

import java.util.Objects;
import java.util.Set;

/**
 * Static, safe capability contract exposed by a stage processor.
 */
public final class FileParseProcessorDescriptor {

    private final String processorCode;
    private final String processorVersion;
    private final FileParseStageCode stageCode;
    private final Set<FileParseExecutionTarget> supportedTargets;
    private final FileParseArtifactContract artifactContract;
    private final JsonNode safeParameterSchema;
    private final Set<FileParseCheckpointType> mayCreateCheckpointTypes;
    private final boolean mayCreateGroups;
    private final boolean mayCreateCandidateItems;
    private final boolean skippable;
    private final Set<FileParseContentFailureReason> contentFailureReasons;

    public FileParseProcessorDescriptor(
            String processorCode,
            String processorVersion,
            FileParseStageCode stageCode,
            Set<FileParseExecutionTarget> supportedTargets,
            Set<FileParseArtifactRole> inputArtifactRoles,
            Set<FileParseArtifactRole> outputArtifactRoles,
            JsonNode safeParameterSchema,
            Set<FileParseCheckpointType> mayCreateCheckpointTypes,
            boolean mayCreateGroups,
            boolean mayCreateCandidateItems,
            boolean skippable,
            Set<FileParseContentFailureReason> contentFailureReasons
    ) {
        this.processorCode = requiredText(processorCode, "processorCode");
        this.processorVersion = requiredText(processorVersion, "processorVersion");
        this.stageCode = Objects.requireNonNull(stageCode, "stageCode must not be null");
        this.supportedTargets = immutableTargets(supportedTargets);
        this.artifactContract = new FileParseArtifactContract(inputArtifactRoles, outputArtifactRoles);
        if (safeParameterSchema == null || !safeParameterSchema.isObject()) {
            throw new IllegalArgumentException("safeParameterSchema must be a JSON object");
        }
        this.safeParameterSchema = safeParameterSchema.deepCopy();
        this.mayCreateCheckpointTypes = immutableCheckpointTypes(mayCreateCheckpointTypes);
        this.mayCreateGroups = mayCreateGroups;
        this.mayCreateCandidateItems = mayCreateCandidateItems;
        this.skippable = skippable;
        this.contentFailureReasons = Set.copyOf(Objects.requireNonNull(contentFailureReasons));
        if (!this.contentFailureReasons.isEmpty() && stageCode != FileParseStageCode.EXTRACT)
            throw new IllegalArgumentException("only extractors may declare content failure reasons");
    }

    public static Builder builder(String processorCode, String processorVersion, FileParseStageCode stageCode) {
        return new Builder(processorCode, processorVersion, stageCode);
    }

    public String processorCode() { return processorCode; }
    public String processorVersion() { return processorVersion; }
    public FileParseStageCode stageCode() { return stageCode; }
    public Set<FileParseExecutionTarget> supportedTargets() { return supportedTargets; }
    public Set<FileParseArtifactRole> inputArtifactRoles() { return artifactContract.inputArtifactRoles(); }
    public Set<FileParseArtifactRole> outputArtifactRoles() { return artifactContract.outputArtifactRoles(); }
    public FileParseArtifactContract artifactContract() { return artifactContract; }
    public JsonNode safeParameterSchema() { return safeParameterSchema.deepCopy(); }
    public Set<FileParseCheckpointType> mayCreateCheckpointTypes() { return mayCreateCheckpointTypes; }
    public boolean mayCreateGroups() { return mayCreateGroups; }
    public boolean mayCreateCandidateItems() { return mayCreateCandidateItems; }
    public boolean skippable() { return skippable; }
    public Set<FileParseContentFailureReason> contentFailureReasons() { return contentFailureReasons; }

    private static String requiredText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must be non-blank and trimmed");
        }
        return value;
    }

    private static Set<FileParseExecutionTarget> immutableTargets(Set<FileParseExecutionTarget> targets) {
        if (targets == null || targets.isEmpty() || targets.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("supportedTargets must not be empty or contain null");
        }
        return Set.copyOf(targets);
    }

    private static Set<FileParseCheckpointType> immutableCheckpointTypes(Set<FileParseCheckpointType> types) {
        if (types != null && types.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("mayCreateCheckpointTypes must not contain null");
        }
        return types == null ? Set.of() : Set.copyOf(types);
    }

    public static final class Builder {
        private final String processorCode;
        private final String processorVersion;
        private final FileParseStageCode stageCode;
        private Set<FileParseExecutionTarget> supportedTargets = Set.of(FileParseExecutionTarget.IN_PROCESS);
        private Set<FileParseArtifactRole> inputRoles = Set.of();
        private Set<FileParseArtifactRole> outputRoles = Set.of();
        private JsonNode safeParameters = JsonNodeFactory.instance.objectNode().put("type", "object");
        private Set<FileParseCheckpointType> checkpointTypes = Set.of();
        private boolean groups;
        private boolean candidateItems;
        private boolean skippable;
        private Set<FileParseContentFailureReason> contentFailures = Set.of();

        private Builder(String processorCode, String processorVersion, FileParseStageCode stageCode) {
            this.processorCode = processorCode;
            this.processorVersion = processorVersion;
            this.stageCode = stageCode;
        }

        public Builder supportedTargets(Set<FileParseExecutionTarget> values) { this.supportedTargets = values; return this; }
        public Builder inputRoles(Set<FileParseArtifactRole> values) { this.inputRoles = values; return this; }
        public Builder outputRoles(Set<FileParseArtifactRole> values) { this.outputRoles = values; return this; }
        public Builder safeParameters(JsonNode value) { this.safeParameters = value; return this; }
        public Builder checkpointTypes(Set<FileParseCheckpointType> values) { this.checkpointTypes = values; return this; }
        public Builder groups(boolean value) { this.groups = value; return this; }
        public Builder candidateItems(boolean value) { this.candidateItems = value; return this; }
        public Builder skippable(boolean value) { this.skippable = value; return this; }
        public Builder contentFailures(Set<FileParseContentFailureReason> values) { this.contentFailures = values; return this; }

        public FileParseProcessorDescriptor build() {
            return new FileParseProcessorDescriptor(processorCode, processorVersion, stageCode, supportedTargets,
                    inputRoles, outputRoles, safeParameters, checkpointTypes, groups, candidateItems, skippable, contentFailures);
        }
    }
}
