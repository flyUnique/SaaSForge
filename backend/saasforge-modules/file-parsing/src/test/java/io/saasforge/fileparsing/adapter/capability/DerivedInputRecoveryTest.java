package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.quality.QualityStrategyFixture;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.quality.FileParseContentProblem;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DerivedInputRecoveryTest {
    @Test void successfulPrimaryDoesNotPrepareOrCallTheVariant() {
        var f = new QualityStrategyFixture(true);
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), c -> QualityStrategyFixture.result("OK", 801L));
        f.delegate("second", c -> { throw new AssertionError("unnecessary fallback"); });
        var output = f.strategy.execute(f.context(11L, policies(f)));
        assertThat(f.calls).containsExactly("first"); assertThat(f.imageCalls).hasValue(0);
        f.proofs.verifyRoot(f.finish(output));
    }
    @Test void temporaryFailureRetriesPreparedVariantWithoutRenderingAgain() {
        var f = fixture(); var calls = new AtomicInteger();
        f.delegate("second", c -> {
            if (calls.incrementAndGet() == 1) throw new FileParseStageExecutionException("REMOTE_TIMEOUT", true);
            return QualityStrategyFixture.result("OK", 802L);
        });
        var context = f.context(11L, policies(f));
        assertThatThrownBy(() -> f.strategy.execute(context)).hasMessage("REMOTE_TIMEOUT");
        var output = f.strategy.execute(context);
        assertThat(f.calls).containsExactly("first", "second", "second"); assertThat(f.imageCalls).hasValue(1);
        f.proofs.verifyRoot(f.finish(output));
    }
    @Test void authorizationScopeBudgetAndGeometryErrorsDoNotPrepareFallback() {
        for (String code : List.of("HTTP_401", "HTTP_403", "FILE_PARSE_SCOPE_MISMATCH", "FILE_PARSE_PREPROCESS_BUDGET", "FILE_PARSE_GEOMETRY_INVALID")) {
            var f = new QualityStrategyFixture(true);
            f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), c -> { throw new FileParseStageExecutionException(code, false); });
            f.delegate("second", c -> { throw new AssertionError("hard errors cannot switch"); });
            assertThatThrownBy(() -> f.strategy.execute(f.context(11L, policies(f)))).hasMessage(code);
            assertThat(f.calls).containsExactly("first"); assertThat(f.imageCalls).hasValue(0);
        }
    }
    @Test void failurePersistenceMustCompleteBeforePreparingVariant() {
        var f = fixture(); f.units.recordFailures = false;
        f.delegate("second", c -> QualityStrategyFixture.result("OK", 802L));
        assertThatThrownBy(() -> f.strategy.execute(f.context(11L, policies(f)))).hasMessage("FILE_PARSE_CONTENT_FAILURE_NOT_RECORDED");
        assertThat(f.imageCalls).hasValue(0);
    }
    @Test void changedDerivedArtifactOrGeometryCannotPassTheFinalProof() {
        for (String field : List.of("checksumSha256", "width", "sourceAppId")) {
            var f = fixture(); f.delegate("second", c -> QualityStrategyFixture.result("OK", 802L));
            var output = f.strategy.execute(f.context(11L, policies(f)));
            var root = f.finish(output);
            var image = f.artifacts.stream().filter(a -> a.safeSummary().containsKey("preprocessBinding")).findFirst().orElseThrow();
            var node = (tools.jackson.databind.node.ObjectNode) f.mapper.valueToTree(image);
            if (field.equals("checksumSha256")) node.put(field, "b".repeat(64)); else node.put(field, 12);
            f.artifacts.set(f.artifacts.indexOf(image), f.mapper.treeToValue(node, FileParseArtifact.class));
            assertThatThrownBy(() -> f.proofs.verifyRoot(root)).isInstanceOf(RuntimeException.class);
        }
    }
    @Test void forgedPreparationReceiptGenerationAttemptRecipeOrSourceCannotPassFinalProof() {
        for (String field : List.of("receipt", "generation", "attempt", "recipe", "source")) {
            var f = fixture(); f.delegate("second", c -> QualityStrategyFixture.result("OK", 802L));
            var output = f.strategy.execute(f.context(11L, policies(f))); var root = f.finish(output);
            var unit = f.preprocessUnits.findByRequest(root.scope()).getFirst();
            var node = (tools.jackson.databind.node.ObjectNode) f.mapper.valueToTree(unit);
            switch (field) {
                case "receipt" -> ((tools.jackson.databind.node.ObjectNode) node.path("context")).put("receiptId", 99L);
                case "generation" -> { ((tools.jackson.databind.node.ObjectNode) node.path("context")).put("generation", 3); ((tools.jackson.databind.node.ObjectNode) node.path("result")).put("generation", 3); }
                case "attempt" -> ((tools.jackson.databind.node.ObjectNode) node.path("result")).put("attempt", 2);
                case "recipe" -> ((tools.jackson.databind.node.ObjectNode) node.at("/plan/recipe/steps/0/parameters")).put("maxWidth", 9);
                case "source" -> ((tools.jackson.databind.node.ObjectNode) node.path("plan")).put("sourceArtifactId", 102L);
            }
            f.preprocessUnits.replace(f.mapper.treeToValue(node, io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit.class));
            assertThatThrownBy(() -> f.proofs.verifyRoot(root)).isInstanceOf(RuntimeException.class);
        }
    }

    @Test void inputRecipeRejectsRecursiveOperationsUnknownFieldsAndUnboundedParameters() {
        var f = fixture();
        for (var parameters : List.of(Map.of("url", "https://example.org"), Map.of("maxWidth", 20000), Map.of("maxWidth", 1.5),
                Map.of("enhancement", Map.of("script", "x")), Map.of("enhancement", Map.of("removeHsv", Map.of("hueMin", -1, "hueMax", 2))))) {
            var configured = policies(f); var second = new LinkedHashMap<>(configured.getLast());
            second.put("inputRecipe", Map.of("code", "compressed", "version", "1", "steps", List.of(Map.of("operation", f.mapper.convertValue(LocalImagePreprocessOperation.descriptor(), Map.class), "parameters", parameters))));
            assertThatThrownBy(() -> f.strategy.execute(f.context(11L, List.of(configured.getFirst(), second)))).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(f.calls).isEmpty();
    }
    @Test void sameRecipeInTwoAppsDoesNotReuseAnotherApplicationsImage() {
        var f = new QualityStrategyFixture(true);
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), c -> {
            f.artifact(801L, c.sourceAppId(), FileParseArtifactRole.OCR_RAW); throw missing();
        });
        f.delegate("second", c -> {
            assertThat(c.requireWorkspace().artifacts()).allSatisfy(a -> assertThat(a.sourceAppId()).isEqualTo(c.sourceAppId()));
            return QualityStrategyFixture.result("OK", 802L);
        });
        for (long app : List.of(11L, 12L)) {
            var output = f.strategy.execute(f.context(app, policies(f))); f.proofs.verifyRoot(f.finish(app, output));
        }
        assertThat(f.imageCalls).hasValue(2);
    }
    @Test void pdfVariantUsesVerifiedOriginalPdfAndActualPageAndRejectsCropOrTamperedAncestor() throws Exception {
        var f = new QualityStrategyFixture(true);
        var context = f.context(11L, List.of(QualityStrategyFixture.strategy("one", "one", Map.of("minimumFieldCount", 1))));
        byte[] bytes = FileParsePdfInspectorTest.pdfBytes(2); f.fileBytes.put("original-pdf", bytes);
        var pdf = new FileParseArtifact(99L, 7L, 11L, 9L, 11L, null, FileParseArtifactRole.INPUT, "original-pdf", "application/pdf", bytes.length,
                io.saasforge.common.crypto.Sha256Digests.bytes(bytes), null, null, null, null, false, true, Map.of(), "SYSTEM", null, "test:41", QualityStrategyFixture.NOW);
        f.artifacts.add(pdf);
        context = new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L, 11L, 9L, context.stageCode(), context.safeInputs(), context.safeParameters(),
                new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(context.requireWorkspace().request(), List.of(), List.of(pdf),
                        context.requireWorkspace().groups(), context.requireWorkspace().groupItems(), List.of(), List.of(), java.util.Optional.empty()), null, 41L);
        var identity = io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation.descriptor(false);
        var recipe = new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe("original-page", "1", List.of(
                new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRecipe.Step(identity, Map.of("dpi", 144))));
        var originalPage = f.preprocessing.prepare(context, List.of(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan(
                "original-page-1", 99L, pdf.checksumSha256(), 1, 0, recipe, FileParseArtifactRole.PREPROCESS_PAGE,
                io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType.PDF_RENDERED_PAGE))).getFirst().artifact();
        var base = f.units.findByRequest(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(7L, 11L, 9L)).getFirst();
        var plan = new io.saasforge.fileparsing.core.flow.FileParseUnitPlan(base.plan().unitCode(), 21L, List.of(originalPage.artifactId()), 31L,
                "handler", "document.strategy-extract", "1", base.plan().parameters(), base.plan().inputDigest(), null,
                io.saasforge.fileparsing.core.flow.FileParseUnitKind.ROOT, null);
        var root = new io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot(base.unitId(), base.scope(), plan, base.state(), base.generation(),
                base.attempt(), base.leaseUntil(), null, null, List.of(), null, false);
        var configured = new LinkedHashMap<>(QualityStrategyFixture.strategy("pdf", "one", Map.of("minimumFieldCount", 1)));
        configured.put("inputRecipe", Map.of("code", "rerender", "version", "1", "steps", List.of(Map.of("operation", f.mapper.convertValue(identity, Map.class), "parameters", Map.of("dpi", 72)))));
        var strategy = io.saasforge.fileparsing.core.quality.ExtractionStrategyConfiguration.parse(Map.of("strategies", List.of(configured)), f.mapper).getFirst();
        var child = f.planner.strategy(root, strategy, context);
        var binding = child.derivedInputBinding().sources().getFirst();
        assertThat(binding.preprocessSourceArtifactId()).isEqualTo(99L);
        var output = f.planner.inputs(child, context).getFirst();
        assertThat(output.pageIndex()).isEqualTo(1);
        assertThat(output.width()).isEqualTo(originalPage.width() / 2);
        assertThat(binding.geometry().toSource(output.width(), output.height())).containsExactly(originalPage.width(), originalPage.height());
        assertThat(f.planner.strategy(root, strategy, null)).isEqualTo(child);
        var changed = (tools.jackson.databind.node.ObjectNode) f.mapper.valueToTree(originalPage);
        changed.putObject("safeSummary").putObject("geometry").put("sourceArtifactId", 99L);
        f.artifacts.set(f.artifacts.indexOf(originalPage), f.mapper.treeToValue(changed, FileParseArtifact.class));
        assertThatThrownBy(() -> f.planner.strategy(root, strategy, null)).hasMessageContaining("cropped source");
        changed = (tools.jackson.databind.node.ObjectNode) f.mapper.valueToTree(originalPage); changed.put("checksumSha256", "c".repeat(64));
        int position = java.util.stream.IntStream.range(0, f.artifacts.size()).filter(n -> f.artifacts.get(n).artifactId().equals(originalPage.artifactId())).findFirst().orElseThrow();
        f.artifacts.set(position, f.mapper.treeToValue(changed, FileParseArtifact.class));
        assertThatThrownBy(() -> f.planner.strategy(root, strategy, null)).hasMessageContaining("ancestor preparation changed");
    }

    private QualityStrategyFixture fixture() {
        var f = new QualityStrategyFixture(true);
        f.delegate("first", Set.of(FileParseContentFailureReason.FIELD_MISSING), c -> {
            f.artifact(801L, c.sourceAppId(), FileParseArtifactRole.OCR_RAW); throw missing();
        }); return f;
    }
    private static FileParseContentFailureException missing() {
        return new FileParseContentFailureException("FILE_PARSE_LAYOUT_REQUIRED_FIELD_MISSING", List.of(new FileParseContentProblem(
                FileParseContentFailureReason.FIELD_MISSING, "REQUIRED_FIELD_MISSING", "/value")), List.of(101L), List.of(801L));
    }
    private static List<Map<String, Object>> policies(QualityStrategyFixture f) {
        var first = new LinkedHashMap<>(QualityStrategyFixture.strategy("first", "first", Map.of("requiredPaths", List.of("/fields/value"))));
        first.put("onContentFailure", List.of("FIELD_MISSING"));
        var second = new LinkedHashMap<>(QualityStrategyFixture.strategy("second", "second", Map.of("requiredPaths", List.of("/fields/value"))));
        second.put("inputRecipe", Map.of("code", "compressed", "version", "1", "steps", List.of(Map.of(
                "operation", f.mapper.convertValue(LocalImagePreprocessOperation.descriptor(), Map.class), "parameters", Map.of("maxWidth", 10, "maxHeight", 10)))));
        return List.of(first, second);
    }
}
