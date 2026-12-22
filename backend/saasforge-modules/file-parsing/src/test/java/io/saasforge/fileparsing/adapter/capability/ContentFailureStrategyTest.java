package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.quality.FileParseContentProblem;
import io.saasforge.fileparsing.core.quality.QualityStrategyFixture;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static io.saasforge.fileparsing.core.quality.QualityStrategyFixture.result;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContentFailureStrategyTest {
    @Test
    void contentFailureSelectsCompressedInputAndRecoveryPreservesOriginalRoot() {
        var f = new QualityStrategyFixture(true);
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), ignored -> {
            f.artifact(801L, 11L, FileParseArtifactRole.OCR_RAW); throw missing();
        });
        f.delegate("second", context -> {
            assertThat(context.requireWorkspace().artifacts()).singleElement().satisfies(image -> {
                assertThat(image.artifactId()).isNotEqualTo(101L);
                assertThat(image.width()).isEqualTo(10);
                assertThat(image.height()).isEqualTo(10);
            });
            return result("OK", 802L);
        });
        var configured = new java.util.ArrayList<>(policies(true));
        var second = new LinkedHashMap<>(configured.get(1));
        second.put("inputRecipe", Map.of("code", "compressed", "version", "1", "steps", List.of(Map.of(
                "operation", f.mapper.convertValue(io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation.descriptor(), Map.class),
                "parameters", Map.of("maxWidth", 10, "maxHeight", 10)))));
        configured.set(1, second);
        var context = f.context(11L, configured);
        var original = f.units.findByRequest(scope()).getFirst().plan();
        var output = f.strategy.execute(context);
        var child = f.units.findAttempts(scope(), "root-1").stream()
                .filter(value -> value.state() == FileParseUnitSnapshot.State.SUCCEEDED).findFirst().orElseThrow();
        assertThat(child.plan().artifactIds()).doesNotContain(101L);
        assertThat(child.plan().inputDigest()).isNotEqualTo(original.inputDigest());
        assertThat(f.units.findByRequest(scope()).getFirst().plan()).isEqualTo(original);
        f.strategy.execute(context);
        assertThat(f.calls).containsExactly("first", "second");
        assertThat(f.imageCalls).hasValue(1);
        f.proofs.verifyRoot(f.finish(output));
    }

    @Test
    void laterScopeAndTableHardErrorsNeverCallTheFallbackProvider() {
        for (boolean hardFirst : List.of(false, true)) {
            for (var input : List.of(io.saasforge.fileparsing.core.layout.LayoutProblemRegressionInputs.scope(hardFirst),
                    io.saasforge.fileparsing.core.layout.LayoutProblemRegressionInputs.table(hardFirst),
                    io.saasforge.fileparsing.core.layout.LayoutProblemRegressionInputs.mixedScopeReasons())) {
                var f = new QualityStrategyFixture();
                f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING, FileParseContentFailureReason.AMBIGUOUS_LAYOUT), ignored -> {
                    f.artifact(801L, 11L, FileParseArtifactRole.OCR_RAW);
                    var result = new io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine().extract(input.layout(), input.rules());
                    var provider = new io.saasforge.ocr.domain.OcrProviderResult("fixture", "document", List.of(), List.of(), List.of(), List.of(),
                            input.layout(), new io.saasforge.ocr.domain.OcrNativeEvidence("fixture", "1", "text", input.nativePayload()));
                    var source = f.artifacts.stream().filter(a -> a.artifactId().equals(101L)).findFirst().orElseThrow();
                    var raw = f.artifacts.stream().filter(a -> a.artifactId().equals(801L)).findFirst().orElseThrow();
                    var claim = LayoutContentFailures.classify(new DocumentOcrExtractProcessor.OcrPageResult(provider, raw, source),
                            result.issues(), "FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING", f.mapper);
                    if (claim.isPresent()) throw claim.get();
                    throw new FileParseStageExecutionException("FILE_PARSE_LAYOUT_HARD_ERROR", false);
                });
                f.delegate("second", ignored -> result("OK", 802L));
                assertThatThrownBy(() -> f.strategy.execute(f.context(11L, policies(true)))).isInstanceOf(FileParseStageExecutionException.class);
                assertThat(f.calls).containsExactly("first");
                assertThat(f.units.findAttempts(scope(), "root-1").getFirst().contentFailure()).isNull();
            }
        }
    }
    @Test
    void mechanismsDeclareEverySupportedPrivateEvidenceRole() {
        var f = new QualityStrategyFixture();
        var expected = Set.of(FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.AI_RAW, FileParseArtifactRole.EVIDENCE, FileParseArtifactRole.EXTRACTED_JSON);
        assertThat(f.strategy.descriptor().outputArtifactRoles()).containsAll(expected);
        assertThat(f.attempt.descriptor().outputArtifactRoles()).containsAll(expected);
    }

    @Test
    void evidenceRoleMustBeDeclaredByTheConcreteDelegate() {
        var f = new QualityStrategyFixture();
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), ignored -> {
            f.artifact(801L, 11L, FileParseArtifactRole.AI_RAW); throw missing();
        });
        f.delegate("second", ignored -> result("OK", 802L));
        assertThatThrownBy(() -> f.strategy.execute(f.context(11L, policies(true)))).isInstanceOf(IllegalArgumentException.class);
        assertThat(f.calls).containsExactly("first");
    }
    @Test
    void retainsTerminalFailedAttemptAndSelectsOnlyTheNextFrozenStrategy() {
        var f = fixture(false);
        var context = f.context(11L, policies(true));
        var output = f.strategy.execute(context);
        assertThat(f.calls).containsExactly("first", "second");
        var children = f.units.findAttempts(scope(), "root-1");
        assertThat(children).filteredOn(child -> child.state() == FileParseUnitSnapshot.State.FAILED).singleElement().satisfies(child -> {
            assertThat(child.retryable()).isFalse();
            assertThat(child.contentFailure()).isNotNull();
            assertThat(child.contentFailure().evidence().problems().getFirst().reason()).isEqualTo(FileParseContentFailureReason.FIELD_MISSING);
        });
        assertThat(f.mapper.valueToTree(output.safePayload()).at("/extractedCandidate/fields/value").stringValue()).isEqualTo("OK");
        assertThat(f.mapper.valueToTree(output.safePayload()).at("/_fileParseStrategyProof/attempts").size()).isEqualTo(2);
        f.proofs.verifyRoot(f.finish(output));
    }

    @Test
    void resumesIncompleteFallbackWithoutReplayingTheTerminalContentFailure() {
        var f = fixture(true);
        var context = f.context(11L, policies(true));
        assertThatThrownBy(() -> f.strategy.execute(context)).hasMessage("REMOTE_TIMEOUT");
        var old = f.units.findAttempts(scope(), "root-1").stream().filter(u -> u.contentFailure() != null).findFirst().orElseThrow();
        var output = f.strategy.execute(context);
        assertThat(f.calls).containsExactly("first", "second", "second");
        assertThat(f.units.findAttempts(scope(), "root-1").stream().filter(u -> u.contentFailure() != null).findFirst().orElseThrow()).isEqualTo(old);
        f.proofs.verifyRoot(f.finish(output));
    }

    @Test
    void unconfiguredContentFailureRemainsTerminalAndDoesNotCallTheSecondStrategy() {
        var f = fixture(false);
        assertThatThrownBy(() -> f.strategy.execute(f.context(11L, policies(false))))
                .isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING");
        assertThat(f.calls).containsExactly("first");
        assertThat(f.units.findAttempts(scope(), "root-1").getFirst().contentFailure()).isNull();
    }

    @Test
    void validatesDeclaredCapabilityBeforeCallingAnyDelegate() {
        var f = new QualityStrategyFixture();
        f.delegate("first", ignored -> { throw new AssertionError("unsupported capability must fail before I/O"); });
        f.delegate("second", ignored -> result("OK", 802L));
        assertThatThrownBy(() -> f.strategy.execute(f.context(11L, policies(true)))).isInstanceOf(IllegalArgumentException.class);
        assertThat(f.calls).isEmpty();
    }

    @Test
    void requiresEveryClaimedReasonToBeAllowed() {
        var f = new QualityStrategyFixture();
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING, FileParseContentFailureReason.AMBIGUOUS_LAYOUT), ignored -> {
            f.artifact(801L, 11L, FileParseArtifactRole.OCR_RAW);
            throw new FileParseContentFailureException("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING",
                    List.of(problem(), new FileParseContentProblem(FileParseContentFailureReason.AMBIGUOUS_LAYOUT, "AMBIGUOUS_ANCHOR", "/value")),
                    List.of(101L), List.of(801L));
        });
        f.delegate("second", ignored -> result("OK", 802L));
        assertThatThrownBy(() -> f.strategy.execute(f.context(11L, policies(true)))).isInstanceOf(FileParseStageExecutionException.class);
        assertThat(f.calls).containsExactly("first");
    }

    @Test
    void rejectsForeignRawEvidenceBeforeContinuing() {
        var f = new QualityStrategyFixture();
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), ignored -> {
            f.artifact(801L, 12L, FileParseArtifactRole.OCR_RAW);
            throw missing();
        });
        f.delegate("second", ignored -> result("OK", 802L));
        assertThatThrownBy(() -> f.strategy.execute(f.context(11L, policies(true)))).isInstanceOf(IllegalArgumentException.class);
        assertThat(f.calls).containsExactly("first");
    }

    @Test
    void temporaryPrimaryFailureRetriesPrimaryInsteadOfSwitchingProvider() {
        var f = new QualityStrategyFixture();
        var count = new AtomicInteger();
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), ignored -> {
            if (count.incrementAndGet() == 1) throw new FileParseStageExecutionException("REMOTE_TIMEOUT", true);
            f.artifact(803L, 11L, FileParseArtifactRole.EXTRACTED_JSON);
            return result("OK", 803L);
        });
        f.delegate("second", ignored -> result("OK", 802L));
        var context = f.context(11L, policies(true));
        assertThatThrownBy(() -> f.strategy.execute(context)).hasMessage("REMOTE_TIMEOUT");
        var output = f.strategy.execute(context);
        assertThat(f.calls).containsExactly("first", "first");
        f.proofs.verifyRoot(f.finish(output));
    }

    @Test
    void sourceChecksumChangedAfterRoutingBlocksContentContinuation() {
        var f = new QualityStrategyFixture();
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), ignored -> {
            var page = f.artifacts.getFirst();
            var json = (tools.jackson.databind.node.ObjectNode) f.mapper.valueToTree(page);
            json.put("checksumSha256", "c".repeat(64));
            f.artifacts.set(0, f.mapper.treeToValue(json, io.saasforge.fileparsing.core.workspace.FileParseArtifact.class));
            f.artifact(801L, 11L, FileParseArtifactRole.OCR_RAW);
            throw missing();
        });
        f.delegate("second", ignored -> result("OK", 802L));
        var context = f.context(11L, policies(true), Map.of("_fileParseDecision", Map.of("routeCode", "default",
                "profileContentHash", "a".repeat(64), "evidenceDigest", "e".repeat(64))));
        assertThatThrownBy(() -> f.strategy.execute(context)).isInstanceOf(IllegalArgumentException.class);
        assertThat(f.calls).containsExactly("first");
    }

    @Test
    void rejectedFailureWriteNeverCallsTheNextProvider() {
        var f = fixture(false);
        f.units.recordFailures = false;
        assertThatThrownBy(() -> f.strategy.execute(f.context(11L, policies(true))))
                .hasMessage("FILE_PARSE_CONTENT_FAILURE_NOT_RECORDED");
        assertThat(f.calls).containsExactly("first");
        assertThat(f.units.findAttempts(scope(), "root-1").getFirst().state()).isEqualTo(FileParseUnitSnapshot.State.RUNNING);
    }

    @Test
    void newRootGenerationReusesOriginalFailedAndSuccessfulChildrenWithoutRewritingTheirHistory() {
        var f = fixture(false);
        var context = f.context(11L, policies(true));
        var output = f.strategy.execute(context);
        var original = f.units.findAttempts(scope(), "root-1");
        var root = f.units.findByRequest(scope()).getFirst();
        whenNextGeneration(f, context, root);
        var resumed = f.strategy.execute(context);
        assertThat(f.calls).containsExactly("first", "second");
        assertThat(f.units.findAttempts(scope(), "root-1")).isEqualTo(original);
        tools.jackson.databind.JsonNode actual = f.mapper.valueToTree(resumed.safePayload());
        tools.jackson.databind.JsonNode expected = f.mapper.valueToTree(output.safePayload());
        assertThat(actual).isEqualTo(expected);
        f.proofs.verifyRoot(f.finish(resumed));
    }

    @Test
    void identicalStrategiesAndLocalIdsInTwoAppsNeverReuseForeignContentFacts() {
        var f = new QualityStrategyFixture();
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), context -> {
            f.artifact(801L, context.sourceAppId(), FileParseArtifactRole.OCR_RAW); throw missing();
        });
        f.delegate("second", context -> {
            f.artifact(802L, context.sourceAppId(), FileParseArtifactRole.EXTRACTED_JSON); return result("OK", 802L);
        });
        for (long app : List.of(11L, 12L)) {
            var context = f.context(app, policies(true));
            var output = f.strategy.execute(context);
            var root = f.finish(app, output);
            f.proofs.verifyRoot(root);
            var failed = f.units.findAttempts(root.scope(), root.plan().unitCode()).stream().filter(u -> u.contentFailure() != null).findFirst().orElseThrow();
            assertThat(failed.contentFailure().evidence().binding().scope().sourceAppId()).isEqualTo(app);
        }
        assertThat(f.calls).containsExactly("first", "second", "first", "second");
        var otherRoot = f.units.findByRequest(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L, 12L, 9L)).getFirst();
        var foreign = f.units.findAttempts(scope(), "root-1").stream().filter(u -> u.contentFailure() != null).findFirst().orElseThrow();
        var strategy = io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.parseFrozenRoot(otherRoot.plan(), f.mapper).getFirst();
        assertThatThrownBy(() -> f.proofs.verifyFailure(otherRoot, foreign, strategy)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void proofIncludesLowQualitySuccessBeforeTheContentFailureAndSelectedSuccess() {
        var f = new QualityStrategyFixture();
        f.delegate("low", ignored -> result("", 800L));
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), ignored -> {
            f.artifact(801L, 11L, FileParseArtifactRole.OCR_RAW); throw missing();
        });
        f.delegate("second", ignored -> result("OK", 802L));
        var configured = new java.util.ArrayList<Map<String, Object>>();
        configured.add(QualityStrategyFixture.strategy("low", "low", Map.of("requiredPaths", List.of("/fields/value"))));
        configured.addAll(policies(true));
        var output = f.strategy.execute(f.context(11L, configured));
        assertThat(f.calls).containsExactly("low", "first", "second");
        assertThat(f.mapper.valueToTree(output.safePayload()).at("/_fileParseStrategyProof/attempts").size()).isEqualTo(3);
        f.proofs.verifyRoot(f.finish(output));
    }

    private static void whenNextGeneration(QualityStrategyFixture f,
            io.saasforge.fileparsing.core.stage.FileParseProcessorContext context, FileParseUnitSnapshot root) {
        org.mockito.Mockito.when(context.requireWorkspace().request().versionNo()).thenReturn(3L);
        f.units.values.put(scope() + ":root-1", new FileParseUnitSnapshot(root.unitId(), root.scope(), root.plan(), root.state(),
                3L, 2, root.leaseUntil(), null, null, List.of(), null, false));
    }

    private static QualityStrategyFixture fixture(boolean failSecondOnce) {
        var f = new QualityStrategyFixture();
        var count = new AtomicInteger();
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), ignored -> {
            f.artifact(801L, 11L, FileParseArtifactRole.OCR_RAW);
            throw missing();
        });
        f.delegate("second", ignored -> {
            if (failSecondOnce && count.incrementAndGet() == 1) throw new FileParseStageExecutionException("REMOTE_TIMEOUT", true);
            f.artifact(802L, 11L, FileParseArtifactRole.EXTRACTED_JSON);
            return result("OK", 802L);
        });
        return f;
    }
    private static FileParseContentProblem problem() {
        return new FileParseContentProblem(FileParseContentFailureReason.FIELD_MISSING, "REQUIRED_FIELD_MISSING", "/value");
    }
    private static FileParseContentFailureException missing() {
        return new FileParseContentFailureException("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING", List.of(problem()), List.of(101L), List.of(801L));
    }
    private static List<Map<String, Object>> policies(boolean allow) {
        var first = new LinkedHashMap<>(QualityStrategyFixture.strategy("first", "first", Map.of("requiredPaths", List.of("/fields/value"))));
        if (allow) first.put("onContentFailure", List.of("FIELD_MISSING"));
        return List.of(first, QualityStrategyFixture.strategy("second", "second", Map.of("requiredPaths", List.of("/fields/value"))));
    }
    private static io.saasforge.fileparsing.core.flow.FileParseExecutionScope scope() {
        return new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L, 11L, 9L);
    }
}
