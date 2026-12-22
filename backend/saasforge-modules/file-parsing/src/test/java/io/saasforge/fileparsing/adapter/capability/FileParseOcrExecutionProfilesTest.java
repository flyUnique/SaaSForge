package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

class FileParseOcrExecutionProfilesTest {
    @Test
    void concurrentIndependentPageUnitsWithTheSameProfileHaveDifferentBoundedStorageKeys() throws Exception {
        var f = new OcrParsingTestFixture();
        var keys = enforceUniqueStorageKeys(f, new CyclicBarrier(2));
        when(f.workspace.sourceEvidenceArtifacts()).thenReturn(List.of(f.artifacts.getFirst()));
        var first = unit(f, "page-1", 701L);
        var second = unit(f, "page-2", 701L);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var one = pool.submit(() -> FileParseOcrExecutionProfiles.freeze(first, selection("profile", "1"), f.profiles, f.mapper, f.port));
            var two = pool.submit(() -> FileParseOcrExecutionProfiles.freeze(second, selection("profile", "1"), f.profiles, f.mapper, f.port));
            assertThat(one.get(10, TimeUnit.SECONDS).profile()).isEqualTo(two.get(10, TimeUnit.SECONDS).profile());
        }
        assertThat(keys).hasSize(2).allSatisfy(key -> assertThat(key.length()).isLessThanOrEqualTo(160));
    }

    @Test
    void longestProfileIdentityAndDifferentStageAttemptsRemainDistinctAndWithinFileKeyLimit() {
        var f = new OcrParsingTestFixture();
        var keys = enforceUniqueStorageKeys(f, null);
        when(f.workspace.sourceEvidenceArtifacts()).thenReturn(List.of(f.artifacts.getFirst()));
        String code = "c".repeat(64);
        String version = "V".repeat(64);
        var profiles = new OcrExecutionProfileRegistry(List.of(new OcrExecutionProfileRegistry.RegisteredProfile(1L, code, version,
                "test", Map.of(), true)));
        FileParseOcrExecutionProfiles.freeze(unit(f, "page-1", 701L), selection(code, version), profiles, f.mapper, f.port);
        FileParseOcrExecutionProfiles.freeze(unit(f, "page-1", 702L), selection(code, version), profiles, f.mapper, f.port);
        assertThat(keys).hasSize(2).allSatisfy(key -> assertThat(key.length()).isLessThanOrEqualTo(160));
    }

    private static Map<String, Object> selection(String code, String version) { return Map.of("code", code, "version", version); }

    private static FileParseProcessorContext unit(OcrParsingTestFixture f, String code, Long receipt) {
        var original = f.context(FileParseStageCode.EXTRACT, Map.of());
        var inputs = new LinkedHashMap<>(original.safeInputs());
        inputs.put("executionUnitCode", code);
        return new FileParseProcessorContext(original.tenantId(), original.sourceAppId(), original.requestId(), original.stageCode(),
                inputs, original.safeParameters(), original.workspace(), original.workspaceWriter(), receipt);
    }

    private static Set<String> enforceUniqueStorageKeys(OcrParsingTestFixture f, CyclicBarrier barrier) {
        org.mockito.Mockito.reset(f.port, f.writer);
        Set<String> keys = ConcurrentHashMap.newKeySet();
        var ids = new AtomicLong(900);
        when(f.port.storeArtifact(any())).thenAnswer(invocation -> {
            StoreFileParseArtifactCommand c = invocation.getArgument(0);
            if (barrier != null) barrier.await(5, TimeUnit.SECONDS);
            if (!keys.add(c.idempotencyKey())) throw new IllegalStateException("duplicate system-execution idempotency key");
            if (c.idempotencyKey().length() > 160) throw new IllegalArgumentException("system execution key exceeds 160 characters");
            return new StoredFileParseArtifact("stored-" + ids.incrementAndGet(), "evidence.json", c.contentType(), c.bytes().length,
                    FileParseContentDigests.sha256Hex(c.bytes()));
        });
        when(f.writer.addArtifact(any())).thenAnswer(invocation -> {
            FileParseArtifactWrite c = invocation.getArgument(0);
            return new FileParseArtifact(ids.incrementAndGet(), c.tenantId(), c.sourceAppId(), c.requestId(), c.inputItemId(),
                    c.stageReceiptId(), c.artifactRole(), c.fileCode(), c.contentType(), c.sizeBytes(), c.checksumSha256(),
                    c.pageIndex(), c.pageLabel(), c.width(), c.height(), c.groupable(), c.restricted(), c.safeSummary(),
                    c.producedByType(), c.producedById(), c.producedByRef(), OcrParsingTestFixture.NOW);
        });
        return keys;
    }
}
