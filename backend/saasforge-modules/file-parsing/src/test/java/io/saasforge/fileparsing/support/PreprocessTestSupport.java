package io.saasforge.fileparsing.support;

import io.saasforge.fileparsing.application.preprocess.FileParsePreprocessService;
import io.saasforge.fileparsing.adapter.capability.FileParseImageNormalizer;
import io.saasforge.fileparsing.adapter.capability.FileParseZipInspector;
import io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation;
import io.saasforge.fileparsing.adapter.preprocess.ZipMemberPreprocessOperation;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessRegistry;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessResult;
import io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseArtifactRepository;
import io.saasforge.fileparsing.port.FileParsePreprocessOperation;
import io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;

/** In-memory infrastructure only; all rendering, verification and publication use the production service. */
public final class PreprocessTestSupport {
    private PreprocessTestSupport() { }
    public static FileParsePreprocessService create(FileParseArtifactPort files, FileParseWorkspaceWriter writer) {
        return create(files, writer, FileParseWorkloadGuard.unlimited());
    }
    public static FileParsePreprocessService create(FileParseArtifactPort files, FileParseWorkspaceWriter writer, FileParseWorkloadGuard guard) {
        return create(files, writer, guard, new MemoryUnits());
    }
    public static FileParsePreprocessService create(FileParseArtifactPort files, FileParseWorkspaceWriter writer,
            FileParseWorkloadGuard guard, FileParsePreprocessUnitRepository units) {
        return create(files, writer, units, List.of(new LocalImagePreprocessOperation(new FileParseImageNormalizer()),
                new PdfBoxPreprocessOperation(false, guard), new PdfBoxPreprocessOperation(true, guard), new ZipMemberPreprocessOperation(new FileParseZipInspector()), new io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation(), new io.saasforge.fileparsing.adapter.preprocess.LocalNativeContentPreprocessOperation(), new io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation()));
    }
    public static FileParsePreprocessService create(FileParseArtifactPort files, FileParseWorkspaceWriter writer,
            FileParsePreprocessUnitRepository units, List<FileParsePreprocessOperation> operations) {
        var current = new AtomicReference<FileParseProcessorContext>();
        var receipts = mock(FileParseStageReceiptRepository.class);
        when(receipts.findById(any(), any(), any())).thenAnswer(call -> {
            var c = current.get();
            var receipt = mock(FileParseStageReceiptSnapshot.class);
            when(receipt.receiptId()).thenReturn(c.stageReceiptId());
            when(receipt.requestId()).thenReturn(c.requestId());
            when(receipt.stageCode()).thenReturn(c.stageCode());
            when(receipt.requestGeneration()).thenReturn(1L);
            return Optional.of(receipt);
        });
        List<FileParseArtifact> published = new ArrayList<>();
        var publisher = (FileParseWorkspaceWriter) java.lang.reflect.Proxy.newProxyInstance(FileParseWorkspaceWriter.class.getClassLoader(),
                new Class<?>[]{FileParseWorkspaceWriter.class}, (proxy, method, args) -> {
                    try {
                        var result = method.invoke(writer, args);
                        if (result instanceof FileParseArtifact artifact) published.add(artifact);
                        return result;
                    } catch (java.lang.reflect.InvocationTargetException error) { throw error.getCause(); }
                });
        var artifacts = mock(FileParseArtifactRepository.class);
        when(artifacts.findByRequestId(any(), any(), any())).thenAnswer(call -> List.copyOf(published));
        return new FileParsePreprocessService(units, new FileParsePreprocessRegistry(operations), files, artifacts, receipts, publisher, Clock.systemUTC(), new io.saasforge.fileparsing.application.pipeline.FileParseStageTransactions()) {
            @Override public List<FileParsePreprocessResult> preparePdf(FileParseProcessorContext context, List<FileParsePreprocessPlan> plan,
                    io.saasforge.fileparsing.core.preprocess.FileParsePdfRecovery recovery) {
                current.set(context);
                return super.preparePdf(context, plan, recovery);
            }
            @Override public List<FileParsePreprocessResult> prepare(FileParseProcessorContext context, List<FileParsePreprocessPlan> plan) {
                current.set(context);
                return super.prepare(context, plan);
            }
        };
    }
    public static class MemoryUnits implements FileParsePreprocessUnitRepository {
        private final Map<String, FileParsePreprocessUnit> rows = new LinkedHashMap<>();
        private long next = 900000;
        @Override public List<FileParsePreprocessUnit> freezeBatch(FileParsePreprocessContext c, List<FileParsePreprocessPlan> plans, Instant now) {
            for (var p : plans) {
                var old = rows.get(key(c.scope(), p.unitCode()));
                if (old != null && !old.plan().digest().equals(p.digest())) throw new IllegalStateException("plan changed");
                rows.putIfAbsent(key(c.scope(), p.unitCode()), new FileParsePreprocessUnit(++next, c, p, FileParsePreprocessUnit.State.PENDING, 0, null, null, "async-job:401:preprocess-unit:" + next, null, null, false));
            }
            return plans.stream().map(p -> rows.get(key(c.scope(), p.unitCode()))).toList();
        }
        @Override public Optional<FileParsePreprocessUnit> claim(FileParsePreprocessContext c, String code, Instant now, Instant until) {
            var old = rows.get(key(c.scope(), code));
            if (old.state() == FileParsePreprocessUnit.State.SUCCEEDED || old.state() == FileParsePreprocessUnit.State.FAILED && !old.retryable()) return Optional.empty();
            var lease = new FileParsePreprocessUnit(old.id(), c, old.plan(), FileParsePreprocessUnit.State.RUNNING, old.attempt() + 1, UUID.randomUUID().toString(), until, old.executionRef(), null, null, false);
            rows.put(key(c.scope(), code), lease); return Optional.of(lease);
        }
        @Override public FileParsePreprocessResult complete(FileParsePreprocessUnit lease, Supplier<FileParsePreprocessResult> action, Instant now) {
            var result = action.get();
            rows.put(key(lease.context().scope(), lease.plan().unitCode()), new FileParsePreprocessUnit(lease.id(), lease.context(), lease.plan(), FileParsePreprocessUnit.State.SUCCEEDED, lease.attempt(), null, null, lease.executionRef(), result, null, false));
            return result;
        }
        @Override public boolean fail(FileParsePreprocessUnit lease, io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure failure, Instant now) {
            rows.put(key(lease.context().scope(), lease.plan().unitCode()), new FileParsePreprocessUnit(lease.id(), lease.context(), lease.plan(), FileParsePreprocessUnit.State.FAILED, lease.attempt(), null, null, lease.executionRef(), null, failure.code(), failure.retryable(), failure.kind())); return true;
        }
        @Override public boolean defer(FileParsePreprocessUnit lease, String reason, Instant nextRunAt, Instant now) { return false; }
        @Override public List<FileParsePreprocessUnit> findByRequest(FileParseExecutionScope scope) { return rows.values().stream().filter(row -> row.context().scope().equals(scope)).toList(); }
        @Override public Optional<FileParsePreprocessUnit> findByUnitCode(FileParseExecutionScope scope, String unitCode) {
            return Optional.ofNullable(rows.get(key(scope, unitCode)));
        }
        public void replace(FileParsePreprocessUnit unit) { rows.put(key(unit.context().scope(), unit.plan().unitCode()), unit); }
        private String key(FileParseExecutionScope s, String code) { return s + "/" + code; }
    }
}
