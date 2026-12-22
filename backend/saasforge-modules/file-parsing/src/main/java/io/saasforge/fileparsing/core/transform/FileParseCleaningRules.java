package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.quality.QualityJsonBounds;
import tools.jackson.core.JsonPointer;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Published business text rules captured in a verified document root plan. */
public final class FileParseCleaningRules {
    public static final String CODE = "document.rule-clean";
    public static final String VERSION = "1";

    static final String RUNTIME_PARAMETER = "frozenCleaningRules";
    private static final int MAXIMUM_RULES = 256;
    private static final int MAXIMUM_BYTES = 128 * 1024;
    private static final Set<String> SNAPSHOT_FIELDS = Set.of("version", "digest", "rules");
    private static final Set<String> RULE_FIELDS = Set.of("id", "path", "match", "text", "replacement");
    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() { };

    private final String version;
    private final List<Rule> rules;

    private FileParseCleaningRules(String version, List<Rule> rules) {
        this.version = version;
        this.rules = List.copyOf(rules);
    }

    public static FileParseCleaningRules validate(JsonNode snapshot) {
        QualityJsonBounds.requireObject(snapshot, SNAPSHOT_FIELDS);
        QualityJsonBounds.requireBounded(snapshot, 4, 2_000, MAXIMUM_BYTES);
        String version = code(snapshot, "version");
        String digest = text(snapshot, "digest", 64);
        JsonNode rules = snapshot.path("rules");
        if (!digest.matches("[a-f0-9]{64}") || !rules.isArray() || rules.size() > MAXIMUM_RULES
                || CanonicalJson.toCanonicalBytes(snapshot).length > MAXIMUM_BYTES
                || !CanonicalJson.sha256Hex(rules).equals(digest)) {
            throw new IllegalArgumentException("invalid frozen cleaning rule set or digest");
        }
        List<Rule> parsed = new ArrayList<>(rules.size());
        Set<String> ids = new HashSet<>();
        for (JsonNode rule : rules) {
            QualityJsonBounds.requireObject(rule, RULE_FIELDS);
            String id = code(rule, "id");
            String field = text(rule, "path", 1024);
            String value = text(rule, "text", 4096);
            if (!ids.add(id) || !field.startsWith("/") || field.matches("(?s).*~(?![01]).*") || value.isEmpty()) {
                throw new IllegalArgumentException("cleaning rules require unique ids, field pointers and nonempty match text");
            }
            parsed.add(new Rule(id, JsonPointer.compile(field), Match.valueOf(text(rule, "match", 8)),
                    value, text(rule, "replacement", 4096)));
        }
        return new FileParseCleaningRules(version, parsed);
    }

    public static boolean isRuleClean(StageDefinition stage) {
        return isRuleClean(stage.processorCode(), stage.processorVersion());
    }

    public static boolean isRuleClean(String code, String version) {
        return CODE.equals(code) && VERSION.equals(version);
    }

    /**
     * Build execution parameters from the verified root, independently of the published Profile binding.
     * A repair changes only the selected source result. The original root owns the rule snapshot.
     */
    public static StageDefinition bind(StageDefinition stage, FileParseUnitSnapshot selected, FileParseUnitSnapshot root,
            ObjectMapper mapper, FileParseProjectionTransformRegistry transforms) {
        if (!isRuleClean(stage)) return stage;
        transforms.verify(stage);
        if (!stage.safeParameters().isEmpty() || !sameDocumentRoot(selected, root) || root.plan().routingBinding() == null) {
            throw new IllegalArgumentException("rule CLEAN requires a verified route root and empty Profile parameters");
        }
        JsonNode snapshot = root.plan().routingBinding().cleaning();
        validate(snapshot);
        var effectiveParameters = Map.<String, Object>of(RUNTIME_PARAMETER, mapper.convertValue(snapshot, JSON_OBJECT));
        return transforms.freeze(new StageDefinition(stage.stageCode(), stage.processorCode(), stage.processorVersion(),
                stage.routePolicyCode(), stage.weight(), stage.skipped(), effectiveParameters));
    }

    private static boolean sameDocumentRoot(FileParseUnitSnapshot selected, FileParseUnitSnapshot root) {
        if (selected == null || root == null || root.plan().kind() != FileParseUnitKind.ROOT
                || root.state() != FileParseUnitSnapshot.State.SUCCEEDED || !root.scope().equals(selected.scope())
                || !root.plan().groupId().equals(selected.plan().groupId())
                || !root.plan().profileVersionId().equals(selected.plan().profileVersionId())
                || !root.plan().businessHandlerCode().equals(selected.plan().businessHandlerCode())) {
            return false;
        }
        return switch (selected.plan().kind()) {
            case ROOT -> root.unitId().equals(selected.unitId()) && root.plan().equals(selected.plan());
            case REPAIR -> root.plan().unitCode().equals(selected.plan().parentUnitCode())
                    && root.generation() == selected.plan().repairSource().parentGeneration()
                    && root.attempt() == selected.plan().repairSource().parentAttempt()
                    && root.resultDigest().equals(selected.plan().repairSource().parentResultDigest());
            case STRATEGY -> false;
        };
    }

    String version() { return version; }
    List<Rule> rules() { return rules; }

    private static String code(JsonNode object, String field) {
        String code = text(object, field, 128);
        if (!code.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) {
            throw new IllegalArgumentException("cleaning version and rule ids must be explicit codes");
        }
        return code;
    }

    private static String text(JsonNode object, String field, int maximumLength) {
        JsonNode value = object.path(field);
        if (!value.isString() || value.stringValue().length() > maximumLength) {
            throw new IllegalArgumentException("invalid cleaning rule field: " + field);
        }
        return value.stringValue();
    }

    enum Match { EXACT, PREFIX, CONTAINS }

    record Rule(String id, JsonPointer field, Match match, String text, String replacement) { }
}
