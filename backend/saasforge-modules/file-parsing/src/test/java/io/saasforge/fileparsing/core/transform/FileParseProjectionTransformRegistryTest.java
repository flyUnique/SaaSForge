package io.saasforge.fileparsing.core.transform;

import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition.StageDefinition;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.port.FileParseProjectionTransform;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseProjectionTransformRegistryTest {
    private final JsonMapper mapper = new JsonMapper();
    private final CustomMoneyTransform money = new CustomMoneyTransform();
    private final FileParseProjectionTransformRegistry registry = new FileParseProjectionTransformRegistry(List.of(money), mapper);

    @Test void allPublishedTransformsRequireFrozenBinding() {
        var builtins = FileParseProjectionTransformRegistry.builtins(mapper);
        var author = new StageDefinition(FileParseStageCode.CLEAN, "builtin.clean", "1", "local", 10, false, Map.of());
        assertThat(builtins.freeze(author).frozenTransform()).isNotNull();
        assertThatThrownBy(() -> builtins.verify(author)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("binding");
        builtins.verify(builtins.freeze(author));
    }

    @Test void duplicateIdentityUnknownVersionAndSchemaMismatchAreRejected() {
        assertThatThrownBy(() -> new FileParseProjectionTransformRegistry(List.of(money, money), mapper)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> registry.require("custom.money", "latest")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> registry.freeze(stage(Map.of("unknown", true)))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void frozenImplementationSchemaAndConfigurationCannotDrift() {
        var frozen = registry.freeze(stage(Map.of()));
        var different = new FileParseProjectionTransformRegistry(List.of(plugin("b".repeat(64), input -> money.execute(input))), mapper);
        assertThatThrownBy(() -> different.execute(frozen, input())).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("drift");
        var fake = new FileParseTransformBinding("custom.money", "1", "f".repeat(64), FileParseStageCode.MAP,
                frozen.frozenTransform().parameterSchemaDigest(), frozen.frozenTransform().configurationDigest(), frozen.frozenTransform().descriptorDigest());
        assertThatThrownBy(() -> registry.freeze(new StageDefinition(FileParseStageCode.MAP, "custom.money", "1", "local", 1, false, Map.of(), fake)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> registry.execute(stage(Map.of()), input())).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("binding");
    }

    @Test void inputAndOutputAreImmutableAndBlockingProblemsCannotDisappear() {
        var source = mapper.readTree("{\"raw\":\"12.50\"}");
        var retained = new FileParseTransformEngine.Problem("EXISTING_BLOCK", "/raw", "blocked", true, null);
        var input = new FileParseProjectionInput(List.of(new FileParseProjectionInput.Candidate("p1", List.of("artifact:1"), source)),
                mapper.createObjectNode(), List.of(retained));
        ((tools.jackson.databind.node.ObjectNode) source).put("raw", "99");
        ((tools.jackson.databind.node.ObjectNode) input.candidates().getFirst().value()).put("raw", "88");
        var result = registry.execute(registry.freeze(stage(Map.of())), input);
        assertThat(result.value().path("amount").decimalValue()).isEqualByComparingTo("12.50");
        assertThat(result.problems()).containsExactly(retained);
        ((tools.jackson.databind.node.ObjectNode) result.value()).put("amount", 0);
        assertThat(result.value().path("amount").decimalValue()).isEqualByComparingTo("12.50");
    }

    @Test void manufacturedSourcesPointersAndPrivateCandidateKeysAreRejected() {
        for (var invalid : List.<Function<FileParseProjectionInput, FileParseTransformEngine.Result>>of(
                value -> result(mapper.readTree("{\"_fileParseQualityProof\":{\"decision\":\"ACCEPT\"}}"), List.of(), List.of()),
                value -> result(mapper.readTree("{\"unitCode\":\"made-up\"}"), List.of(), List.of()),
                value -> result(mapper.createObjectNode(), List.of(trace("/missing", List.of("artifact:1"))), List.of()),
                value -> result(mapper.createObjectNode(), List.of(trace("/raw", List.of("artifact:999"))), List.of()))) {
            var guarded = new FileParseProjectionTransformRegistry(List.of(plugin("a".repeat(64), invalid)), mapper);
            assertThatThrownBy(() -> guarded.execute(guarded.freeze(stage(Map.of())), input())).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void deferredMappingRequiresActualScalarSourceAndCannotMasqueradeAsContentFailure() {
        var valid = new FileParseTransformEngine.Problem("MAPPING_REPAIR_REQUIRED", "/amount", "needs repair", false,
                new FileParseTransformEngine.DeferredConversion("/raw", mapper.valueToTree("12.50"), "amount"));
        var forged = new FileParseTransformEngine.Problem("MAPPING_REPAIR_REQUIRED", "/amount", "needs repair", false,
                new FileParseTransformEngine.DeferredConversion("/raw", mapper.valueToTree("fake"), "amount"));
        var pending = new FileParseProjectionTransformRegistry(List.of(plugin("a".repeat(64), ignored -> result(mapper.createObjectNode(), List.of(), List.of(valid)))), mapper);
        assertThat(pending.execute(pending.freeze(stage(Map.of())), input()).problems()).containsExactly(valid);
        for (var problem : List.of(forged, new FileParseTransformEngine.Problem("CONTENT_FAILURE", "", "fake", true, null),
                new FileParseTransformEngine.Problem("ACCEPT", "", "fake", false, null))) {
            var guarded = new FileParseProjectionTransformRegistry(List.of(plugin("a".repeat(64), ignored -> result(mapper.createObjectNode(), List.of(), List.of(problem)))), mapper);
            assertThatThrownBy(() -> guarded.execute(guarded.freeze(stage(Map.of())), input())).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void nonDeterminismIsRejectedBeforeProducingAnExecutionFact() {
        var counter = new AtomicInteger();
        var guarded = new FileParseProjectionTransformRegistry(List.of(plugin("a".repeat(64), ignored ->
                result(mapper.createObjectNode().put("amount", counter.incrementAndGet()), List.of(), List.of()))), mapper);
        assertThatThrownBy(() -> guarded.execute(guarded.freeze(stage(Map.of())), input()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("non-deterministic");
    }

    @Test void aggregateInputUsesStableRootOrder() {
        var reversed = new FileParseProjectionInput(List.of(new FileParseProjectionInput.Candidate("p2", List.of("artifact:2"), mapper.createObjectNode()),
                new FileParseProjectionInput.Candidate("p1", List.of("artifact:1"), mapper.createObjectNode())), mapper.createObjectNode(), List.of());
        assertThat(reversed.candidates()).extracting(FileParseProjectionInput.Candidate::rootCode).containsExactly("p1", "p2");
    }

    @Test void normalizedSourceExpansionCannotExceedDefaultNodeBudget() {
        assertExpandedResultRejected(FileParseProjectionDescriptor.Limits.DEFAULT, 30, 6000, List.of());
    }

    @Test void normalizedSourceExpansionCannotExceedPluginNodeBudget() {
        assertExpandedResultRejected(new FileParseProjectionDescriptor.Limits(20000, 64, 100, 100, 20), 20, 4, List.of());
    }

    @Test void retainedProblemsCountAgainstTheActualReturnedResultBudget() {
        var retained = java.util.stream.IntStream.range(0, 8).mapToObj(i ->
                new FileParseTransformEngine.Problem("EXISTING_" + i, "/raw", "blocked", true, null)).toList();
        assertExpandedResultRejected(new FileParseProjectionDescriptor.Limits(20000, 64, 100, 100, 20), 1, 5, retained);
    }

    private void assertExpandedResultRejected(FileParseProjectionDescriptor.Limits limits, int references, int traceCount,
            List<FileParseTransformEngine.Problem> retained) {
        var plugin = new FileParseProjectionTransform() {
            @Override public FileParseProjectionDescriptor descriptor() {
                return new FileParseProjectionDescriptor("custom.money", "1", "a".repeat(64), FileParseStageCode.MAP,
                        money.descriptor().parameterSchema(), limits);
            }
            @Override public FileParseTransformEngine.Result execute(FileParseProjectionInput input) {
                return result(mapper.readTree("{\"amount\":12.50}"), java.util.Collections.nCopies(traceCount, trace("/raw", List.of())), List.of());
            }
        };
        var bounded = new FileParseProjectionTransformRegistry(List.of(plugin), mapper);
        var refs = java.util.stream.IntStream.rangeClosed(1, references).mapToObj(i -> "artifact:" + i).toList();
        var input = new FileParseProjectionInput(List.of(new FileParseProjectionInput.Candidate("p1", refs,
                mapper.readTree("{\"raw\":\"12.50\"}"))), mapper.createObjectNode(), retained);
        assertThatThrownBy(() -> bounded.execute(bounded.freeze(stage(Map.of())), input))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("budget");
    }

    private StageDefinition stage(Map<String, Object> parameters) { return new StageDefinition(FileParseStageCode.MAP, "custom.money", "1", "local", 1, false, parameters); }
    private FileParseProjectionInput input() { return new FileParseProjectionInput(List.of(new FileParseProjectionInput.Candidate("p1", List.of("artifact:1"), mapper.readTree("{\"raw\":\"12.50\"}"))), mapper.createObjectNode(), List.of()); }
    private FileParseTransformEngine.Result result(JsonNode value, List<FileParseTransformEngine.Trace> traces, List<FileParseTransformEngine.Problem> problems) { return new FileParseTransformEngine.Result(value, traces, problems); }
    private FileParseTransformEngine.Trace trace(String source, List<String> refs) { return new FileParseTransformEngine.Trace(source, "/amount", "amount", "1", FileParseTransformEngine.Operation.MAP, refs, mapper.valueToTree("12.50"), mapper.valueToTree(12.5)); }
    private FileParseProjectionTransform plugin(String digest, Function<FileParseProjectionInput, FileParseTransformEngine.Result> execute) {
        return new FileParseProjectionTransform() {
            @Override public FileParseProjectionDescriptor descriptor() { return new FileParseProjectionDescriptor("custom.money", "1", digest, FileParseStageCode.MAP, money.descriptor().parameterSchema(), FileParseProjectionDescriptor.Limits.DEFAULT); }
            @Override public FileParseTransformEngine.Result execute(FileParseProjectionInput input) { return execute.apply(input); }
        };
    }
}
