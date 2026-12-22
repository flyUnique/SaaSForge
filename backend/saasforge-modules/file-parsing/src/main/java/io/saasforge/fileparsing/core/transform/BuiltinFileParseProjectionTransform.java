package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseProjectionTransform;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Locale;

/** The same builtin algorithms serve ordinary execution and all proof replays. */
public final class BuiltinFileParseProjectionTransform implements FileParseProjectionTransform {
    private final FileParseProjectionDescriptor descriptor;
    private final FileParseTransformEngine engine;
    private final ObjectMapper mapper;
    public BuiltinFileParseProjectionTransform(FileParseStageCode stage, ObjectMapper mapper) {
        this.mapper = mapper;
        this.engine = new FileParseTransformEngine(mapper);
        String code = "builtin." + stage.name().toLowerCase(Locale.ROOT);
        // Versioned algorithm contract. Changing behavior requires a new version/digest.
        this.descriptor = new FileParseProjectionDescriptor(code, "1", FileParseImplementationDigests.of(BuiltinFileParseProjectionTransform.class, FileParseTransformEngine.class,
                PointerMapping.class, JsonAggregation.class, TransformRules.class,
                io.saasforge.fileparsing.core.profile.FileParseSchemaValueNormalizer.class,
                io.saasforge.common.json.JsonContractSupport.class), stage, mapper.readTree("{\"type\":\"object\"}"), FileParseProjectionDescriptor.Limits.DEFAULT);
    }
    @Override public FileParseProjectionDescriptor descriptor() { return descriptor; }
    @Override public FileParseTransformEngine.Result execute(FileParseProjectionInput input) {
        var configured = input.parameters().get("rules");
        ObjectNode rules = configured == null || configured.isNull() ? mapper.createObjectNode().put("version",
                "builtin-" + descriptor.stage().name().toLowerCase(Locale.ROOT) + "-1") : (ObjectNode) configured.deepCopy();
        if (descriptor.stage() == FileParseStageCode.AGGREGATE)
            return engine.aggregate(input.candidates().stream().map(FileParseProjectionInput.Candidate::value).toList(), rules);
        rules.set("sourceRefs", mapper.valueToTree(input.candidates().getFirst().sourceRefs()));
        var value = input.candidates().getFirst().value();
        return descriptor.stage() == FileParseStageCode.CLEAN ? engine.clean(value, rules)
                : rules.has("fields") ? engine.map(value, rules) : new FileParseTransformEngine.Result(value, List.of(), List.of());
    }
}
