package io.saasforge.fileparsing.adapter.region;

import io.saasforge.fileparsing.adapter.capability.OcrParsingTestFixture;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.domain.OcrLayout;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class OcrLayoutFileParseRegionDetectorTest {
    @Test
    void detectsOnlyExplicitNativeGroupKindAndStoresRawEvidence() {
        var f = fixture();
        var regions = detector(f).detect(command(f, Map.of("kind", "section", "executionProfile", Map.of("code", "profile", "version", "1"))));
        assertThat(regions).hasSize(1);
        assertThat(regions.getFirst().rectangle().x()).isEqualTo(.1);
        assertThat(regions.getFirst().rectangle().width()).isEqualTo(.5);
        assertThat(f.requests).hasSize(1);
        assertThat(f.requests.getFirst().executionProfile().sourceAppId()).isEqualTo(1L);
        assertThat(f.stored).hasSize(2);
        assertThat(f.stored.getFirst().artifactRole()).isEqualTo(FileParseArtifactRole.EVIDENCE);
        assertThat(f.stored.getLast().artifactRole()).isEqualTo(FileParseArtifactRole.OCR_RAW);
        assertThat(f.mapper.readTree(f.stored.getLast().bytes()).path("nativeEvidence").isObject()).isTrue();
        assertThat(f.relations).hasSize(1);
        assertThat(f.artifacts.getLast().safeSummary()).containsEntry("sourceArtifactId", "100");
    }

    @Test
    void retiredProfileRejectsOrdinaryCacheButAcceptsExactPreviouslyReturnedNativeEvidence() {
        var f = fixture();
        var relations = new io.saasforge.fileparsing.support.RecordedArtifactRelations(f.relations);
        var options = Map.<String, Object>of("kind", "section", "executionProfile", Map.of("code", "profile", "version", "1"));
        var original = command(f, options);
        assertThat(detector(f).withResourceCalls(null, relations).detect(original)).hasSize(1);
        var raw = f.artifacts.getLast();
        var retired = new OcrLayoutFileParseRegionDetector(f.service, f.mapper, f.files, f.apps, f.port,
                io.saasforge.ocr.application.OcrExecutionProfileRegistry.empty()).withResourceCalls(null, relations);
        assertThatThrownBy(() -> retired.detect(original))
                .isInstanceOf(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException.class)
                .hasMessage("OCR_EXECUTION_PROFILE_UNAVAILABLE");

        var context = original.context();
        var proof = new io.saasforge.fileparsing.core.stage.FileParseStorageProof(context.tenantId(), context.sourceAppId(),
                context.requestId(), 2, 803L, 1, OcrParsingTestFixture.NOW,
                new io.saasforge.fileparsing.core.stage.FileParseStorageProof.PreparedStage(context.stageReceiptId(), 0));
        var formal = new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(context.tenantId(), context.sourceAppId(),
                context.requestId(), context.stageCode(), context.safeInputs(), context.safeParameters(), context.workspace(),
                context.workspaceWriter(), context.stageReceiptId(), proof);
        var recovery = new FileParseRegionDetectionCommand(formal, original.sourceArtifact(), original.sourceImage(), options);
        assertThatThrownBy(() -> retired.detect(recovery)).hasMessage("OCR_EXECUTION_PROFILE_UNAVAILABLE");
        var settlement = org.mockito.Mockito.mock(io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement.class);
        when(settlement.hasOriginal(any())).thenAnswer(call -> {
            var candidate = call.<io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement.Formal>getArgument(0);
            return candidate.execution().equals(proof) && candidate.sourceArtifactId().equals(original.sourceArtifact().artifactId())
                    && candidate.outputArtifactId().equals(raw.artifactId()) && candidate.provider().equals("test");
        });
        assertThat(retired.withPublishedOcrSettlement(settlement).detect(recovery)).hasSize(1);
        org.mockito.Mockito.verify(settlement).settle(any(io.saasforge.fileparsing.port.FileParsePublishedOcrSettlement.Formal.class));
        assertThat(f.requests).hasSize(1);
        assertThat(f.stored).hasSize(2);
    }

    @Test
    void missingGeometryProducesNoRegionAndDoesNotGuessFullPage() {
        var f = fixture();
        f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("p", 100, 100, null,
                List.of(), List.of(), List.of(), List.of(new OcrLayout.Group("g", "section", null, List.of(), "/native/a")))));
        assertThat(detector(f).detect(command(f, Map.of("kind", "section", "providerCode", "test")))).isEmpty();
        assertThat(f.stored).hasSize(1);
    }

    @Test
    void requiresExplicitServerProviderSelectionAndRejectsUnknownOptionsBeforeCalling() {
        for (var options : List.of(Map.<String, Object>of("kind", "section"),
                Map.<String, Object>of("kind", "section", "providerCode", "test", "endpoint", "https://bad.test"),
                Map.<String, Object>of("kind", "section", "executionProfile", Map.of("code", "missing", "version", "1")))) {
            var f = fixture();
            assertThatThrownBy(() -> detector(f).detect(command(f, options))).isInstanceOf(RuntimeException.class);
            assertThat(f.requests).isEmpty();
            assertThat(f.stored).isEmpty();
        }
    }

    @Test
    void revokedBindingStopsOcrAndArtifactWrites() {
        var f = fixture();
        when(f.files.createInternalProcessingUrl(any(), any())).thenThrow(new IllegalArgumentException("revoked"));
        assertThatThrownBy(() -> detector(f).detect(command(f, Map.of("kind", "section", "providerCode", "test"))))
                .hasMessageContaining("revoked");
        assertThat(f.requests).isEmpty();
        assertThat(f.stored).isEmpty();
    }

    @Test
    void deskewedAndMismatchedPageCoordinatesNeverBecomeSourceRegions() {
        for (boolean deskewed : List.of(true, false)) {
            var f = fixture();
            var region = OcrGeometry.polygon(OcrGeometry.rectangle(10, 20, 50, 40),
                    deskewed ? OcrLayout.Frame.DESKEWED_IMAGE : OcrLayout.Frame.INPUT_IMAGE, 100, 100);
            f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("p", deskewed ? 100 : null,
                    deskewed ? 100 : null, null, List.of(), List.of(), List.of(), List.of(
                    new OcrLayout.Group("g", "section", deskewed ? region : null, List.of(), "/native/a")))));
            assertThat(detector(f).detect(command(f, Map.of("kind", "section", "providerCode", "test")))).isEmpty();
            assertThat(f.stored).hasSize(1);
        }
    }

    @Test
    void nativeGroupPointerMustResolveBeforeACropCanBeProposed() {
        var f = fixture();
        var page = f.layout.pages().getFirst();
        var group = page.groups().getFirst();
        f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("p", 100, 100, null,
                List.of(), List.of(), List.of(), List.of(new OcrLayout.Group(group.id(), group.kind(), group.region(),
                List.of(), "/missing/group")))));
        assertThatThrownBy(() -> detector(f).detect(command(f, Map.of("kind", "section", "providerCode", "test"))))
                .isInstanceOf(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException.class);
        assertThat(f.stored).hasSize(1);
    }

    @Test
    void nativeEvidenceIsRequiredBeforeGroupsCanProduceReplayableRegionProposals() {
        var f = fixture();
        f.nativeEvidenceAvailable = false;
        assertThatThrownBy(() -> detector(f).detect(command(f, Map.of("kind", "section", "providerCode", "test"))))
                .isInstanceOfSatisfying(io.saasforge.fileparsing.core.stage.FileParseStageExecutionException.class, failure -> {
                    assertThat(failure).hasMessage("FILE_PARSE_REGION_NATIVE_EVIDENCE_UNAVAILABLE");
                    assertThat(failure.retryable()).isFalse();
                });
        assertThat(f.stored).extracting(a -> a.artifactRole()).containsExactly(FileParseArtifactRole.OCR_RAW);
        assertThat(f.relations).hasSize(1);
        assertThat(f.artifacts.getLast().safeSummary()).containsEntry("sourceArtifactId", "100");
    }

    @Test
    void differentSourcePagesCanFreezeOneProfileConcurrentlyWithoutFileKeyConflicts() throws Exception {
        var f = fixture();
        when(f.workspace.sourceEvidenceArtifacts()).thenReturn(List.of(f.artifacts.getFirst()));
        org.mockito.Mockito.reset(f.port, f.writer);
        var keys = new java.util.concurrent.ConcurrentHashMap<String, Boolean>();
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        var ids = new java.util.concurrent.atomic.AtomicLong(900);
        when(f.port.storeArtifact(any())).thenAnswer(invocation -> {
            io.saasforge.fileparsing.port.StoreFileParseArtifactCommand c = invocation.getArgument(0);
            if (c.artifactRole() == FileParseArtifactRole.EVIDENCE) barrier.await(5, java.util.concurrent.TimeUnit.SECONDS);
            if (keys.putIfAbsent(c.idempotencyKey(), true) != null) throw new IllegalStateException("duplicate file idempotency key");
            assertThat(c.idempotencyKey().length()).isLessThanOrEqualTo(160);
            return new io.saasforge.fileparsing.port.StoredFileParseArtifact("file-" + ids.incrementAndGet(), "raw.json",
                    c.contentType(), c.bytes().length, "checksum");
        });
        when(f.writer.addArtifact(any())).thenAnswer(invocation -> {
            io.saasforge.fileparsing.core.stage.FileParseArtifactWrite c = invocation.getArgument(0);
            return new io.saasforge.fileparsing.core.workspace.FileParseArtifact(ids.incrementAndGet(), c.tenantId(), c.sourceAppId(),
                    c.requestId(), c.inputItemId(), c.stageReceiptId(), c.artifactRole(), c.fileCode(), c.contentType(), c.sizeBytes(),
                    c.checksumSha256(), c.pageIndex(), c.pageLabel(), c.width(), c.height(), c.groupable(), c.restricted(), c.safeSummary(),
                    c.producedByType(), c.producedById(), c.producedByRef(), OcrParsingTestFixture.NOW);
        });
        when(f.writer.addArtifactRelation(any())).thenReturn(null);
        var options = Map.<String, Object>of("kind", "section", "executionProfile", Map.of("code", "profile", "version", "1"));
        var first = command(f, options);
        var second = new FileParseRegionDetectionCommand(first.context(),
                OcrParsingTestFixture.page(101L, 1L, 1, 100, 100, Map.of()), new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB), options);
        var detector = detector(f);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var one = pool.submit(() -> detector.detect(first));
            var two = pool.submit(() -> detector.detect(second));
            assertThat(one.get(10, java.util.concurrent.TimeUnit.SECONDS)).hasSize(1);
            assertThat(two.get(10, java.util.concurrent.TimeUnit.SECONDS)).hasSize(1);
        }
        assertThat(keys).hasSize(4);
    }

    private static OcrLayoutFileParseRegionDetector detector(OcrParsingTestFixture f) {
        return new OcrLayoutFileParseRegionDetector(f.service, f.mapper, f.files, f.apps, f.port, f.profiles);
    }

    private static FileParseRegionDetectionCommand command(OcrParsingTestFixture f, Map<String, Object> options) {
        return new FileParseRegionDetectionCommand(f.context(FileParseStageCode.PREPROCESS, Map.of()), f.artifacts.getFirst(),
                new BufferedImage(100, 100, BufferedImage.TYPE_INT_RGB), options);
    }

    private static OcrParsingTestFixture fixture() {
        var f = new OcrParsingTestFixture();
        var known = OcrGeometry.polygon(OcrGeometry.rectangle(10, 20, 50, 40), OcrLayout.Frame.INPUT_IMAGE, 100, 100);
        f.layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("p", 100, 100, null,
                List.of(), List.of(), List.of(), List.of(new OcrLayout.Group("g", "section", known, List.of(), "/native/a"),
                new OcrLayout.Group("other", "another", known, List.of(), "/native/b")))));
        return f;
    }
}
