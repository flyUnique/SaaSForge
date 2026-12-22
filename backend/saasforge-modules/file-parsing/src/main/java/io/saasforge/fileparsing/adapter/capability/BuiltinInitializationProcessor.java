package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseInitializationContributor;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.common.json.JsonValues;
import tools.jackson.databind.json.JsonMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class BuiltinInitializationProcessor implements FileParseStageProcessor {
    private final List<FileParseInitializationContributor> contributors;
    public BuiltinInitializationProcessor(List<FileParseInitializationContributor> contributors) {
        this.contributors = List.copyOf(contributors);
    }
    @Override public FileParseProcessorDescriptor descriptor() {
        return FileParseProcessorDescriptor.builder("builtin.initialize", "1", FileParseStageCode.INITIALIZE)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).build();
    }
    @Override public long maximumInputBytes() { return 1024 * 1024; }
    @Override public long maximumOutputBytes() { return 1024 * 1024; }
    @Override public FileParseProcessorResult execute(FileParseProcessorContext context) {
        if (context.stageCode() != FileParseStageCode.INITIALIZE) throw new IllegalArgumentException("initialization stage mismatch");
        Map<String, Object> configuration = new LinkedHashMap<>();
        configuration.put("profileVersionId", context.requireWorkspace().request().profileVersionId().toString());
        Map<String, Object> contributions = new LinkedHashMap<>();
        for (var contributor : contributors) {
            String code = contributor.code();
            if (code == null || !code.matches("[a-z][a-z0-9._-]{0,79}") || contributions.containsKey(code)) {
                throw new IllegalArgumentException("initialization contributors require unique registered codes");
            }
            Map<String, Object> snapshot = JsonValues.immutableJsonMap(contributor.snapshot(context), "initialization snapshot");
            if (!(snapshot.get("version") instanceof String version) || version.isBlank()) {
                throw new IllegalArgumentException("initialization snapshot requires explicit version");
            }
            contributions.put(code, snapshot);
        }
        configuration.put("contributions", Map.copyOf(contributions));
        configuration.put("configurationDigest", CanonicalJson.sha256Hex(new JsonMapper().valueToTree(configuration)));
        Map<String, Object> output = new LinkedHashMap<>(context.safeInputs());
        output.put("parseContext", JsonValues.immutableJsonMap(configuration, "parseContext"));
        return FileParseProcessorResult.success(output);
    }
}
