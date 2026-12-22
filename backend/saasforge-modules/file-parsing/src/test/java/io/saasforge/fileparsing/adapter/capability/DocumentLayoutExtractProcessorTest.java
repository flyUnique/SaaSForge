package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.layout.LayoutFieldExtractionEngine;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureException;
import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.core.region.FileParseRegionGeometry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.domain.OcrLayout;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class DocumentLayoutExtractProcessorTest {
    @Test
    void groupContentFailureCannotHideAHardProblemInALaterSourceArtifact() {
        for (boolean missingGeometry : List.of(true, false)) {
            var f = fixture();
            var known = f.layout;
            var page = known.pages().getFirst();
            var first = new OcrLayout(1, "test", List.of(new OcrLayout.Page("first", 100, 100, null,
                    page.blocks().stream().map(b -> new OcrLayout.Block(b.id(), b.kind(), b.id().equals("a") ? "Other" : b.text(),
                            b.confidence(), b.region(), b.readingOrder(), b.providerPath())).toList(), List.of(), List.of())));
            var second = new OcrLayout(1, "test", List.of(new OcrLayout.Page("second", 100, 100, null,
                    page.blocks().stream().map(b -> new OcrLayout.Block(b.id(), b.kind(), b.text(), b.confidence(),
                            missingGeometry && b.id().equals("b") ? null : b.region(), b.readingOrder(),
                            !missingGeometry && b.id().equals("b") ? "/native/missing" : b.providerPath())).toList(), List.of(), List.of())));
            groupLayouts(f, first, second);
            assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", groupRules()))))
                    .isInstanceOf(FileParseStageExecutionException.class).isNotInstanceOf(FileParseContentFailureException.class)
                    .hasMessage(missingGeometry ? "FILE_PARSE_LAYOUT_MISSING_GEOMETRY" : "FILE_PARSE_LAYOUT_SOURCE_PATH_INVALID")
                    .satisfies(failure -> {
                        if(missingGeometry) assertThat(((io.saasforge.fileparsing.core.layout.FileParseLayoutDiagnosticException)failure).diagnostics())
                                .singleElement().satisfies(value -> assertThat(value.sourceArtifactId()).isEqualTo(101L));
                        else assertThat(failure).isNotInstanceOf(io.saasforge.fileparsing.core.flow.FileParsePendingDiagnosticFailure.class);
                    });
            assertThat(f.requests).hasSize(2);
            assertThat(f.artifacts).extracting(a -> a.artifactRole()).doesNotContain(FileParseArtifactRole.EXTRACTED_JSON);
        }
    }

    @Test
    void groupFailureIncludesAllContentReasonsAndEveryCheckedRawSource() {
        var f = fixture();
        var page = f.layout.pages().getFirst();
        var first = new OcrLayout(1, "test", List.of(new OcrLayout.Page("first", 100, 100, null,
                page.blocks().stream().map(b -> new OcrLayout.Block(b.id(), b.kind(), b.id().equals("a") ? "Other" : b.text(),
                        b.confidence(), b.region(), b.readingOrder(), b.providerPath())).toList(), List.of(), List.of())));
        var blocks = new java.util.ArrayList<>(page.blocks());
        blocks.add(new OcrLayout.Block("c", OcrLayout.BlockKind.TEXT, "Label", .9,
                OcrGeometry.polygon(OcrGeometry.rectangle(10, 50, 10, 10), OcrLayout.Frame.INPUT_IMAGE, 100, 100), 2, "/native/c"));
        groupLayouts(f, first, new OcrLayout(1, "test", List.of(new OcrLayout.Page("second", 100, 100, null, blocks, List.of(), List.of()))));
        assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", groupRules()))))
                .isInstanceOfSatisfying(FileParseContentFailureException.class, failure -> {
                    assertThat(failure.reasons()).containsExactlyInAnyOrder(FileParseContentFailureReason.FIELD_MISSING, FileParseContentFailureReason.AMBIGUOUS_LAYOUT);
                    assertThat(failure.sourceArtifactIds()).containsExactly(100L, 101L);
                    assertThat(failure.evidenceArtifactIds()).hasSize(2);
                    assertThat(failure.diagnostics()).hasSize(2);
                    assertThat(failure.diagnostics()).allSatisfy(diagnostic -> assertThat(diagnostic.payload().path("schema").asText()).isEqualTo("layout-diagnostics-v2"));
                });
        assertThat(f.requests).hasSize(2);
    }

    private static Map<String, Object> groupRules() {
        return Map.of("version", "v2", "fields", List.of(Map.of("target", "/value", "anchor", Map.of("text", "Label"), "required", true,
                "scope", Map.of("rectangle", Map.of("x", 0, "y", 0, "width", 1, "height", 1)))));
    }
    private static void groupLayouts(OcrParsingTestFixture f, OcrLayout first, OcrLayout second) {
        f.artifacts.add(OcrParsingTestFixture.page(101L, 1L, 1, 100, 100, Map.of()));
        when(f.files.createInternalProcessingUrl(any(), any())).thenAnswer(call -> {
            f.layout = f.requests.isEmpty() ? first : second;
            var nativeValues = new java.util.LinkedHashMap<String, Object>();
            f.layout.pages().forEach(p -> p.blocks().forEach(b -> nativeValues.put(b.id(), b.text())));
            f.nativeEvidencePayload = f.mapper.writeValueAsString(Map.of("native", nativeValues));
            return new io.saasforge.file.application.InternalFileProcessingUrl(
                    java.net.URI.create("https://files.example.test/group.png"), "page.png", "image/png", OcrParsingTestFixture.NOW.plusSeconds(60));
        });
    }
    @Test
    void laterTableAndScopeHardProblemsCannotBecomeTypedContentFailures() {
        for (boolean hardFirst : List.of(false, true)) {
            for (var input : List.of(io.saasforge.fileparsing.core.layout.LayoutProblemRegressionInputs.scope(hardFirst),
                    io.saasforge.fileparsing.core.layout.LayoutProblemRegressionInputs.table(hardFirst))) {
                var f = fixture();
                f.layout = input.layout();
                f.nativeEvidencePayload = input.nativePayload();
                assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT,
                        Map.of("layoutRules", f.mapper.convertValue(input.rules(), new tools.jackson.core.type.TypeReference<Map<String, Object>>() { })))))
                        .isInstanceOf(FileParseStageExecutionException.class).isNotInstanceOf(FileParseContentFailureException.class)
                        .hasMessage("FILE_PARSE_LAYOUT_" + input.hardCode());
                assertThat(f.artifacts).extracting(a -> a.artifactRole()).doesNotContain(FileParseArtifactRole.EXTRACTED_JSON);
            }
        }
    }
    @Test
    void extractsNestedEscapedFieldsFromRealOcrAndPersistsTrustedNativeEvidenceReferences() {
        var f = fixture();
        var result = processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", rules(),
                "executionProfile", Map.of("code", "profile", "version", "1"))));
        assertThat(f.requests).hasSize(1);
        assertThat(f.requests.getFirst().executionProfile().sourceAppId()).isEqualTo(1L);
        var candidate = f.mapper.valueToTree(result.safePayload().get("extractedCandidate"));
        assertThat(candidate.at("/fields/nested/a~1b").stringValue()).isEqualTo("value");
        assertThat(candidate.has("nativeEvidence")).isFalse();
        var raw = f.artifacts.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.OCR_RAW).findFirst().orElseThrow();
        var extracted = f.artifacts.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EXTRACTED_JSON).findFirst().orElseThrow();
        var evidence = f.mapper.valueToTree(extracted.safeSummary()).path("fieldEvidence").path(0);
        assertThat(evidence.path("sourceArtifactId").stringValue()).isEqualTo("100");
        assertThat(evidence.path("rawArtifactId").stringValue()).isEqualTo(raw.artifactId().toString());
        assertThat(evidence.path("sources").path(0).path("providerPath").stringValue()).isEqualTo("/native/b");
        assertThat(evidence.path("sources").path(0).path("blockId").stringValue()).isEqualTo("b");
        assertThat(f.mapper.readTree(f.stored.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.OCR_RAW).findFirst().orElseThrow().bytes()).path("nativeEvidence").path("payload").stringValue())
                .contains("native");
        assertThat(f.relations).hasSize(3);
        var diagnosticArtifact = f.artifacts.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EVIDENCE && "layout-diagnostics-v2".equals(a.safeSummary().get("schema"))).findFirst().orElseThrow();
        var diagnostic = f.mapper.readTree(f.stored.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EVIDENCE).toList().getLast().bytes());
        assertThat(diagnostic.path("schema").asText()).isEqualTo("layout-diagnostics-v2");
        assertThat(diagnostic.path("sourceArtifactId").asText()).isEqualTo("100");
        assertThat(diagnostic.path("rawArtifactId").asText()).isEqualTo(raw.artifactId().toString());
        assertThat(diagnostic.path("entries").size()).isPositive();
        assertThat(result.createdArtifactIds()).contains(diagnosticArtifact.artifactId());
        assertThat(candidate.has("diagnostics")).isFalse();
        assertThat(result.safePayload().toString()).doesNotContain("signature=secret", "forged");
    }

    @Test
    void blocksRequiredMissingAndAmbiguousFieldsWhileKeepingRawOcrEvidence() {
        for (Map<String, Object> rules : List.of(
                Map.<String, Object>of("version", "v2", "fields", List.of(Map.of("target", "/x", "anchor", Map.of("text", "Absent"), "required", true))),
                Map.<String, Object>of("version", "v2", "fields", List.of(Map.of("target", "/x", "anchor", Map.of("text", "a", "match", "CONTAINS")))))) {
            var f = fixture();
            assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", rules))))
                    .isInstanceOfSatisfying(FileParseStageExecutionException.class, e -> assertThat(e.retryable()).isFalse());
            assertThat(f.artifacts).extracting(a -> a.artifactRole()).contains(FileParseArtifactRole.OCR_RAW)
                    .doesNotContain(FileParseArtifactRole.EXTRACTED_JSON);
        }
    }

    @Test
    void rejectsMissingLayoutAndRevokedFileBindingWithoutInventingCoordinates() {
        var f = new OcrParsingTestFixture();
        assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", rules()))))
                .isInstanceOf(FileParseStageExecutionException.class);
        assertThat(f.stored).hasSize(1);
        var denied = fixture();
        when(denied.files.createInternalProcessingUrl(any(), any())).thenThrow(new IllegalArgumentException("binding revoked"));
        assertThatThrownBy(() -> processor(denied).execute(denied.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", rules()))))
                .hasMessageContaining("binding revoked");
        assertThat(denied.requests).isEmpty();
        assertThat(denied.stored).isEmpty();
    }

    @Test
    void ungroupedOcrSelectsValidatedCropAndRejectsConflictingGeometry() {
        var f = fixture();
        var bounds = new FileParseNormalizedRectangle(.1, .1, .5, .5);
        var geometry = new FileParseRegionGeometry(90L, 100L, 0, 100, 100, "r1", "configured.rectangles", bounds, bounds.toPixels(100, 100));
        f.artifacts.add(OcrParsingTestFixture.page(101L, 1L, 0, 50, 50, Map.of("geometry", geometry.toSummary())));
        var result = f.ocr().execute(f.context(FileParseStageCode.EXTRACT, Map.of()));
        assertThat(f.requests).hasSize(1);
        assertThat(f.requests.getFirst().imageWidth()).isEqualTo(50);
        assertThat(result.safePayload().get("ocrPageCount")).isEqualTo(1);
        var bad = fixture();
        bad.artifacts.add(OcrParsingTestFixture.page(101L, 1L, 0, 49, 50, Map.of("geometry", geometry.toSummary())));
        assertThatThrownBy(() -> bad.ocr().execute(bad.context(FileParseStageCode.EXTRACT, Map.of())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(bad.requests).isEmpty();
    }

    @Test
    void wrongAppProfileAndForgedInputGeometryCannotOverrideTrustedPages() {
        var f = fixture();
        var context = new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L, 3L, 301L, FileParseStageCode.EXTRACT,
                Map.of("preprocessedContentType", "image/png", "preprocessedFilename", "p.png", "preprocessedFileUrl", "https://files.example.test/p.png"),
                Map.of("executionProfile", Map.of("code", "profile", "version", "1")));
        assertThatThrownBy(() -> f.ocr().execute(context)).isInstanceOf(FileParseStageExecutionException.class);
        assertThat(f.requests).isEmpty();
        var untouched = fixture();
        untouched.artifacts.add(OcrParsingTestFixture.page(101L, 1L, 1, 100, 100, Map.of()));
        untouched.ocr().execute(untouched.context(FileParseStageCode.EXTRACT, Map.of()));
        assertThat(untouched.requests).hasSize(2);
    }

    @Test
    void persistsAcceptedProfileBeforeRemoteIoAndRejectsRegistryChangesOnRetry() {
        var f = fixture();
        Map<String, Object> parameters = Map.of("executionProfile", Map.of("code", "profile", "version", "1"));
        f.ocr().execute(f.context(FileParseStageCode.EXTRACT, parameters));
        assertThat(f.stored.getFirst().artifactRole()).isEqualTo(FileParseArtifactRole.EVIDENCE);
        assertThat(f.mapper.readTree(f.stored.getFirst().bytes()).path("digest").stringValue()).isNotBlank();
        f.ocr().execute(f.context(FileParseStageCode.EXTRACT, parameters));
        assertThat(f.stored.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EVIDENCE)).hasSize(1);
        var changed = new io.saasforge.ocr.application.OcrExecutionProfileRegistry(List.of(
                new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(1L, "profile", "1", "other", Map.of(), true)));
        var processor = new DocumentOcrExtractProcessor(f.service, f.mapper, f.files, f.apps, f.port, changed);
        assertThatThrownBy(() -> processor.execute(f.context(FileParseStageCode.EXTRACT, parameters)))
                .isInstanceOf(FileParseStageExecutionException.class);
        assertThat(f.requests).hasSize(1);
    }

    @Test
    void rejectsCrossAppForgedActorAndCorruptedAcceptedProfileEvidenceBeforeRemoteRetry() {
        for (String mutation : List.of("app", "actor", "payload")) {
            var f = fixture();
            var parameters = Map.<String, Object>of("executionProfile", Map.of("code", "profile", "version", "1"));
            f.ocr().execute(f.context(FileParseStageCode.EXTRACT, parameters));
            int index = 1;
            var a = f.artifacts.get(index);
            assertThat(a.artifactRole()).isEqualTo(FileParseArtifactRole.EVIDENCE);
            if (mutation.equals("payload")) {
                byte[] bytes = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
                f.contents.put(a.fileCode(), new io.saasforge.fileparsing.port.FileParseArtifactContent(a.fileCode(),
                        "fake.json", "application/json", bytes.length, FileParseContentDigests.sha256Hex(bytes), bytes));
            } else {
                f.artifacts.set(index, new io.saasforge.fileparsing.core.workspace.FileParseArtifact(a.artifactId(), a.tenantId(),
                        mutation.equals("app") ? 2L : a.sourceAppId(), a.requestId(), a.inputItemId(), a.stageReceiptId(), a.artifactRole(),
                        a.fileCode(), a.contentType(), a.sizeBytes(), a.checksumSha256(), a.pageIndex(), a.pageLabel(), a.width(), a.height(),
                        a.groupable(), a.restricted(), a.safeSummary(), mutation.equals("actor") ? "SYS_USER" : a.producedByType(),
                        mutation.equals("actor") ? Long.valueOf(999L) : a.producedById(), a.producedByRef(), a.createdAt()));
            }
            assertThatThrownBy(() -> f.ocr().execute(f.context(FileParseStageCode.EXTRACT, parameters))).isInstanceOf(RuntimeException.class);
            assertThat(f.requests).hasSize(1);
        }
    }

    @Test
    void upstreamProfileAndGeometryCannotReplaceTrustedStageConfiguration() {
        var f = fixture();
        var normal = f.context(FileParseStageCode.EXTRACT, Map.of());
        var input = Map.<String, Object>of("executionProfile", Map.of("code", "missing", "version", "1"),
                "geometry", Map.of("sourceArtifactId", "100"));
        f.ocr().execute(new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L, 1L, 301L,
                FileParseStageCode.EXTRACT, input, Map.of(), normal.workspace(), normal.workspaceWriter(), 701L));
        assertThat(f.requests).singleElement().satisfies(request -> assertThat(request.executionProfile()).isNull());
        assertThat(f.stored).extracting(a -> a.artifactRole()).doesNotContain(FileParseArtifactRole.EVIDENCE);
    }

    @Test
    void sourceNativePointerMustResolveAgainstTheSameStoredRawPayload() {
        var f = fixture();
        var page = f.layout.pages().getFirst();
        var b = page.blocks().getLast();
        var wrong = new OcrLayout.Block(b.id(), b.kind(), b.text(), b.confidence(), b.region(), b.readingOrder(), "/missing/value");
        f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page(page.id(), page.width(), page.height(), null,
                List.of(page.blocks().getFirst(), wrong), List.of(), List.of())));
        assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", rules()))))
                .isInstanceOf(FileParseStageExecutionException.class);
        assertThat(f.stored).extracting(a -> a.artifactRole()).containsExactly(FileParseArtifactRole.OCR_RAW);
    }

    @Test
    void routedCropInputsUseSeparateSourceEvidenceForCanonicalPageAndAcceptedProfile() {
        var f = fixture();
        var parameters = Map.<String, Object>of("executionProfile", Map.of("code", "profile", "version", "1"));
        f.ocr().execute(f.context(FileParseStageCode.EXTRACT, parameters));
        var bounds = new FileParseNormalizedRectangle(.1, .1, .5, .5);
        var geometry = new FileParseRegionGeometry(90L, 100L, 0, 100, 100, "r1", "configured.rectangles", bounds, bounds.toPixels(100, 100));
        var crop = OcrParsingTestFixture.page(101L, 1L, 0, 50, 50, Map.of("geometry", geometry.toSummary()));
        f.artifacts.add(crop);
        when(f.workspace.artifacts()).thenReturn(List.of(crop));
        var result = f.ocr().execute(f.context(FileParseStageCode.EXTRACT, parameters));
        assertThat(f.requests).hasSize(2);
        assertThat(f.requests.getLast().imageWidth()).isEqualTo(50);
        assertThat(result.safePayload().get("ocrPageCount")).isEqualTo(1);
        assertThat(f.stored.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EVIDENCE)).hasSize(1);
        var changed = new io.saasforge.ocr.application.OcrExecutionProfileRegistry(List.of(
                new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(1L, "profile", "1", "other", Map.of(), true)));
        var processor = new DocumentOcrExtractProcessor(f.service, f.mapper, f.files, f.apps, f.port, changed);
        assertThatThrownBy(() -> processor.execute(f.context(FileParseStageCode.EXTRACT, parameters)))
                .isInstanceOf(FileParseStageExecutionException.class);
        assertThat(f.requests).hasSize(2);
    }

    @Test
    void nativeEvidenceIsRequiredBySpatialExtractionWhileLegacyOcrStillAcceptsLayoutOnlyProviders() {
        var strict = fixture();
        strict.nativeEvidenceAvailable = false;
        assertThatThrownBy(() -> processor(strict).execute(strict.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", rules()))))
                .isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> {
                    assertThat(failure).hasMessage("FILE_PARSE_LAYOUT_NATIVE_EVIDENCE_UNAVAILABLE");
                    assertThat(failure.retryable()).isFalse();
                });
        assertThat(strict.stored).extracting(a -> a.artifactRole()).containsExactly(FileParseArtifactRole.OCR_RAW);
        assertThat(strict.artifacts).extracting(a -> a.artifactRole()).doesNotContain(FileParseArtifactRole.EXTRACTED_JSON);
        var legacy = fixture();
        legacy.nativeEvidenceAvailable = false;
        var result = legacy.ocr().execute(legacy.context(FileParseStageCode.EXTRACT, Map.of()));
        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(legacy.stored).extracting(a -> a.artifactRole()).containsExactly(FileParseArtifactRole.OCR_RAW, FileParseArtifactRole.EXTRACTED_JSON);
    }

    @Test
    void rejectsOldLayoutRulesBeforeOcrOrArtifactWrites() {
        var f = fixture();
        var old = Map.<String, Object>of("version", "v1", "fields", List.of(Map.of("target", "/x", "anchor", Map.of("text", "Label"))));
        assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", old))))
                .isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> assertThat(failure).hasMessage("FILE_PARSE_LAYOUT_RULES_INVALID"));
        assertThat(f.requests).isEmpty();
        assertThat(f.stored).isEmpty();
    }

    @Test
    void publishesTypedRepeatedRowsAndPerCellNativeArtifactProvenance() {
        var f = fixture();
        f.nativeEvidencePayload = "{\"native\":{\"hc\":\"Code\",\"ha\":\"Amount\",\"c1\":\"A\",\"a1\":\"-5\",\"c2\":\"B\",\"a2\":\"8\"}}";
        f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("p", 100, 100, null, List.of(
                tableBlock("hc", "Code", 10, 10), tableBlock("ha", "Amount", 50, 10),
                tableBlock("c1", "A", 10, 30), tableBlock("a1", "-5", 50, 30),
                tableBlock("c2", "B", 10, 50), tableBlock("a2", "8", 50, 50)), List.of(), List.of())));
        var tableRules = Map.of("version", "v2", "tables", List.of(Map.of("target", "/items", "maxRows", 10,
                "columns", List.of(Map.of("target", "/code", "anchor", Map.of("text", "Code")),
                        Map.of("target", "/amount", "anchor", Map.of("text", "Amount"))))));
        var result = processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", tableRules)));
        var candidate = f.mapper.valueToTree(result.safePayload().get("extractedCandidate"));
        assertThat(candidate.at("/fields/items").isArray()).isTrue();
        assertThat(candidate.at("/fields/items/0/code").stringValue()).isEqualTo("A");
        assertThat(candidate.at("/fields/items/1/amount").stringValue()).isEqualTo("8");
        var artifact = f.stored.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EXTRACTED_JSON).findFirst().orElseThrow();
        var persisted = f.mapper.readTree(artifact.bytes());
        assertThat(persisted.at("/fields/items/0/amount").stringValue()).isEqualTo("-5");
        assertThat(persisted.at("/fieldEvidence/3/target").stringValue()).isEqualTo("/items/1/amount");
        assertThat(persisted.at("/fieldEvidence/3/sources/0/providerPath").stringValue()).isEqualTo("/native/a2");
        assertThat(persisted.at("/fieldEvidence/3/sourceArtifactId").stringValue()).isEqualTo("100");
        assertThat(persisted.at("/fieldEvidence/3/rawArtifactId").stringValue()).isNotBlank();
    }

    private static OcrLayout.Block tableBlock(String id, String text, int x, int y) {
        return new OcrLayout.Block(id, OcrLayout.BlockKind.TEXT, text, null,
                OcrGeometry.polygon(OcrGeometry.rectangle(x, y, 8, 6), OcrLayout.Frame.INPUT_IMAGE, 100, 100),
                0, "/native/" + id);
    }

    @Test
    void emitsTypedMissingContentOnlyWithRealPageAndRawEvidence() {
        var f = fixture();
        var missing = Map.of("version", "v2", "fields", List.of(Map.of("target", "/reference",
                "anchor", Map.of("text", "Missing"), "required", true)));
        assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", missing))))
                .isInstanceOfSatisfying(FileParseContentFailureException.class, failure -> {
                    assertThat(failure.reasons()).containsExactly(FileParseContentFailureReason.FIELD_MISSING);
                    assertThat(failure.sourceArtifactIds()).containsExactly(100L);
                    assertThat(failure.evidenceArtifactIds()).hasSize(1);
                    assertThat(failure.problems().getFirst().target()).isEqualTo("/reference");
                });
        assertThat(processor(f).descriptor().contentFailureReasons()).containsExactlyInAnyOrder(
                FileParseContentFailureReason.FIELD_MISSING, FileParseContentFailureReason.AMBIGUOUS_LAYOUT);
    }

    @Test
    void typedMissingContentCannotHideHardGeometryOrNativePointerErrors() {
        for (String invalid : List.of("geometry", "pointer")) {
            var f = fixture();
            var page = f.layout.pages().getFirst();
            var label = page.blocks().getFirst();
            var changed = new OcrLayout.Block(label.id(), label.kind(), label.text(), label.confidence(),
                    invalid.equals("geometry") ? null : label.region(), label.readingOrder(),
                    invalid.equals("pointer") ? "/missing/label" : label.providerPath());
            f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page(page.id(), page.width(), page.height(), null,
                    List.of(changed, page.blocks().getLast()), List.of(), List.of())));
            var missing = Map.of("version", "v2", "fields", List.of(Map.of("target", "/reference",
                    "anchor", Map.of("text", "Missing"), "required", true)));
            assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", missing))))
                    .isInstanceOf(FileParseStageExecutionException.class).isNotInstanceOf(FileParseContentFailureException.class);
        }
    }

    @Test
    void storesScopeAndRealTitleAlongsideActualValueAndRawArtifact() {
        var f = fixture();
        f.nativeEvidencePayload = """
                {"native":{"title":"Section","label":"Code","value":"A","other-label":"Code","other-value":"B"}}
                """;
        f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("p", 100, 100, null, List.of(
                tableBlock("title", "Section", 10, 10), tableBlock("label", "Code", 10, 30),
                tableBlock("value", "A", 30, 30), tableBlock("other-label", "Code", 60, 30),
                tableBlock("other-value", "B", 80, 30)), List.of(), List.of())));
        var scopeRules = Map.of("version", "v2", "fields", List.of(Map.of("target", "/reference",
                "anchor", Map.of("text", "Code"), "required", true,
                "scope", Map.of("anchor", Map.of("text", "Section"),
                        "offset", Map.of("x", 0, "y", 0, "width", .45, "height", .6)))));
        var result = processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", scopeRules)));
        var candidate = f.mapper.valueToTree(result.safePayload().get("extractedCandidate"));
        assertThat(candidate.at("/fields/reference").stringValue()).isEqualTo("A");
        var artifact = f.stored.stream().filter(a -> a.artifactRole() == FileParseArtifactRole.EXTRACTED_JSON).findFirst().orElseThrow();
        var persisted = f.mapper.readTree(artifact.bytes());
        assertThat(persisted.at("/fieldEvidence/0/scope/0/mode").stringValue()).isEqualTo("ANCHOR_OFFSET");
        assertThat(persisted.at("/fieldEvidence/0/scope/0/ruleDigest").stringValue()).matches("[0-9a-f]{64}");
        assertThat(persisted.at("/fieldEvidence/0/anchors/0/providerPath").stringValue()).isEqualTo("/native/title");
        assertThat(persisted.at("/fieldEvidence/0/sources/0/providerPath").stringValue()).isEqualTo("/native/value");
        assertThat(persisted.at("/fieldEvidence/0/rawArtifactId").stringValue()).isNotBlank();
    }

    @Test
    void rejectsTitlePointerThatDoesNotResolveInTheSameRawEvidence() {
        var f = fixture();
        f.nativeEvidencePayload = """
                {"native":{"title":"Section","label":"Code","value":"A"}}
                """;
        var title = tableBlock("title", "Section", 10, 10);
        var wrong = new OcrLayout.Block(title.id(), title.kind(), title.text(), title.confidence(), title.region(),
                title.readingOrder(), "/missing/title");
        f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("p", 100, 100, null, List.of(
                wrong, tableBlock("label", "Code", 10, 30), tableBlock("value", "A", 30, 30)), List.of(), List.of())));
        var scopeRules = Map.of("version", "v2", "fields", List.of(Map.of("target", "/reference",
                "anchor", Map.of("text", "Code"), "scope", Map.of("anchor", Map.of("text", "Section"),
                        "offset", Map.of("x", 0, "y", 0, "width", .45, "height", .6)))));
        assertThatThrownBy(() -> processor(f).execute(f.context(FileParseStageCode.EXTRACT, Map.of("layoutRules", scopeRules))))
                .isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_LAYOUT_SOURCE_PATH_INVALID");
    }

    private static DocumentLayoutExtractProcessor processor(OcrParsingTestFixture f) {
        return new DocumentLayoutExtractProcessor(f.ocr(), new LayoutFieldExtractionEngine(), f.mapper);
    }

    private static Map<String, Object> rules() {
        return Map.of("version", "v2", "fields", List.of(Map.of("target", "/nested/a~1b", "anchor", Map.of("text", "Label"),
                "direction", "RIGHT", "maxDistance", .5, "required", true)));
    }

    private static OcrParsingTestFixture fixture() {
        var f = new OcrParsingTestFixture();
        var a = new OcrLayout.Block("a", OcrLayout.BlockKind.TEXT, "Label", null,
                OcrGeometry.polygon(OcrGeometry.rectangle(10, 10, 10, 10), OcrLayout.Frame.INPUT_IMAGE, 100, 100), 0, "/native/a");
        var b = new OcrLayout.Block("b", OcrLayout.BlockKind.TEXT, "value", .8,
                OcrGeometry.polygon(OcrGeometry.rectangle(30, 10, 20, 10), OcrLayout.Frame.INPUT_IMAGE, 100, 100), 1, "/native/b");
        f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("p", 100, 100, null, List.of(a, b), List.of(), List.of())));
        return f;
    }
}
