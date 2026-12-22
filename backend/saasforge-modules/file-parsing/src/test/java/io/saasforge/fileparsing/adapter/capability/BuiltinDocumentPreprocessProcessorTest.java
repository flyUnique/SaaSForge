package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.application.debug.FileParseDebugFlowPages;
import io.saasforge.fileparsing.application.toolflow.FileParseDemoFlowExecutionTest;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseFlowStageSchemas;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionExtractionInputs;
import io.saasforge.fileparsing.application.toolflow.stage.FileParseProductionUnitFlowAdmission;
import io.saasforge.fileparsing.adapter.toolflow.debug.DebugFlowToolSources;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.stage.FileParseStageReceiptStatus;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.toolflow.plan.FileParseFlowPlan;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner;
import io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope;
import io.saasforge.fileparsing.core.debug.FileParseDebugTechnicalPlan;
import io.saasforge.fileparsing.port.FileParseStageReceiptRepository;
import io.saasforge.fileparsing.port.FileParseStageReceiptSnapshot;
import io.saasforge.fileparsing.support.PopplerTestFixture;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.config.FileParsingProperties;
import io.saasforge.fileparsing.core.stage.FileParseArtifactRelationWrite;
import io.saasforge.fileparsing.core.stage.FileParseArtifactWrite;
import io.saasforge.fileparsing.core.stage.FileParseCandidateItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseCheckpointWrite;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseGroupItemsWrite;
import io.saasforge.fileparsing.core.stage.FileParseGroupWrite;
import io.saasforge.fileparsing.core.stage.FileParseInputItemWrite;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpointType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;
import io.saasforge.fileparsing.core.workspace.FileParseGroupState;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItemState;
import io.saasforge.fileparsing.core.workspace.FileParseInputSourceKind;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity;
import io.saasforge.fileparsing.port.FileParseArtifactContent;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.ExecuteFileParseMultimodalAiCommand;
import io.saasforge.fileparsing.port.FileParseMultimodalAiResult;
import io.saasforge.fileparsing.port.FileParseMultimodalAiService;
import io.saasforge.fileparsing.port.FileParseWorkloadGuard;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.ReadFileParseArtifactContentCommand;
import io.saasforge.fileparsing.port.ResolveFileParseInputArtifactCommand;
import io.saasforge.fileparsing.port.ResolvedFileParseInputArtifact;
import io.saasforge.fileparsing.port.StoreFileParseArtifactCommand;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace;
import io.saasforge.fileparsing.core.request.FileParseRequestStatus;
import io.saasforge.fileparsing.core.request.FileParseSubmissionMode;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BuiltinDocumentPreprocessProcessorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Long TENANT_ID = 7L;
    private static final Long SOURCE_APP_ID = 1L;
    private static final Long REQUEST_ID = 301L;
    private static final Instant NOW = Instant.parse("2026-09-01T10:00:00Z");

    @Test void publishedFlowFinalizationGroupsActualArtifactsWithoutRepeatingPreprocessing() {
        var files = new FakeArtifactPort();
        var writer = new FakeWorkspaceWriter();
        var source = inputArtifact(9001L, 8001L, "source", "image/png", 100, "a".repeat(64));
        var page = new FileParseArtifact(9002L, TENANT_ID, SOURCE_APP_ID, REQUEST_ID, 8001L, 7001L,
                FileParseArtifactRole.PREPROCESS_PAGE, "page", "image/png", 50, "b".repeat(64), 0, "1", 20, 30,
                true, true, Map.of(), "SYSTEM", null, "test:flow-publication", NOW);
        var context = context(writer, source, Map.of("groupingMode", "PER_PAGE"));
        var result = processor(files, writer, properties(false)).finishPublished(context, List.of(page));
        assertThat(result.createdArtifactIds()).containsExactly(9002L);
        assertThat(result.createdGroupIds()).hasSize(1);
        assertThat(writer.groupItems).extracting(FileParseGroupItem::artifactId).containsExactly(9002L);
        assertThat(files.readCommands).isEmpty();
        assertThat(files.stored).isEmpty();
        var companionText = new FileParseArtifact(9003L, TENANT_ID, SOURCE_APP_ID, REQUEST_ID, 8001L, 7001L,
                FileParseArtifactRole.NATIVE_TEXT, "text", "text/plain", 40, "c".repeat(64), null, null, null, null,
                true, true, Map.of(), "SYSTEM", null, "test:flow-publication", NOW);
        var secondWriter = new FakeWorkspaceWriter();
        var mixed = processor(files, secondWriter, properties(false)).finishPublished(
                context(secondWriter, source, Map.of("groupingMode", "PER_PAGE")), List.of(page, companionText));
        assertThat(mixed.createdGroupIds()).hasSize(1);
        assertThat(secondWriter.groupItems).extracting(FileParseGroupItem::artifactId).containsExactly(9002L);
        assertThatThrownBy(() -> processor(files, writer, properties(false)).finishPublished(context, List.of(source)))
                .hasMessageContaining("published");
    }

    @Test
    void declaredFontFailureUsesRealPopplerOnlyForFailedPageAndResumesWithoutRendererReplay() throws Exception {
        byte[] pdf = FileParsePdfInspectorTest.pdfBytes(2);
        var files = new FakeArtifactPort(); files.seed("recovery", "recovery.pdf", "application/pdf", pdf);
        var writer = new FakeWorkspaceWriter();
        int[] calls = {0, 0}; var popplerCalls = new AtomicInteger();
        var actual = new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false, FileParseWorkloadGuard.unlimited());
        var failing = new io.saasforge.fileparsing.port.FileParsePreprocessOperation() {
            public io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity identity() { return actual.identity(); }
            public Output execute(Input input, Map<String, Object> parameters) {
                calls[input.pageIndex()]++;
                if (input.pageIndex() == 1) throw new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                        io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.FONT_RENDER, "FILE_PARSE_PDF_RENDER_FAILED", null);
                return actual.execute(input, parameters);
            }
        };
        var directory = java.nio.file.Files.createTempDirectory("pdf-recovery-");
        try {
            var poppler = PopplerTestFixture.installed(directory).operation(directory);
            var counting = new io.saasforge.fileparsing.port.FileParsePreprocessOperation() {
                public io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity identity() { return poppler.identity(); }
                public void requireAvailable() { poppler.requireAvailable(); }
                public Output execute(Input input, Map<String, Object> parameters) { popplerCalls.incrementAndGet(); return poppler.execute(input, parameters); }
            };
            var units = new io.saasforge.fileparsing.support.PreprocessTestSupport.MemoryUnits();
            var service = io.saasforge.fileparsing.support.PreprocessTestSupport.create(files, writer, units, List.of(failing, counting,
                    new io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation(),
                    new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new FileParseImageNormalizer())));
            var processor = new BuiltinDocumentPreprocessProcessor(files, new FileParseZipInspector(), new FileParsePdfInspector(),
                    new FileParseImageNormalizer(), properties(true), service);
            var recipe = Map.of("code", "poppler-page", "version", "1", "steps", List.of(Map.of("operation",
                    OBJECT_MAPPER.convertValue(poppler.identity(), Map.class), "parameters", Map.of("dpi", 72))));
            var context = context(writer, inputArtifact(9001L, 8001L, "recovery", "application/pdf", pdf.length, sha256(pdf)),
                    Map.of("groupingMode", "PER_PAGE", "pdfRecovery", Map.of("onFailure", List.of("FONT_RENDER", "ENCODING"), "recipes", List.of(recipe))));
            var result = processor.execute(context);
            assertThat(calls).containsExactly(1, 1); assertThat(popplerCalls).hasValue(1);
            assertThat(result.createdArtifactIds()).hasSize(2);
            assertThat(writer.artifacts.getLast().safeSummary()).containsEntry("renderer", "poppler");
            var frozen = units.findByRequest(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(TENANT_ID, SOURCE_APP_ID, REQUEST_ID));
            var policy = io.saasforge.fileparsing.core.preprocess.FileParsePdfRecovery.parse(context.safeParameters().get("pdfRecovery"), OBJECT_MAPPER);
            var policyDigest = io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(OBJECT_MAPPER.valueToTree(
                    Map.of("onFailure", List.of("ENCODING", "FONT_RENDER"), "recipes", policy.recipes())));
            assertThat(frozen.stream().filter(unit -> unit.plan().unitCode().startsWith("pdf-recovery-")).toList()).hasSize(2).allSatisfy(unit -> {
                var relation = unit.plan().recoveryAttempt(); assertThat(relation).isNotNull();
                assertThat(relation.policyDigest()).isEqualTo(policyDigest); assertThat(relation.attemptIndex()).isEqualTo(1);
                var primary = frozen.stream().filter(value -> value.plan().unitCode().equals(relation.primaryUnitCode())).findFirst().orElseThrow();
                assertThat(relation.primaryPlanDigest()).isEqualTo(primary.plan().digest());
                assertThat(unit.plan().pageIndex()).isEqualTo(primary.plan().pageIndex());
            });
            processor.execute(context);
            assertThat(calls).containsExactly(1, 1); assertThat(popplerCalls).hasValue(1);
            assertThat(writer.artifacts).hasSize(2);
            assertThat(units.findByRequest(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(TENANT_ID, SOURCE_APP_ID, REQUEST_ID)))
                    .filteredOn(unit -> unit.state() == io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit.State.FAILED)
                    .singleElement().satisfies(unit -> assertThat(unit.safeErrorCode()).isEqualTo("FILE_PARSE_PDF_RENDER_FAILED"));
        } finally { java.nio.file.Files.delete(directory); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 3, 6})
    void pdfRecoveryDependencyChecksReadsAndFreezesGrowLinearly(int pages) throws Exception {
        byte[] pdf = FileParsePdfInspectorTest.pdfBytes(pages);
        var files = new FakeArtifactPort(); files.seed("linear", "linear.pdf", "application/pdf", pdf);
        var writer = new FakeWorkspaceWriter(); var available = new AtomicInteger(); var rendered = new AtomicInteger(); var freezes = new AtomicInteger();
        var actual = new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false, FileParseWorkloadGuard.unlimited());
        var primary = new io.saasforge.fileparsing.port.FileParsePreprocessOperation() {
            public io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity identity() { return actual.identity(); }
            public Output execute(Input input, Map<String, Object> parameters) {
                throw new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                        io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.FONT_RENDER, "FILE_PARSE_PDF_RENDER_FAILED", null);
            }
        };
        var alternate = new io.saasforge.fileparsing.port.FileParsePreprocessOperation() {
            public io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity identity() {
                return new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity("poppler.render", "test", "a".repeat(64));
            }
            public void requireAvailable() { available.incrementAndGet(); }
            public Output execute(Input input, Map<String, Object> parameters) { rendered.incrementAndGet(); return actual.execute(input, parameters); }
        };
        var units = new io.saasforge.fileparsing.support.PreprocessTestSupport.MemoryUnits() {
            @Override public List<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit> freezeBatch(
                    io.saasforge.fileparsing.core.preprocess.FileParsePreprocessContext fence,
                    List<io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan> plans, Instant now) {
                freezes.incrementAndGet(); return super.freezeBatch(fence, plans, now);
            }
        };
        var service = io.saasforge.fileparsing.support.PreprocessTestSupport.create(files, writer, units, List.of(primary, alternate,
                new io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation(),
                new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new FileParseImageNormalizer())));
        var processor = new BuiltinDocumentPreprocessProcessor(files, new FileParseZipInspector(), new FileParsePdfInspector(), new FileParseImageNormalizer(), properties(true), service);
        var recipe = Map.of("code", "fallback", "version", "1", "steps", List.of(Map.of("operation",
                OBJECT_MAPPER.convertValue(alternate.identity(), Map.class), "parameters", Map.of("dpi", 72))));
        var context = context(writer, inputArtifact(9001L, 8001L, "linear", "application/pdf", pdf.length, sha256(pdf)),
                Map.of("pdfRecovery", Map.of("onFailure", List.of("FONT_RENDER"), "recipes", List.of(recipe))));
        processor.execute(context);
        assertThat(available.get()).isLessThanOrEqualTo(pages + 1);
        assertThat(files.readCommands.size()).isLessThanOrEqualTo(4 * pages + 3);
        assertThat(freezes).hasValue(2); assertThat(rendered).hasValue(pages);
        int reads = files.readCommands.size(); int checks = available.get();
        System.out.println("PDF recovery initial pages=" + pages + " availability=" + checks + " reads=" + reads + " freezes=" + freezes.get());
        processor.execute(context);
        assertThat(files.readCommands.size() - reads).isLessThanOrEqualTo(3 * pages + 3);
        assertThat(available.get() - checks).isEqualTo(1);
        assertThat(freezes).hasValue(4); assertThat(rendered).hasValue(pages);
        System.out.println("PDF recovery resume pages=" + pages + " availability=" + (available.get() - checks) + " reads=" + (files.readCommands.size() - reads));
        var scope = new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(TENANT_ID, SOURCE_APP_ID, REQUEST_ID);
        var saved = units.findByRequest(scope).stream().filter(unit -> unit.plan().recoveryAttempt() != null).findFirst().orElseThrow();
        var savedPlan = saved.plan(); var relation = savedPlan.recoveryAttempt();
        for (var changed : List.of(
                new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan.PdfRecoveryAttempt("wrong-primary", relation.primaryPlanDigest(), relation.policyDigest(), relation.attemptIndex()),
                new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan.PdfRecoveryAttempt(relation.primaryUnitCode(), "c".repeat(64), relation.policyDigest(), relation.attemptIndex()),
                new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan.PdfRecoveryAttempt(relation.primaryUnitCode(), relation.primaryPlanDigest(), "c".repeat(64), relation.attemptIndex()),
                new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan.PdfRecoveryAttempt(relation.primaryUnitCode(), relation.primaryPlanDigest(), relation.policyDigest(), 2))) {
            var forged = new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessPlan(savedPlan.unitCode(), savedPlan.sourceArtifactId(), savedPlan.inputDigest(),
                    savedPlan.pageIndex(), savedPlan.order(), savedPlan.recipe(), savedPlan.outputRole(), savedPlan.relationType(), savedPlan.maximumBatchOutputBytes(), changed);
            units.replace(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit(saved.id(), saved.context(), forged, saved.state(), saved.attempt(),
                    saved.leaseToken(), saved.leaseUntil(), saved.executionRef(), saved.result(), saved.safeErrorCode(), saved.retryable(), saved.failureKind()));
            assertThatThrownBy(() -> processor.execute(context)).isInstanceOf(RuntimeException.class);
            assertThat(rendered).hasValue(pages);
            units.replace(saved);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"AUTHORIZATION", "SCOPE", "BUDGET", "SOURCE", "GEOMETRY", "CONFIGURATION", "CONTENT", "STRUCTURE", "TEMPORARY", "SAVE_REFUSED", "CANCELLED", "UNTYPED"})
    void recoveryNeverAdvancesOnHardOrTransientFailureOrWithoutSavedFailure(String mode) throws Exception {
        byte[] pdf = FileParsePdfInspectorTest.pdfBytes(1);
        var files = new FakeArtifactPort(); files.seed("guard", "guard.pdf", "application/pdf", pdf);
        var writer = new FakeWorkspaceWriter(); var primaryCalls = new AtomicInteger(); var alternateCalls = new AtomicInteger();
        var primary = new io.saasforge.fileparsing.port.FileParsePreprocessOperation() {
            public io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity identity() {
                return io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation.descriptor(false);
            }
            public Output execute(Input input, Map<String, Object> parameters) {
                primaryCalls.incrementAndGet();
                var kind = Set.of("SAVE_REFUSED", "CANCELLED", "UNTYPED").contains(mode) ? io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.FONT_RENDER
                        : io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.valueOf(mode);
                throw new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(kind, "FILE_PARSE_PDF_RENDER_FAILED", null);
            }
        };
        var alternate = new io.saasforge.fileparsing.port.FileParsePreprocessOperation() {
            public io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity identity() {
                return io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation.descriptor(true);
            }
            public Output execute(Input input, Map<String, Object> parameters) { alternateCalls.incrementAndGet(); throw new AssertionError("must not advance"); }
        };
        var units = new io.saasforge.fileparsing.support.PreprocessTestSupport.MemoryUnits() {
            @Override public boolean fail(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit lease,
                    io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure failure, Instant now) {
                if (mode.equals("SAVE_REFUSED")) return false;
                if (mode.equals("CANCELLED")) throw new IllegalStateException("request cancelled under parent lock");
                var recorded = super.fail(lease, failure, now);
                if (mode.equals("UNTYPED")) replace(new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit(lease.id(), lease.context(), lease.plan(),
                        io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit.State.FAILED, lease.attempt(), null, null,
                        lease.executionRef(), null, failure.code(), false));
                return recorded;
            }
        };
        var service = io.saasforge.fileparsing.support.PreprocessTestSupport.create(files, writer, units, List.of(primary, alternate,
                new io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation(),
                new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new FileParseImageNormalizer())));
        var processor = new BuiltinDocumentPreprocessProcessor(files, new FileParseZipInspector(), new FileParsePdfInspector(),
                new FileParseImageNormalizer(), properties(true), service);
        var recipe = Map.of("code", "normalize-first", "version", "1", "steps", List.of(
                Map.of("operation", OBJECT_MAPPER.convertValue(alternate.identity(), Map.class), "parameters", Map.of()),
                Map.of("operation", OBJECT_MAPPER.convertValue(primary.identity(), Map.class), "parameters", Map.of())));
        var context = context(writer, inputArtifact(9001L, 8001L, "guard", "application/pdf", pdf.length, sha256(pdf)),
                Map.of("pdfRecovery", Map.of("onFailure", List.of("FONT_RENDER"), "recipes", List.of(recipe))));
        assertThatThrownBy(() -> processor.execute(context)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> processor.execute(context)).isInstanceOf(RuntimeException.class);
        assertThat(alternateCalls).hasValue(0);
        assertThat(primaryCalls).hasValue(Set.of("SAVE_REFUSED", "CANCELLED", "TEMPORARY").contains(mode) ? 2 : 1);
        assertThat(writer.artifacts).isEmpty();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void restartsFailedSecondPageWithoutRenderingOrPublishingSuccessfulFirstPageAgain(boolean withText) throws Exception {
        byte[] pdf = FileParsePdfInspectorTest.pdfBytes(2);
        if (withText) {
            try (var document = org.apache.pdfbox.Loader.loadPDF(pdf); var output = new ByteArrayOutputStream()) {
                try (var stream = new org.apache.pdfbox.pdmodel.PDPageContentStream(document, document.getPage(0))) {
                    stream.beginText(); stream.setFont(new org.apache.pdfbox.pdmodel.font.PDType1Font(org.apache.pdfbox.pdmodel.font.Standard14Fonts.FontName.HELVETICA), 12);
                    stream.newLineAtOffset(10, 20); stream.showText("Original native text"); stream.endText();
                }
                document.save(output); pdf = output.toByteArray();
            }
        }
        var files = new FakeArtifactPort(); files.seed("recovery", "recovery.pdf", "application/pdf", pdf);
        var writer = new FakeWorkspaceWriter();
        int[] calls = {0, 0};
        var actual = new io.saasforge.fileparsing.adapter.preprocess.PdfBoxPreprocessOperation(false, FileParseWorkloadGuard.unlimited());
        var failing = new io.saasforge.fileparsing.port.FileParsePreprocessOperation() {
            @Override public io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity identity() { return actual.identity(); }
            @Override public Output execute(Input input, Map<String, Object> parameters) {
                if (++calls[input.pageIndex()] == 1 && input.pageIndex() == 1)
                    throw new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                            io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.TEMPORARY, "PAGE_TEMPORARY", null);
                return actual.execute(input, parameters);
            }
        };
        var units = new io.saasforge.fileparsing.support.PreprocessTestSupport.MemoryUnits();
        var service = io.saasforge.fileparsing.support.PreprocessTestSupport.create(files, writer, units,
                List.of(failing, new io.saasforge.fileparsing.adapter.preprocess.PdfBoxNativeTextPreprocessOperation(), new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new FileParseImageNormalizer())));
        var processor = new BuiltinDocumentPreprocessProcessor(files, new FileParseZipInspector(), new FileParsePdfInspector(),
                new FileParseImageNormalizer(), properties(true), service);
        var context = context(writer, inputArtifact(9001L, 8001L, "recovery", "application/pdf", pdf.length, sha256(pdf)), Map.of("groupingMode", "PER_PAGE"));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> processor.execute(context))
                .isInstanceOf(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.class);
        assertThat(writer.artifacts).hasSize(withText ? 2 : 1);
        assertThat(writer.groups).isEmpty();
        var firstIds = writer.artifacts.stream().map(FileParseArtifact::artifactId).toList();
        var result = processor.execute(context);
        assertThat(calls).containsExactly(1, 2);
        assertThat(writer.artifacts).hasSize(withText ? 3 : 2);
        assertThat(result.createdArtifactIds()).startsWith(firstIds.toArray(Long[]::new));
        assertThat(result.createdArtifactIds()).endsWith(writer.artifacts.getLast().artifactId());
        assertThat(writer.groups).hasSize(2);
        assertThat(units.findByRequest(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(TENANT_ID, SOURCE_APP_ID, REQUEST_ID)))
                .extracting(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit::attempt).containsExactlyElementsOf(withText ? List.of(1, 1, 2) : List.of(1, 2));
        String outputFile = writer.artifacts.getFirst().fileCode();
        var saved = files.contents.remove(outputFile);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> processor.execute(context))
                .isInstanceOf(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.class);
        files.seed(outputFile, saved.safeFilename(), saved.contentType(), new byte[]{1, 2, 3});
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> processor.execute(context))
                .isInstanceOf(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.class);
        assertThat(calls).containsExactly(1, 2);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(longs = {1, 100})
    void refusesSingleAndCumulativeCropByteBudgetBeforeFinalAssembly(long maximumTotalBytes) {
        byte[] image = pngBytes(40,20);
        var files = new FakeArtifactPort(); files.seed("budget", "budget.png", "image/png", image);
        var writer = new FakeWorkspaceWriter();
        var context = context(writer,inputArtifact(9001L,8001L,"budget","image/png",image.length,sha256(image)),
                Map.of("groupingMode","PER_PAGE","regions",Map.of("detectorCode","configured.grid","options",Map.of("rows",1,"columns",2),"maximumTotalBytes",maximumTotalBytes)));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> processor(files,writer,properties(true)).execute(context))
                .isInstanceOf(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.class)
                .satisfies(error -> assertThat(((io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure)error).kind())
                        .isEqualTo(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.BUDGET));
        assertThat(writer.groups).isEmpty();
        assertThat(writer.artifacts).hasSize(maximumTotalBytes == 1 ? 1 : 2);
        if (maximumTotalBytes == 100) assertThat(writer.artifacts.getLast().sizeBytes()).isLessThan(100);
    }

    @Test
    void recoveredCropBatchCountsPreviouslySucceededBytesWithoutRenderingThemAgain() {
        byte[] image = pngBytes(40,20);
        var files = new FakeArtifactPort(); files.seed("budget", "budget.png", "image/png", image);
        var writer = new FakeWorkspaceWriter();
        var actual = new io.saasforge.fileparsing.adapter.preprocess.LocalCropPreprocessOperation();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var failSecondOnce = new io.saasforge.fileparsing.port.FileParsePreprocessOperation() {
            @Override public io.saasforge.fileparsing.core.preprocess.FileParsePreprocessIdentity identity() { return actual.identity(); }
            @Override public Output execute(Input input, Map<String,Object> parameters) {
                if (calls.incrementAndGet() == 2) throw new io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure(
                        io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.TEMPORARY,"CROP_TEMPORARY",null);
                return actual.execute(input,parameters);
            }
        };
        var units = new io.saasforge.fileparsing.support.PreprocessTestSupport.MemoryUnits();
        var service = io.saasforge.fileparsing.support.PreprocessTestSupport.create(files,writer,units,
                List.of(failSecondOnce,new io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation(new FileParseImageNormalizer())));
        var processor = new BuiltinDocumentPreprocessProcessor(files,new FileParseZipInspector(),new FileParsePdfInspector(),new FileParseImageNormalizer(),properties(true),service);
        var context = context(writer,inputArtifact(9001L,8001L,"budget","image/png",image.length,sha256(image)),
                Map.of("groupingMode","PER_PAGE","regions",Map.of("detectorCode","configured.grid","options",Map.of("rows",1,"columns",2),"maximumTotalBytes",100)));
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> processor.execute(context)).hasMessage("CROP_TEMPORARY");
        assertThat(writer.artifacts).hasSize(2);
        var successfulId = writer.artifacts.getLast().artifactId();
        var frozenCrops = units.findByRequest(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(TENANT_ID,SOURCE_APP_ID,REQUEST_ID))
                .stream().filter(unit -> unit.plan().recipe().code().equals("page-crops")).toList();
        assertThat(frozenCrops).hasSize(2).allSatisfy(unit -> assertThat(unit.plan().maximumBatchOutputBytes()).isEqualTo(100));
        var tinyParameters = new java.util.LinkedHashMap<>(frozenCrops.getFirst().plan().recipe().steps().getFirst().parameters());
        tinyParameters.put("maxOutputBytes",1);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> actual.execute(new io.saasforge.fileparsing.port.FileParsePreprocessOperation.Input(image,"image/png",0),tinyParameters))
                .isInstanceOf(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.class)
                .hasMessage("FILE_PARSE_REGION_BYTE_LIMIT");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> processor.execute(context))
                .isInstanceOf(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.class)
                .satisfies(error -> assertThat(((io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure)error).kind())
                        .isEqualTo(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessFailure.Kind.BUDGET));
        assertThat(calls.get()).isEqualTo(3);
        assertThat(writer.artifacts).hasSize(2);
        assertThat(writer.artifacts.getLast().artifactId()).isEqualTo(successfulId);
        assertThat(writer.groups).isEmpty();
    }

    @Test
    void defaultAutomaticChainStoresSelectionThenGroupsActualCrops() {
        byte[] image = pngBytes(40, 20);
        FakeArtifactPort port = new FakeArtifactPort();
        port.seed("automatic", "automatic.png", "image/png", image);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        var original = inputArtifact(9001L, 8001L, "automatic", "image/png", image.length, sha256(image));
        var result = processor(port, writer, properties(true)).execute(context(writer, original,
                Map.of("groupingMode", "PER_PAGE", "regions", Map.of("detectorCode", "strategy.chain", "options",
                        Map.of("steps", List.of(Map.of("detectorCode", "local.whitespace", "options", Map.of("axis", "Y")),
                                Map.of("detectorCode", "configured.grid", "options", Map.of("rows", 1, "columns", 2))), "minimumRegions", 2)))));
        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.artifacts).filteredOn(a -> a.artifactRole() == FileParseArtifactRole.EVIDENCE).hasSize(1);
        assertThat(writer.groupItems).hasSize(2);
        assertThat(writer.artifacts).filteredOn(a -> a.safeSummary().containsKey("geometry")).hasSize(2);
    }

    @Test
    void configuredGridKeepsFullPageAndGroupsOnlyCropsWithServerGeometry() throws Exception {
        byte[] image = pngBytes(40, 20);
        FakeArtifactPort port = new FakeArtifactPort();
        port.seed("regions", "regions.png", "image/png", image);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        var original = inputArtifact(9001L, 8001L, "regions", "image/png", image.length, sha256(image));
        var result = processor(port, writer, properties(true)).execute(context(writer, original,
                Map.of("groupingMode", "PER_PAGE", "regions", Map.of("detectorCode", "configured.grid",
                        "options", Map.of("rows", 1, "columns", 2)))));
        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.artifacts).hasSize(3);
        var page = writer.artifacts.getFirst();
        assertThat(page.groupable()).isTrue();
        assertThat(writer.groupItems).extracting(FileParseGroupItem::artifactId)
                .containsExactly(writer.artifacts.get(1).artifactId(), writer.artifacts.get(2).artifactId());
        assertThat(writer.artifacts.subList(1, 3)).allSatisfy(crop -> {
            assertThat(crop.artifactRole()).isEqualTo(FileParseArtifactRole.PREPROCESS_PAGE);
            assertThat(crop.width()).isEqualTo(20);
            assertThat(crop.height()).isEqualTo(20);
            JsonNode geometry = OBJECT_MAPPER.valueToTree(crop.safeSummary()).path("geometry");
            assertThat(geometry.path("sourceArtifactId").asText()).isEqualTo(page.artifactId().toString());
            assertThat(geometry.path("rootArtifactId").asText()).isEqualTo(original.artifactId().toString());
            assertThat(geometry.path("pageIndex").asInt()).isZero();
            assertThat(geometry.path("coordinateSpace").asText()).isEqualTo("NORMALIZED_TOP_LEFT");
        });
        assertThat(writer.relations).hasSize(3);
        assertThat(port.contents.get("regions").bytes()).isEqualTo(image);
    }

    @Test
    void archiveRegionPreservesTopInputAndCanonicalPageLineage() {
        byte[] archive = zipBytes(Map.of("image.png", pngBytes(40, 20)));
        FakeArtifactPort port = new FakeArtifactPort();
        port.seed("archive-regions", "archive.zip", "application/zip", archive);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        var result = processor(port, writer, properties(true)).execute(context(writer,
                inputArtifact(9001L, 8001L, "archive-regions", "application/zip", archive.length, sha256(archive)),
                Map.of("groupingMode", "PER_PAGE", "regions", Map.of("detectorCode", "configured.grid",
                        "options", Map.of("rows", 1, "columns", 2)))));
        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.artifacts).hasSize(4);
        var member = writer.artifacts.getFirst();
        var page = writer.artifacts.get(1);
        assertThat(writer.artifacts.subList(2, 4)).allSatisfy(crop -> {
            JsonNode geometry = OBJECT_MAPPER.valueToTree(crop.safeSummary()).path("geometry");
            assertThat(geometry.path("rootArtifactId").asText()).isEqualTo("9001");
            assertThat(geometry.path("sourceArtifactId").asText()).isEqualTo(page.artifactId().toString());
            assertThat(crop.inputItemId()).isEqualTo(member.inputItemId());
        });
        assertThat(writer.relations).extracting(FileParseArtifactRelation::relationType).containsExactly(
                FileParseArtifactRelationType.ARCHIVE_CONTAINS, FileParseArtifactRelationType.IMAGE_NORMALIZED_TO,
                FileParseArtifactRelationType.EVIDENCE_OF, FileParseArtifactRelationType.EVIDENCE_OF);
        assertThat(writer.groupItems).extracting(FileParseGroupItem::artifactId)
                .containsExactly(writer.artifacts.get(2).artifactId(), writer.artifacts.get(3).artifactId());
    }

    @Test
    void regionBudgetRejectsBeforeWritingCropsAndEmptyDetectorHasExplicitPolicy() {
        for (Map<String, Object> config : List.<Map<String, Object>>of(
                Map.of("detectorCode", "configured.grid", "maximumRegions", 1, "options", Map.of("rows", 1, "columns", 2)),
                Map.of("detectorCode", "configured.rectangles", "options", Map.of("rectangles", List.of())))) {
            byte[] image = pngBytes(40, 20);
            FakeArtifactPort port = new FakeArtifactPort();
            port.seed("regions", "regions.png", "image/png", image);
            FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
            var result = processor(port, writer, properties(true)).execute(context(writer,
                    inputArtifact(9001L, 8001L, "regions", "image/png", image.length, sha256(image)),
                    Map.of("regions", config)));
            assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.FAILED);
            assertThat(writer.artifacts).hasSize(1);
            assertThat(writer.issues).singleElement().satisfies(issue -> assertThat(issue.issueCode()).startsWith("FILE_PARSE_REGION_"));
        }
    }

    @Test
    void preservesNativeTextJsonAndCsvAsAuthorizedGroupableArtifacts() {
        for (String type : List.of("text/plain", "application/json", "text/csv")) {
            byte[] bytes = (type.equals("application/json") ? "{\"name\":\"A\"}"
                    : type.equals("text/csv") ? "name,value\nA,1\n" : "\ufeff原生文字 🧪").getBytes(java.nio.charset.StandardCharsets.UTF_8);
            FakeArtifactPort port = new FakeArtifactPort();
            port.seed("native", "input.txt", type, bytes);
            FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
            var units = new io.saasforge.fileparsing.support.PreprocessTestSupport.MemoryUnits();
            FileParseProcessorResult result = processor(port, writer, properties(true), units).execute(context(writer,
                    inputArtifact(9001L, 8001L, "native", type, bytes.length, sha256(bytes)),
                    Map.of("groupingMode", "PER_INPUT")));
            assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
            assertThat(writer.artifacts).singleElement().satisfies(artifact -> {
                assertThat(artifact.artifactRole()).isEqualTo(FileParseArtifactRole.NATIVE_TEXT);
                assertThat(artifact.contentType()).isEqualTo(type);
                assertThat(artifact.groupable()).isTrue();
                assertThat(artifact.safeSummary()).containsEntry("textLength", FileParseNativeContent.text(bytes).length());
            });
            assertThat(writer.relations).singleElement().satisfies(relation -> {
                assertThat(relation.parentArtifactId()).isEqualTo(9001L);
                assertThat(relation.relationType()).isEqualTo(FileParseArtifactRelationType.EVIDENCE_OF);
            });
            assertThat(result.createdGroupIds()).hasSize(1);
            assertThat(result.safePayload()).containsEntry("nativeTextArtifactCount", 1);
            assertThat(units.findByRequest(new io.saasforge.fileparsing.core.flow.FileParseExecutionScope(TENANT_ID, SOURCE_APP_ID, REQUEST_ID)))
                    .singleElement().satisfies(unit -> {
                        assertThat(unit.state()).isEqualTo(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit.State.SUCCEEDED);
                        assertThat(unit.plan().sourceArtifactId()).isEqualTo(9001L);
                        assertThat(unit.plan().inputDigest()).isEqualTo(sha256(bytes));
                        assertThat(unit.result().artifact().artifactId()).isEqualTo(writer.artifacts.getFirst().artifactId());
                        assertThat(unit.result().artifact().checksumSha256()).isEqualTo(sha256(bytes));
                        assertThat(port.contents.get(unit.result().artifact().fileCode()).bytes()).isEqualTo(bytes);
                    });
        }
    }

    @Test
    void nativePreprocessProbeAndExtractionUseRealAuthorizedArtifactsAndSourceLineage() {
        byte[] bytes = "{\"documentType\":\"example\",\"amount\":12.40}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        FakeArtifactPort port = new FakeArtifactPort();
        port.seed("native", "input.json", "application/json", bytes);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        var before = context(writer, inputArtifact(9001L, 8001L, "native", "application/json", bytes.length, sha256(bytes)),
                Map.of("groupingMode", "PER_INPUT"));
        processor(port, writer, properties(true)).execute(before);
        var workspace = new FileParseStageWorkspace(before.workspace().request(), before.workspace().inputItems(),
                List.copyOf(writer.artifacts), List.copyOf(writer.groups), List.copyOf(writer.groupItems), List.of(), List.of(), Optional.empty());
        var probe = new NativeDocumentPreparseProcessor(port).execute(new FileParseProcessorContext(TENANT_ID, SOURCE_APP_ID,
                REQUEST_ID, FileParseStageCode.PREPARSE, Map.of(), Map.of("rules", List.of(Map.of("contains", "example",
                "documentType", "configured-neutral-type", "confidence", 1))), workspace, writer));
        assertThat(OBJECT_MAPPER.valueToTree(probe.safePayload()).path("documentProbes").path(writer.groups.getFirst().groupId().toString())
                .path("documentType").asText()).isEqualTo("configured-neutral-type");
        var extracted = new NativeDocumentExtractProcessor(port).execute(new FileParseProcessorContext(TENANT_ID, SOURCE_APP_ID,
                REQUEST_ID, FileParseStageCode.EXTRACT, probe.safePayload(), Map.of(), workspace, writer));
        var payload = OBJECT_MAPPER.valueToTree(extracted.safePayload()).path("extractedCandidateGroups").get(0);
        assertThat(payload.path("groupId").asText()).isEqualTo(writer.groups.getFirst().groupId().toString());
        assertThat(payload.path("candidate").path("fields").path("amount").decimalValue()).isEqualByComparingTo("12.40");
        assertThat(payload.path("candidate").path("sourceReferences").get(0).path("artifactId").asText())
                .isEqualTo(workspace.artifacts().getFirst().artifactId().toString());
        assertThat(extracted.createdArtifactIds()).hasSize(1);
        for (long[] otherScope : List.of(new long[]{TENANT_ID, 2L}, new long[]{8L, SOURCE_APP_ID})) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> new NativeDocumentExtractProcessor(port).execute(
                    new FileParseProcessorContext(otherScope[0], otherScope[1], REQUEST_ID, FileParseStageCode.EXTRACT,
                            Map.of(), Map.of(), workspace, writer)))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("scope");
        }
    }

    @Test
    void imageQualityPolicyRaisesIssueAndKeepsOriginalSource() throws Exception {
        byte[] image = pngBytes(40, 40);
        FakeArtifactPort port = new FakeArtifactPort();
        port.seed("image", "image.png", "image/png", image);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        var original = inputArtifact(9001L, 8001L, "image", "image/png", image.length, sha256(image));
        var result = processor(port, writer, properties(true)).execute(context(writer, original,
                Map.of("imageMinimumContrast", 0.1, "imageQualityPolicy", "REPORT", "imageEnhancement", Map.of("contrast", 1.2))));
        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(result.issues()).singleElement().satisfies(issue -> assertThat(issue.issueCode()).isEqualTo("FILE_PARSE_IMAGE_QUALITY_LOW"));
        assertThat(writer.artifacts.getFirst().safeSummary()).containsKey("imageQuality");
        assertThat(port.contents.get("image").bytes()).isEqualTo(image);
        assertThat(writer.relations.getFirst().parentArtifactId()).isEqualTo(original.artifactId());
    }

    @Test
    void builtInFlowReferenceCreatesOneConfirmedByUserGroupWithTwoNativeMembers() {
        byte[] zip = new io.saasforge.fileparsing.application.debug.FileParseDebugDemoReference().sampleBytes();
        var definition = new io.saasforge.fileparsing.application.debug.FileParseDebugDemoProfileDefinitionFactory().definition(9L);
        var stage = definition.stages().stream().filter(value -> value.stageCode() == FileParseStageCode.PREPROCESS).findFirst().orElseThrow();
        FakeArtifactPort port = new FakeArtifactPort(); port.seed("reference", "reference.zip", "application/zip", zip);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        var units = new io.saasforge.fileparsing.support.PreprocessTestSupport.MemoryUnits();
        var result = processor(port, writer, new FileParsingProperties(), units).execute(context(writer,
                inputArtifact(9001L, 8001L, "reference", "application/zip", zip.length, sha256(zip)), stage.safeParameters()));
        assertThat(result.outcome()).as("%s / %s", result.safePayload(), result.issues()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.WAITING_CONFIRMATION);
        assertThat(result.createdGroupIds()).hasSize(1);
        assertThat(writer.groupItems).hasSize(2);
        assertThat(writer.checkpoints).hasSize(1);
        var nativeArtifacts = writer.artifacts.stream().filter(value -> value.artifactRole() == FileParseArtifactRole.NATIVE_TEXT).toList();
        assertThat(nativeArtifacts).hasSize(2);
        assertThat(units.findByRequest(new FileParseExecutionScope(TENANT_ID, SOURCE_APP_ID, REQUEST_ID)))
                .hasSize(4).allSatisfy(unit -> assertThat(unit.state()).isEqualTo(io.saasforge.fileparsing.core.preprocess.FileParsePreprocessUnit.State.SUCCEEDED));
        assertThat(units.findByRequest(new FileParseExecutionScope(TENANT_ID, SOURCE_APP_ID, REQUEST_ID)).stream()
                .filter(unit -> unit.plan().outputRole() == FileParseArtifactRole.NATIVE_TEXT).map(unit -> unit.result().artifact().artifactId()))
                .containsExactlyElementsOf(nativeArtifacts.stream().map(FileParseArtifact::artifactId).toList());
        var texts = nativeArtifacts.stream().map(value -> FileParseNativeContent.text(port.contents.get(value.fileCode()).bytes())).toList();
        assertPreprocessedReferenceEntersProductionAndGoldenFlows(nativeArtifacts, writer.artifacts, writer.groups.getFirst().groupId(), texts);
    }

    private void assertPreprocessedReferenceEntersProductionAndGoldenFlows(List<FileParseArtifact> selected,
            List<FileParseArtifact> evidence, Long groupId, List<String> texts) {
        // Confirmation and accepted receipt are controlled facts; artifact metadata comes unmodified from the real producer.
        var scope = new FileParseExecutionScope(TENANT_ID, SOURCE_APP_ID, REQUEST_ID);
        var ids = selected.stream().map(FileParseArtifact::artifactId).toList();
        var plan = new FileParseUnitPlan("root", groupId, ids, 600L, "handler", "flow.extract", "1", Map.of(), "a".repeat(64), null, FileParseUnitKind.ROOT, null);
        var unit = new FileParseUnitSnapshot(800L, scope, plan, FileParseUnitSnapshot.State.RUNNING, 7, 1, NOW.plusSeconds(600), null, null, List.of(), null, false);
        var owner = new FileParseFlowOwner.UnitOwner(new FileParseFlowScope(TENANT_ID, SOURCE_APP_ID), REQUEST_ID, 800L, 800L, FileParseFlowOwner.Purpose.INITIAL_EXTRACT, null, null, FileParseStageCode.EXTRACT);
        var workspace = mock(FileParseStageWorkspaceView.class);
        var request = mock(FileParseRequestSnapshot.class);
        when(request.tenantId()).thenReturn(TENANT_ID); when(request.sourceAppId()).thenReturn(SOURCE_APP_ID); when(request.requestId()).thenReturn(REQUEST_ID);
        when(workspace.request()).thenReturn(request); when(workspace.artifacts()).thenReturn(selected); when(workspace.sourceEvidenceArtifacts()).thenReturn(evidence);
        var group = mock(FileParseGroup.class);
        when(group.groupId()).thenReturn(groupId); when(group.tenantId()).thenReturn(TENANT_ID); when(group.sourceAppId()).thenReturn(SOURCE_APP_ID);
        when(group.requestId()).thenReturn(REQUEST_ID); when(group.state()).thenReturn(io.saasforge.fileparsing.core.workspace.FileParseGroupState.CONFIRMED);
        when(workspace.groups()).thenReturn(List.of(group));
        var receipts = mock(FileParseStageReceiptRepository.class); var receipt = mock(FileParseStageReceiptSnapshot.class);
        when(receipt.receiptId()).thenReturn(selected.getFirst().stageReceiptId()); when(receipt.tenantId()).thenReturn(TENANT_ID);
        when(receipt.sourceAppId()).thenReturn(SOURCE_APP_ID); when(receipt.requestId()).thenReturn(REQUEST_ID);
        when(receipt.stageCode()).thenReturn(FileParseStageCode.PREPROCESS); when(receipt.status()).thenReturn(FileParseStageReceiptStatus.SUCCEEDED);
        when(receipt.stageAttempt()).thenReturn(1); when(receipt.outputArtifactRefs()).thenReturn(Map.of("createdArtifactIds", ids.stream().map(Object::toString).toList()));
        when(receipts.findByRequestId(TENANT_ID, SOURCE_APP_ID, REQUEST_ID)).thenReturn(List.of(receipt));
        var target = mock(FileParseProfileVersion.class); when(target.appId()).thenReturn(SOURCE_APP_ID); when(target.profileVersionId()).thenReturn(600L);
        var schemas = new FileParseFlowStageSchemas(); var flow = mock(FileParseFlowPlan.class); when(flow.inputSchema()).thenReturn(schemas.require(FileParseStageCode.EXTRACT).input());
        var context = new FileParseProcessorContext(TENANT_ID, SOURCE_APP_ID, REQUEST_ID, FileParseStageCode.EXTRACT, Map.of(), Map.of(), workspace, null, 7002L);
        var prepared = new FileParseProductionExtractionInputs(receipts, schemas, OBJECT_MAPPER).prepare(
                new FileParseProductionUnitFlowAdmission.Selection(context, owner, unit, unit, target, target, flow));
        FileParseDemoFlowExecutionTest.assertPreparedReference(prepared, texts);
        var debugOwner = new FileParseFlowOwner.DebugOwner(new FileParseFlowScope(TENANT_ID, SOURCE_APP_ID), 100L, 101L,
                FileParseFlowOwner.Side.CANDIDATE, "root", FileParseStageCode.EXTRACT, FileParseFlowOwner.Purpose.STAGE, null, "a".repeat(64), null);
        var root = mock(FileParseDebugTechnicalPlan.Root.class); when(root.rootCode()).thenReturn("root"); when(root.pageArtifactIds()).thenReturn(ids);
        var debugInput = FileParseDebugFlowPages.build(debugOwner, "a".repeat(64), root,
                selected.stream().map(value -> new DebugFlowToolSources.Source(value, null, value.pageIndex(), null, null)).toList(), id -> null);
        FileParseDemoFlowExecutionTest.assertPreparedReference(debugInput, texts);
    }

    @Test
    void singleMixedArchiveProducesDerivedGroupsWithStepwiseSourceLineage() {
        Map<String, byte[]> members = new LinkedHashMap<>();
        members.put("one.pdf", FileParsePdfInspectorTest.pdfBytes(1));
        members.put("two.png", pngBytes(40, 20));
        members.put("three.json", "{\"name\":\"native\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] zip = zipBytes(members);
        FakeArtifactPort port = new FakeArtifactPort(); port.seed("archive", "archive.zip", "application/zip", zip);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        var mixedProperties = properties(true);
        mixedProperties.getPreprocess().setAllowedArchiveMemberContentTypes(Set.of("application/pdf", "image/png", "application/json"));
        mixedProperties.getPreprocess().setMaxArchiveMemberBytes(1024 * 1024);
        mixedProperties.getPreprocess().setMaxArchiveTotalBytes(2 * 1024 * 1024);
        var result = processor(port, writer, mixedProperties).execute(context(writer,
                inputArtifact(9001L, 8001L, "archive", "application/zip", zip.length, sha256(zip)), Map.of("groupingMode", "PER_INPUT")));
        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(result.createdGroupIds()).hasSize(3);
        assertThat(result.safePayload()).containsEntry("preprocessedPageCount", 2).containsEntry("nativeTextArtifactCount", 1);
        assertThat(writer.artifacts).extracting(FileParseArtifact::artifactRole).containsExactly(
                FileParseArtifactRole.ARCHIVE_MEMBER, FileParseArtifactRole.ARCHIVE_MEMBER,
                FileParseArtifactRole.ARCHIVE_MEMBER, FileParseArtifactRole.PREPROCESS_PAGE,
                FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.NATIVE_TEXT);
        assertThat(writer.relations).hasSize(6);
        assertThat(writer.groupItems).extracting(FileParseGroupItem::artifactId).containsExactly(
                writer.artifacts.get(3).artifactId(), writer.artifacts.get(4).artifactId(), writer.artifacts.get(5).artifactId());
    }

    @Test
    void descriptorDeclaresGenericWorkspaceContract() {
        BuiltinDocumentPreprocessProcessor processor = processor(new FakeArtifactPort(), new FakeWorkspaceWriter(), properties(true));

        assertThat(processor.processorCode()).isEqualTo("builtin.document-preprocess");
        assertThat(processor.processorVersion()).isEqualTo("1");
        assertThat(processor.stageCode()).isEqualTo(FileParseStageCode.PREPROCESS);
        assertThat(processor.allowedTargets())
                .containsExactlyInAnyOrder(
                        FileParseExecutionTarget.IN_PROCESS,
                        FileParseExecutionTarget.MANAGED_FUNCTION,
                        FileParseExecutionTarget.SANDBOX
                );
        assertThat(processor.descriptor().inputArtifactRoles()).containsExactly(FileParseArtifactRole.INPUT);
        assertThat(processor.descriptor().outputArtifactRoles())
                .contains(FileParseArtifactRole.ARCHIVE_MEMBER, FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.NATIVE_TEXT);
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("localPdfRenderingEnabled")).isTrue();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("invocationMode")).isTrue();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("maximumPages")).isTrue();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("maximumBytes")).isTrue();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("timeoutSeconds")).isTrue();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("remoteOutputArtifactRoles")).isTrue();
        assertThat(processor.descriptor().safeParameterSchema().path("properties").has("preparseSummaryArrayFields")).isTrue();
        List<String> remoteOutputRoles = new ArrayList<>();
        processor.descriptor().safeParameterSchema()
                .path("properties")
                .path("remoteOutputArtifactRoles")
                .path("items")
                .path("enum")
                .forEach(node -> remoteOutputRoles.add(node.asText()));
        assertThat(remoteOutputRoles).containsExactlyInAnyOrder("ARCHIVE_MEMBER", "PREPROCESS_PAGE", "NATIVE_TEXT");
    }

    @Test
    void preprocessCreatesPageArtifactsAndRelationsWithoutBusinessRules() {
        byte[] pdf = FileParsePdfInspectorTest.pdfBytes(2);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-pdf", "statement.pdf", "application/pdf", pdf);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(true));

        FileParseProcessorResult result = processor.execute(context(writer, inputArtifact(
                9001L,
                8001L,
                "file-pdf",
                "application/pdf",
                pdf.length,
                sha256(pdf)
        )));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.artifacts)
                .extracting(FileParseArtifact::artifactRole)
                .containsExactly(FileParseArtifactRole.PREPROCESS_PAGE, FileParseArtifactRole.PREPROCESS_PAGE);
        assertThat(writer.relations)
                .extracting(FileParseArtifactRelation::relationType)
                .containsOnly(FileParseArtifactRelationType.PDF_RENDERED_PAGE);
        assertThat(result.createdArtifactIds()).hasSize(2);
        assertThat(result.safePayload())
                .containsEntry("preprocessedPageCount", 2)
                .containsEntry("preprocessedContentType", "image/png")
                .doesNotContainKey("inputBytes")
                .doesNotContainKey("fileUrl");
        @SuppressWarnings("unchecked")
        Map<String, Object> preparseSummary = (Map<String, Object>) result.safePayload().get("preparseSummary");
        assertThat(preparseSummary)
                .containsEntry("pageCount", 2)
                .containsEntry("preprocessedPageCount", 2);
    }

    @Test
    void rendersEachPdfPageInsideTheConfiguredWorkloadGuard() {
        byte[] pdf = FileParsePdfInspectorTest.pdfBytes(2);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-pdf", "statement.pdf", "application/pdf", pdf);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        AtomicInteger guardedRenders = new AtomicInteger();
        BuiltinDocumentPreprocessProcessor processor = new BuiltinDocumentPreprocessProcessor(
                artifactPort,
                new FileParseZipInspector(),
                new FileParsePdfInspector(),
                new FileParseImageNormalizer(),
                properties(true),
                pdfGuard(guardedRenders),
                io.saasforge.fileparsing.support.PreprocessTestSupport.create(artifactPort, writer, pdfGuard(guardedRenders))
        );

        FileParseProcessorResult result = processor.execute(context(writer, inputArtifact(
                9001L, 8001L, "file-pdf", "application/pdf", pdf.length, sha256(pdf)
        )));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(guardedRenders).hasValue(2);
    }

    @Test
    void waitingForPdfCapacityDoesNotConsumeThePageRenderTimeout() throws Exception {
        byte[] pdf = FileParsePdfInspectorTest.pdfBytes(1);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-pdf", "statement.pdf", "application/pdf", pdf);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        FileParsingProperties properties = properties(true);
        properties.getPreprocess().setLocalPdfRenderTimeout(Duration.ofSeconds(2));
        properties.getExecution().setMaxConcurrentPdfRenders(1);
        io.saasforge.fileparsing.adapter.concurrency.BoundedFileParseWorkloadGuard guard =
                new io.saasforge.fileparsing.adapter.concurrency.BoundedFileParseWorkloadGuard(
                        properties.getExecution()
                );
        BuiltinDocumentPreprocessProcessor processor = new BuiltinDocumentPreprocessProcessor(
                artifactPort,
                new FileParseZipInspector(),
                new FileParsePdfInspector(),
                new FileParseImageNormalizer(),
                properties,
                guard,
                io.saasforge.fileparsing.support.PreprocessTestSupport.create(artifactPort, writer, guard)
        );
        CountDownLatch permitHeld = new CountDownLatch(1);
        CountDownLatch releasePermit = new CountDownLatch(1);
        Thread holder = Thread.ofVirtual().start(() -> guard.withPdfRenderPermit(() -> {
            permitHeld.countDown();
            try {
                releasePermit.await();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new AssertionError(exception);
            }
            return null;
        }));
        assertThat(permitHeld.await(2, TimeUnit.SECONDS)).isTrue();
        AtomicReference<FileParseProcessorResult> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread processing = Thread.ofVirtual().start(() -> {
            try {
                result.set(processor.execute(context(writer, inputArtifact(
                        9001L,
                        8001L,
                        "file-pdf",
                        "application/pdf",
                        pdf.length,
                        sha256(pdf)
                ))));
            } catch (Throwable exception) {
                failure.set(exception);
            }
        });

        Thread.sleep(2_200);
        releasePermit.countDown();
        holder.join(2_000);
        processing.join(2_000);

        assertThat(holder.isAlive()).isFalse();
        assertThat(processing.isAlive()).isFalse();
        assertThat(failure.get()).isNull();
        assertThat(result.get()).isNotNull();
        assertThat(result.get().outcome())
                .as("issues=%s", writer.issues)
                .isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
    }

    @Test
    void preprocessCreatesPageArtifactForPermissionEncryptedPdfWithEmptyUserPassword() {
        byte[] pdf = FileParsePdfInspectorTest.encryptedPdfBytes("");
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-pdf", "statement.pdf", "application/pdf", pdf);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(true));

        FileParseProcessorResult result = processor.execute(context(writer, inputArtifact(
                9001L,
                8001L,
                "file-pdf",
                "application/pdf",
                pdf.length,
                sha256(pdf)
        )));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.artifacts)
                .extracting(FileParseArtifact::artifactRole)
                .containsExactly(FileParseArtifactRole.PREPROCESS_PAGE);
        assertThat(writer.issues).isEmpty();
        assertThat(result.safePayload())
                .containsEntry("preprocessedPageCount", 1)
                .containsEntry("preprocessedContentType", "image/png");
    }

    @Test
    void preprocessWritesBlockingIssueWhenPdfRequiresUserPassword() {
        byte[] pdf = FileParsePdfInspectorTest.encryptedPdfBytes("user");
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-pdf", "statement.pdf", "application/pdf", pdf);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(true));

        FileParseProcessorResult result = processor.execute(context(writer, inputArtifact(
                9001L,
                8001L,
                "file-pdf",
                "application/pdf",
                pdf.length,
                sha256(pdf)
        )));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.FAILED);
        assertThat(writer.artifacts).isEmpty();
        assertThat(writer.issues).singleElement().satisfies(issue -> {
            assertThat(issue.issueCode()).isEqualTo("FILE_PARSE_PDF_ENCRYPTED");
            assertThat(issue.severity()).isEqualTo(FileParseIssueSeverity.BLOCKING);
            assertThat(issue.artifactId()).isEqualTo(9001L);
        });
        assertThat(result.safePayload())
                .containsEntry("preprocessedPageCount", 0)
                .doesNotContainKey("preprocessedContentType");
    }

    @Test
    void preprocessAppliesProfilePdfPageLimitBelowGlobalProperties() {
        byte[] pdf = FileParsePdfInspectorTest.pdfBytes(2);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-pdf", "statement.pdf", "application/pdf", pdf);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(true));

        FileParseProcessorResult result = processor.execute(context(
                writer,
                inputArtifact(9001L, 8001L, "file-pdf", "application/pdf", pdf.length, sha256(pdf)),
                Map.of("maximumPages", 1)
        ));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.FAILED);
        assertThat(writer.artifacts).isEmpty();
        assertThat(result.safePayload())
                .containsEntry("preprocessedPageCount", 0)
                .doesNotContainKey("preprocessedContentType");
        assertThat(writer.issues).singleElement().satisfies(issue -> {
            assertThat(issue.issueCode()).isEqualTo("FILE_PARSE_PDF_PAGE_LIMIT_EXCEEDED");
            assertThat(issue.severity()).isEqualTo(FileParseIssueSeverity.BLOCKING);
            assertThat(issue.artifactId()).isEqualTo(9001L);
        });
    }

    @Test
    void preprocessNormalizesImageToPageArtifactAndRelation() throws Exception {
        byte[] jpeg = jpegBytes(1200, 800);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-img", "photo.jpg", "image/jpeg", jpeg);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));

        FileParseProcessorResult result = processor.execute(context(writer, inputArtifact(
                9001L,
                8001L,
                "file-img",
                "image/jpeg",
                jpeg.length,
                sha256(jpeg)
        )));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.artifacts).singleElement().satisfies(artifact -> {
            assertThat(artifact.artifactRole()).isEqualTo(FileParseArtifactRole.PREPROCESS_PAGE);
            assertThat(artifact.contentType()).isEqualTo("image/png");
            assertThat(artifact.width()).isEqualTo(1200);
            assertThat(artifact.height()).isEqualTo(800);
        });
        assertThat(writer.relations).singleElement().satisfies(relation ->
                assertThat(relation.relationType()).isEqualTo(FileParseArtifactRelationType.IMAGE_NORMALIZED_TO));
        assertThat(artifactPort.stored).singleElement().satisfies(stored ->
                assertThat(stored.contentType()).isEqualTo("image/png"));
    }

    @Test
    void preprocessCanCreatePerInputDraftGroupsAndConfirmationCheckpoint() {
        byte[] firstPng = pngBytes(20, 10);
        byte[] secondPng = pngBytes(30, 10);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-A", "first.png", "image/png", firstPng);
        artifactPort.seed("file-B", "second.png", "image/png", secondPng);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));
        FileParseArtifact firstInput = inputArtifact(
                9001L,
                8001L,
                "file-A",
                "image/png",
                firstPng.length,
                sha256(firstPng)
        );
        FileParseArtifact secondInput = inputArtifact(
                9002L,
                8002L,
                "file-B",
                "image/png",
                secondPng.length,
                sha256(secondPng)
        );

        FileParseProcessorResult result = processor.execute(context(
                writer,
                List.of(firstInput, secondInput),
                Map.of(
                        "groupingMode", "PER_INPUT",
                        "checkpointTypes", List.of("GROUP_CONFIRMATION"),
                        "checkpointRejectionStatus", "FAILED",
                        "checkpointDeadlineSeconds", 600
                )
        ));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.WAITING_CONFIRMATION);
        assertThat(result.createdGroupIds()).hasSize(2);
        assertThat(result.checkpointId()).contains(writer.checkpoints.getFirst().checkpointId());
        assertThat(result.safePayload().get("preparseSummary"))
                .isEqualTo(Map.of(
                        "inputItemCount", 2,
                        "pageCount", 2,
                        "preprocessedPageCount", 2,
                        "preprocessedArtifactCount", 2,
                        "groupCount", 2,
                        "primaryFilename", "input.bin",
                        "inputContentType", "image/png"
                ));
        assertThat(writer.groups)
                .extracting(FileParseGroup::groupCode)
                .containsExactly("input-1", "input-2");
        assertThat(writer.groups)
                .extracting(FileParseGroup::state)
                .containsOnly(FileParseGroupState.DRAFT);
        assertThat(writer.groupItems)
                .extracting(FileParseGroupItem::artifactId)
                .containsExactlyElementsOf(writer.artifacts.stream()
                        .map(FileParseArtifact::artifactId)
                        .toList());
        assertThat(writer.checkpoints).singleElement().satisfies(checkpoint -> {
            assertThat(checkpoint.checkpointType()).isEqualTo(FileParseCheckpointType.GROUP_CONFIRMATION);
            assertThat(checkpoint.safeSummary())
                    .containsEntry("checkpointType", "GROUP_CONFIRMATION")
                    .containsEntry("groupCount", 2)
                    .containsEntry("checkpointRejectionStatus", "FAILED");
            assertThat(checkpoint.safeSummary().get("preparseSummary"))
                    .isEqualTo(Map.of(
                            "inputItemCount", 2,
                            "pageCount", 2,
                            "preprocessedPageCount", 2,
                            "preprocessedArtifactCount", 2,
                            "groupCount", 2,
                            "primaryFilename", "input.bin",
                            "inputContentType", "image/png"
                    ));
            assertThat(checkpoint.checkpointPayload().path("preparseSummary").path("preprocessedPageCount").asInt())
                    .isEqualTo(2);
            assertThat(checkpoint.checkpointPayload().path("groups")).hasSize(2);
            assertThat(checkpoint.deadlineAt()).isEqualTo(NOW.plusSeconds(600));
        });
    }

    @Test
    void preprocessCanExtractAiSummaryBeforeOpeningConfirmationCheckpoint() throws Exception {
        byte[] png = pngBytes(20, 10);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-A", "statement.png", "image/png", png);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        FileParseMultimodalAiService aiService = mock(FileParseMultimodalAiService.class);
        JsonNode aiOutput = OBJECT_MAPPER.readTree("""
                {
                  "companyName": "香港威衡电子有限公司",
                  "bankName": "HSBC",
                  "periodCode": "2025-03",
                  "accountNo": "454-874447-838",
                  "pageGroups": [{"pages": [1, 2]}],
                  "counterpartyPreview": [
                    {
                      "counterpartyName": "ACME TRADING LIMITED",
                      "transactionCount": 2,
                      "sampleDirection": "INFLOW",
                      "sampleAmount": 1280.50,
                      "sampleDate": "2025-03-08",
                      "sourcePage": 3
                    }
                  ],
                  "internalDebugRows": [
                    { "rawText": "hidden" }
                  ],
                  "rawDocumentHints": {
                    "layout": "table"
                  }
                }
                """);
        when(aiService.execute(any(ExecuteFileParseMultimodalAiCommand.class)))
                .thenReturn(new FileParseMultimodalAiResult(
                        9101L,
                        "provider-preparse-1",
                        aiOutput,
                        false,
                        80,
                        12,
                        Map.of("promptTokens", 80, "completionTokens", 12),
                        OBJECT_MAPPER.readTree("{\"providerRequestId\":\"provider-preparse-1\"}")
                ));
        BuiltinDocumentPreprocessProcessor processor = new BuiltinDocumentPreprocessProcessor(
                artifactPort,
                new FileParseZipInspector(),
                new FileParsePdfInspector(),
                new FileParseImageNormalizer(),
                properties(false),
                aiService,
                BuiltinDocumentPreprocessProcessorTest::securityContext,
                OBJECT_MAPPER,
                io.saasforge.fileparsing.support.PreprocessTestSupport.create(artifactPort, writer)
        );
        JsonNode outputSchema = OBJECT_MAPPER.readTree("""
                {"type":"object","additionalProperties":true,"properties":{"pageGroups":{
                  "type":"array","x-file-parse-page-partition-field":"pages",
                  "items":{"type":"object","properties":{"pages":{"type":"array","items":{"type":"integer"}}}}
                }}}
                """);

        FileParseProcessorResult result = processor.execute(context(
                writer,
                inputArtifact(9001L, 8001L, "file-A", "image/png", png.length, sha256(png)),
                Map.of(
                        "groupingMode", "PER_INPUT",
                        "checkpointTypes", List.of("GROUP_CONFIRMATION"),
                        "checkpointRejectionStatus", "CANCELLED",
                        "preparseSummaryAiUseCaseCode", "file-parse.generic-multimodal-v1",
                        "preparseSummaryArrayFields", List.of("counterpartyPreview", "pageGroups"),
                        "preparseSummaryContextVariables", Map.of(
                                "schemaVersion", "app-b.bank-statement.preparse.v1"
                        ),
                        "preparseSummaryOutputSchema", outputSchema
                )
        ));

        @SuppressWarnings("unchecked")
        Map<String, Object> summary = (Map<String, Object>) result.safePayload().get("preparseSummary");
        assertThat(summary)
                .containsEntry("companyName", "香港威衡电子有限公司")
                .containsEntry("bankName", "HSBC")
                .containsEntry("periodCode", "2025-03")
                .containsEntry("accountNo", "454-874447-838")
                .containsEntry("preparseAiInvocationId", "9101");
        assertThat(summary)
                .doesNotContainKeys("internalDebugRows", "rawDocumentHints");
        assertThat(summary)
                .containsEntry("preparsePagePartitionStatus", "REQUIRES_REVIEW")
                .doesNotContainKey("pageGroups");
        assertThat((List<?>) summary.get("counterpartyPreview"))
                .singleElement()
                .satisfies(item -> {
                    Map<?, ?> itemMap = (Map<?, ?>) item;
                    assertThat(itemMap.get("counterpartyName")).isEqualTo("ACME TRADING LIMITED");
                    assertThat(itemMap.get("transactionCount")).isEqualTo(2);
                    assertThat(itemMap.get("sampleDirection")).isEqualTo("INFLOW");
                    assertThat(itemMap.get("sampleAmount")).isEqualTo(1280.50);
                    assertThat(itemMap.get("sampleDate")).isEqualTo("2025-03-08");
                    assertThat(itemMap.get("sourcePage")).isEqualTo(3);
                });
        assertThat(writer.checkpoints).singleElement().satisfies(checkpoint -> {
            @SuppressWarnings("unchecked")
            Map<String, Object> checkpointSummary =
                    (Map<String, Object>) checkpoint.safeSummary().get("preparseSummary");
            assertThat(checkpointSummary).containsEntry("companyName", "香港威衡电子有限公司");
            assertThat((List<?>) checkpointSummary.get("counterpartyPreview")).hasSize(1);
            assertThat(checkpoint.checkpointPayload().path("preparseSummary").path("companyName").asText())
                    .isEqualTo("香港威衡电子有限公司");
            assertThat(checkpoint.checkpointPayload()
                    .path("preparseSummary")
                    .path("counterpartyPreview")
                    .path(0)
                    .path("counterpartyName")
                    .asText())
                    .isEqualTo("ACME TRADING LIMITED");
        });
        ArgumentCaptor<ExecuteFileParseMultimodalAiCommand> commandCaptor =
                ArgumentCaptor.forClass(ExecuteFileParseMultimodalAiCommand.class);
        verify(aiService).execute(commandCaptor.capture());
        assertThat(commandCaptor.getValue().orderedArtifacts())
                .extracting(FileParseArtifact::artifactId)
                .containsExactly(writer.artifacts.getFirst().artifactId());
        JsonNode boundedPages = commandCaptor.getValue().outputSchema()
                .at("/properties/pageGroups/items/properties/pages");
        assertThat(commandCaptor.getValue().outputSchema().at("/properties/pageGroups")
                .has("x-file-parse-page-partition-field")).isFalse();
        assertThat(boundedPages.path("description").asText()).contains("1 through 1");
    }

    @Test
    void preprocessConfirmsPerInputGroupsWhenCheckpointIsNotRequired() {
        byte[] png = pngBytes(20, 10);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-A", "statement.png", "image/png", png);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));

        FileParseProcessorResult result = processor.execute(context(
                writer,
                inputArtifact(9001L, 8001L, "file-A", "image/png", png.length, sha256(png)),
                Map.of(
                        "groupingMode", "PER_INPUT",
                        "groupType", "bank-statement"
                )
        ));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(result.checkpointId()).isEmpty();
        assertThat(writer.checkpoints).isEmpty();
        assertThat(writer.groups).singleElement().satisfies(group -> {
            assertThat(group.groupCode()).isEqualTo("input-1");
            assertThat(group.groupType()).isEqualTo("bank-statement");
            assertThat(group.state()).isEqualTo(FileParseGroupState.CONFIRMED);
        });
        assertThat(result.createdGroupIds()).containsExactly(writer.groups.getFirst().groupId());
    }

    @Test
    void preprocessCreatesOneInitialGroupForAllInputsInTheRequest() {
        byte[] first = pngBytes(20, 10);
        byte[] second = pngBytes(30, 10);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-A", "first.png", "image/png", first);
        artifactPort.seed("file-B", "second.png", "image/png", second);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));

        FileParseProcessorResult result = processor.execute(context(
                writer,
                List.of(
                        inputArtifact(9001L, 8001L, "file-A", "image/png", first.length, sha256(first)),
                        inputArtifact(9002L, 8002L, "file-B", "image/png", second.length, sha256(second))
                ),
                Map.of("groupingMode", "PER_REQUEST", "groupType", "invoice")
        ));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.groups).singleElement().satisfies(group -> {
            assertThat(group.groupCode()).isEqualTo("request-1");
            assertThat(group.groupType()).isEqualTo("invoice");
            assertThat(group.safeSummary()).containsEntry("groupingMode", "PER_REQUEST");
            assertThat(group.safeSummary()).containsEntry("inputItemCount", 2);
            assertThat(group.safeSummary().get("inputItemIds")).isEqualTo(List.of("8001", "8002"));
        });
        assertThat(writer.groupItems).extracting(FileParseGroupItem::artifactId)
                .containsExactly(writer.artifacts.get(0).artifactId(), writer.artifacts.get(1).artifactId());
    }

    @Test
    void preprocessAppliesProfileImageLimitsBelowGlobalProperties() throws Exception {
        byte[] jpeg = jpegBytes(1200, 800);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-img", "photo.jpg", "image/jpeg", jpeg);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));

        FileParseProcessorResult result = processor.execute(context(
                writer,
                inputArtifact(9001L, 8001L, "file-img", "image/jpeg", jpeg.length, sha256(jpeg)),
                Map.of("maxImageWidth", 600, "maxImageHeight", 2000, "maxImagePixels", 1_000_000L)
        ));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.artifacts).singleElement().satisfies(artifact -> {
            assertThat(artifact.width()).isEqualTo(600);
            assertThat(artifact.height()).isEqualTo(400);
        });
    }

    @Test
    void preprocessCapsProfileImageLimitsByGlobalProperties() throws Exception {
        byte[] jpeg = jpegBytes(1200, 800);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-img", "photo.jpg", "image/jpeg", jpeg);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        FileParsingProperties properties = properties(false);
        properties.getPreprocess().setMaxImageWidth(700);
        properties.getPreprocess().setMaxImageHeight(2000);
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties);

        FileParseProcessorResult result = processor.execute(context(
                writer,
                inputArtifact(9001L, 8001L, "file-img", "image/jpeg", jpeg.length, sha256(jpeg)),
                Map.of("maxImageWidth", 900, "maxImageHeight", 2000, "maxImagePixels", 1_000_000L)
        ));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.artifacts).singleElement().satisfies(artifact -> {
            assertThat(artifact.width()).isEqualTo(700);
            assertThat(artifact.height()).isEqualTo(467);
        });
    }

    @Test
    void preprocessExpandsZipMembersAsInputItemsAndArchiveArtifacts() {
        byte[] png = pngBytes(20, 10);
        byte[] zip = zipBytes(Map.of("docs/page.png", png));
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-zip", "bundle.zip", "application/zip", zip);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));

        FileParseProcessorResult result = processor.execute(context(writer, inputArtifact(
                9001L,
                8001L,
                "file-zip",
                "application/zip",
                zip.length,
                sha256(zip)
        )));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.inputItems).singleElement().satisfies(item -> {
            assertThat(item.parentInputItemId()).isEqualTo(8001L);
            assertThat(item.sourceKind()).isEqualTo(FileParseInputSourceKind.ARCHIVE_MEMBER);
            assertThat(item.memberPathSafe()).isEqualTo("docs/page.png");
            assertThat(item.contentType()).isEqualTo("image/png");
            assertThat(item.itemOrder()).isEqualTo(1);
        });
        assertThat(writer.artifacts).filteredOn(artifact -> artifact.artifactRole() == FileParseArtifactRole.ARCHIVE_MEMBER)
                .singleElement().satisfies(artifact -> assertThat(artifact.artifactRole()).isEqualTo(FileParseArtifactRole.ARCHIVE_MEMBER));
        assertThat(writer.relations).filteredOn(relation -> relation.relationType() == FileParseArtifactRelationType.ARCHIVE_CONTAINS)
                .singleElement().satisfies(relation -> assertThat(relation.relationType()).isEqualTo(FileParseArtifactRelationType.ARCHIVE_CONTAINS));
    }

    @Test
    void preprocessIgnoresArchiveMetadataMembersWhenExpandingZip() {
        byte[] png = pngBytes(20, 10);
        Map<String, byte[]> members = new LinkedHashMap<>();
        members.put("__MACOSX/._page.png", "metadata".getBytes());
        members.put(".DS_Store", "metadata".getBytes());
        members.put("docs/page.png", png);
        byte[] zip = zipBytes(members);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-zip", "bundle.zip", "application/zip", zip);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));

        FileParseProcessorResult result = processor.execute(context(writer, inputArtifact(
                9001L,
                8001L,
                "file-zip",
                "application/zip",
                zip.length,
                sha256(zip)
        )));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.issues).isEmpty();
        assertThat(writer.inputItems).singleElement().satisfies(item -> {
            assertThat(item.memberPathSafe()).isEqualTo("docs/page.png");
            assertThat(item.contentType()).isEqualTo("image/png");
        });
        assertThat(writer.artifacts).filteredOn(artifact -> artifact.artifactRole() == FileParseArtifactRole.ARCHIVE_MEMBER)
                .singleElement().satisfies(artifact -> assertThat(artifact.artifactRole()).isEqualTo(FileParseArtifactRole.ARCHIVE_MEMBER));
    }

    @Test
    void preprocessSniffsOctetStreamZipBeforeExpandingArchiveMembers() {
        byte[] png = pngBytes(20, 10);
        byte[] zip = zipBytes(Map.of("docs/page.png", png));
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-zip", "bundle.zip", "application/octet-stream", zip);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));

        FileParseProcessorResult result = processor.execute(context(writer, inputArtifact(
                9001L,
                8001L,
                "file-zip",
                "application/octet-stream",
                zip.length,
                sha256(zip)
        )));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(artifactPort.readCommands).filteredOn(read -> read.artifactRole() == FileParseArtifactRole.INPUT && read.purpose().equals("file-parse-preprocess-v2")).singleElement().satisfies(command ->
                assertThat(command.allowedContentTypes())
                        .containsExactlyInAnyOrder("application/zip", "application/pdf", "image/jpeg",
                                "image/png", "image/webp", "application/octet-stream", "text/plain", "application/json", "text/csv"));
        assertThat(writer.inputItems).singleElement().satisfies(item -> {
            assertThat(item.parentInputItemId()).isEqualTo(8001L);
            assertThat(item.sourceKind()).isEqualTo(FileParseInputSourceKind.ARCHIVE_MEMBER);
            assertThat(item.contentType()).isEqualTo("image/png");
        });
        assertThat(writer.artifacts).filteredOn(artifact -> artifact.artifactRole() == FileParseArtifactRole.ARCHIVE_MEMBER)
                .singleElement().satisfies(artifact -> assertThat(artifact.artifactRole()).isEqualTo(FileParseArtifactRole.ARCHIVE_MEMBER));
    }

    @Test
    void preprocessAppendsZipMemberInputOrderAfterAllSubmittedBatchItems() {
        byte[] firstZip = zipBytes(Map.of("docs/first.png", pngBytes(20, 10)));
        byte[] secondZip = zipBytes(Map.of("docs/second.png", pngBytes(30, 10)));
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-zip-1", "first.zip", "application/zip", firstZip);
        artifactPort.seed("file-zip-2", "second.zip", "application/zip", secondZip);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));

        FileParseProcessorResult result = processor.execute(context(
                writer,
                List.of(
                        inputArtifact(9001L, 8001L, "file-zip-1", "application/zip", firstZip.length, sha256(firstZip)),
                        inputArtifact(9002L, 8002L, "file-zip-2", "application/zip", secondZip.length, sha256(secondZip))
                ),
                Map.of()
        ));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED);
        assertThat(writer.inputItems)
                .extracting(FileParseInputItem::itemOrder)
                .containsExactly(2, 3);
        assertThat(writer.inputItems)
                .extracting(FileParseInputItem::parentInputItemId)
                .containsExactly(8001L, 8002L);
    }

    @Test
    void preprocessWritesBlockingIssueWhenPdfRenderingRequiresRemoteExecution() {
        byte[] pdf = FileParsePdfInspectorTest.pdfBytes(1);
        FakeArtifactPort artifactPort = new FakeArtifactPort();
        artifactPort.seed("file-pdf", "statement.pdf", "application/pdf", pdf);
        FakeWorkspaceWriter writer = new FakeWorkspaceWriter();
        BuiltinDocumentPreprocessProcessor processor = processor(artifactPort, writer, properties(false));

        FileParseProcessorResult result = processor.execute(context(writer, inputArtifact(
                9001L,
                8001L,
                "file-pdf",
                "application/pdf",
                pdf.length,
                sha256(pdf)
        )));

        assertThat(result.outcome()).isEqualTo(io.saasforge.fileparsing.core.stage.FileParseStageOutcome.FAILED);
        assertThat(writer.issues).singleElement().satisfies(issue -> {
            assertThat(issue.issueCode()).isEqualTo("FILE_PARSE_PDF_RENDER_REQUIRES_REMOTE");
            assertThat(issue.severity()).isEqualTo(FileParseIssueSeverity.BLOCKING);
            assertThat(issue.artifactId()).isEqualTo(9001L);
        });
    }

    private static BuiltinDocumentPreprocessProcessor processor(
            FakeArtifactPort artifactPort,
            FakeWorkspaceWriter writer,
            FileParsingProperties properties
    ) {
        return new BuiltinDocumentPreprocessProcessor(
                artifactPort,
                new FileParseZipInspector(),
                new FileParsePdfInspector(),
                new FileParseImageNormalizer(),
                properties,
                io.saasforge.fileparsing.support.PreprocessTestSupport.create(artifactPort, writer)
        );
    }

    private static BuiltinDocumentPreprocessProcessor processor(FakeArtifactPort artifactPort,
            FakeWorkspaceWriter writer, FileParsingProperties properties,
            io.saasforge.fileparsing.port.FileParsePreprocessUnitRepository units) {
        return new BuiltinDocumentPreprocessProcessor(artifactPort, new FileParseZipInspector(),
                new FileParsePdfInspector(), new FileParseImageNormalizer(), properties,
                io.saasforge.fileparsing.support.PreprocessTestSupport.create(artifactPort, writer,
                        FileParseWorkloadGuard.unlimited(), units));
    }

    private static FileParsingProperties properties(boolean localPdfRenderingEnabled) {
        FileParsingProperties properties = new FileParsingProperties();
        properties.getPreprocess().setLocalPdfRenderingEnabled(localPdfRenderingEnabled);
        properties.getPreprocess().setLocalPdfRenderDpi(36);
        properties.getPreprocess().setMaxImageWidth(2000);
        properties.getPreprocess().setMaxImageHeight(2400);
        properties.getPreprocess().setMaxArchiveMembers(5);
        properties.getPreprocess().setMaxArchiveMemberBytes(1024);
        properties.getPreprocess().setMaxArchiveTotalBytes(2048);
        properties.getPreprocess().setMaxArchiveDepth(0);
        properties.getPreprocess().setAllowedArchiveMemberContentTypes(Set.of("image/png", "application/pdf"));
        return properties;
    }

    private static FileParseWorkloadGuard pdfGuard(AtomicInteger guardedRenders) {
        return new FileParseWorkloadGuard() {
            @Override
            public <T> T withAiPermit(Long tenantId, Supplier<T> operation) {
                return operation.get();
            }

            @Override
            public PdfRenderPermit acquirePdfRenderPermit() {
                guardedRenders.incrementAndGet();
                return () -> { };
            }
        };
    }

    private static FileParseProcessorContext context(FakeWorkspaceWriter writer, FileParseArtifact inputArtifact) {
        return context(writer, inputArtifact, Map.of());
    }

    private static FileParseProcessorContext context(
            FakeWorkspaceWriter writer,
            FileParseArtifact inputArtifact,
            Map<String, Object> safeParameters
    ) {
        return context(writer, List.of(inputArtifact), safeParameters);
    }

    private static FileParseProcessorContext context(
            FakeWorkspaceWriter writer,
            List<FileParseArtifact> inputArtifacts,
            Map<String, Object> safeParameters
    ) {
        FileParseArtifact primary = inputArtifacts.getFirst();
        List<FileParseInputItem> items = new ArrayList<>();
        for (int i = 0; i < inputArtifacts.size(); i++) {
            FileParseArtifact artifact = inputArtifacts.get(i);
            items.add(inputItem(
                    artifact.inputItemId(),
                    artifact.fileCode(),
                    artifact.contentType(),
                    artifact.sizeBytes(),
                    artifact.checksumSha256(),
                    i
            ));
        }
        return new FileParseProcessorContext(
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                FileParseStageCode.PREPROCESS,
                Map.of(
                        "asyncJobId", "401",
                        "stageOrder", 2,
                        "stageAttempt", 1,
                        "stageStartedAt", NOW.toString(),
                        "inputFileCode", primary.fileCode(),
                        "inputArtifactRole", primary.artifactRole().name(),
                        "inputFilename", "input.bin",
                        "inputContentType", primary.contentType(),
                        "inputSizeBytes", primary.sizeBytes(),
                        "inputChecksumSha256", primary.checksumSha256()
                ),
                safeParameters,
                new FileParseStageWorkspace(
                        requestSnapshot(primary),
                        items,
                        inputArtifacts,
                        List.of(),
                        List.of(),
                        List.of(),
                        List.of(),
                        Optional.empty()
                ),
                writer,
                7001L
        );
    }

    private static FileParseArtifact inputArtifact(
            Long artifactId,
            Long inputItemId,
            String fileCode,
            String contentType,
            long sizeBytes,
            String checksumSha256
    ) {
        return new FileParseArtifact(
                artifactId,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                inputItemId,
                null,
                FileParseArtifactRole.INPUT,
                fileCode,
                contentType,
                sizeBytes,
                checksumSha256,
                null,
                null,
                null,
                null,
                true,
                false,
                Map.of(),
                "SYS_USER",
                501L,
                null,
                NOW
        );
    }

    private static FileParseInputItem inputItem(
            Long inputItemId,
            String fileCode,
            String contentType,
            long sizeBytes,
            String checksumSha256
    ) {
        return inputItem(inputItemId, fileCode, contentType, sizeBytes, checksumSha256, 0);
    }

    private static FileParseInputItem inputItem(
            Long inputItemId,
            String fileCode,
            String contentType,
            long sizeBytes,
            String checksumSha256,
            int itemOrder
    ) {
        return new FileParseInputItem(
                inputItemId,
                TENANT_ID,
                SOURCE_APP_ID,
                REQUEST_ID,
                null,
                FileParseInputSourceKind.BOUND_FILE,
                fileCode,
                "client-1",
                "input.bin",
                contentType,
                sizeBytes,
                checksumSha256,
                null,
                itemOrder,
                FileParseInputItemState.PENDING,
                Map.of(),
                "SYS_USER",
                501L,
                NOW
        );
    }

    private static FileParseRequestSnapshot requestSnapshot(FileParseArtifact inputArtifact) {
        return new FileParseRequestSnapshot(
                REQUEST_ID,
                TENANT_ID,
                SOURCE_APP_ID,
                101L,
                201L,
                "generic-document",
                "generic-handler",
                inputArtifact.fileCode(),
                inputArtifact.checksumSha256(),
                "GENERIC_REF",
                "9001",
                401L,
                "idem-1",
                FileParseSubmissionMode.SINGLE_FILE,
                FileParseStageCode.PREPROCESS,
                1,
                1,
                0,
                0,
                0,
                0,
                FileParseRequestStatus.PROCESSING,
                "SYS_USER",
                501L,
                NOW,
                null,
                null,
                null,
                0
        );
    }

    private static SecurityContext securityContext(FileParseProcessorContext context) {
        return new SecurityContext(
                new TenantContext(context.tenantId(), "tenant-" + context.tenantId(), "TCSP", "Tenant", 0L),
                new AppContext(context.sourceAppId(), "platform", "Platform Console", 0L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "file parse preparse executor", "INTERNAL"),
                Set.of("OPS"),
                Set.of("ai:use-case:invoke-sensitive"),
                List.of(),
                "trace-file-parse-preparse-ai"
        );
    }

    private static byte[] jpegBytes(int width, int height) throws IOException {
        return imageBytes(width, height, "jpg");
    }

    private static byte[] pngBytes(int width, int height) {
        try {
            return imageBytes(width, height, "png");
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    private static byte[] imageBytes(int width, int height, String format) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);
        return output.toByteArray();
    }

    private static byte[] zipBytes(Map<String, byte[]> members) {
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (ZipOutputStream zip = new ZipOutputStream(output)) {
                for (Map.Entry<String, byte[]> member : members.entrySet()) {
                    zip.putNextEntry(new ZipEntry(member.getKey()));
                    zip.write(member.getValue());
                    zip.closeEntry();
                }
            }
            return output.toByteArray();
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(bytes);
            StringBuilder builder = new StringBuilder();
            for (byte value : hashed) {
                builder.append(String.format("%02x", value));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new AssertionError(exception);
        }
    }

    private static final class FakeArtifactPort implements FileParseArtifactPort {
        private final Map<String, FileParseArtifactContent> contents = new LinkedHashMap<>();
        private final List<StoredFileParseArtifact> stored = new ArrayList<>();
        private final List<ReadFileParseArtifactContentCommand> readCommands = new ArrayList<>();
        private long sequence = 100;

        void seed(String fileCode, String filename, String contentType, byte[] bytes) {
            contents.put(fileCode, new FileParseArtifactContent(
                    fileCode,
                    filename,
                    contentType,
                    bytes.length,
                    sha256(bytes),
                    bytes
            ));
        }

        @Override
        public ResolvedFileParseInputArtifact resolveInput(ResolveFileParseInputArtifactCommand command) {
            throw new AssertionError("not used");
        }

        @Override
        public FileParseArtifactContent readContent(ReadFileParseArtifactContentCommand command) {
            readCommands.add(command);
            FileParseArtifactContent content = contents.get(command.fileCode());
            if (content != null && !command.allowedContentTypes().contains(content.contentType())) {
                throw new IllegalArgumentException("file content type is not supported for internal processing: "
                        + content.contentType());
            }
            return content;
        }

        @Override
        public StoredFileParseArtifact storeArtifact(StoreFileParseArtifactCommand command) {
            byte[] bytes = command.bytes();
            StoredFileParseArtifact artifact = new StoredFileParseArtifact(
                    "generated-" + (++sequence),
                    "internal-generated-" + sequence + ".bin",
                    command.contentType(),
                    bytes.length,
                    sha256(bytes)
            );
            stored.add(artifact);
            seed(artifact.fileCode(), artifact.safeFilename(), command.contentType(), bytes);
            return artifact;
        }
    }

    private static final class FakeWorkspaceWriter implements FileParseWorkspaceWriter {
        private final List<FileParseInputItem> inputItems = new ArrayList<>();
        private final List<FileParseArtifact> artifacts = new ArrayList<>();
        private final List<FileParseArtifactRelation> relations = new ArrayList<>();
        private final List<FileParseIssue> issues = new ArrayList<>();
        private final List<FileParseGroup> groups = new ArrayList<>();
        private final List<FileParseGroupItem> groupItems = new ArrayList<>();
        private final List<FileParseCheckpoint> checkpoints = new ArrayList<>();
        private long sequence = 10_000L;

        @Override
        public FileParseInputItem addInputItem(FileParseInputItemWrite command) {
            FileParseInputItem item = new FileParseInputItem(
                    ++sequence,
                    command.tenantId(),
                    command.sourceAppId(),
                    command.requestId(),
                    command.parentInputItemId(),
                    command.sourceKind(),
                    command.fileCode(),
                    command.clientFileId(),
                    command.originalFilenameSafe(),
                    command.contentType(),
                    command.sizeBytes(),
                    command.checksumSha256(),
                    command.memberPathSafe(),
                    command.itemOrder(),
                    command.state(),
                    command.safeSummary(),
                    command.createdByType(),
                    command.createdById(),
                    NOW
            );
            inputItems.add(item);
            return item;
        }

        @Override
        public FileParseArtifact addArtifact(FileParseArtifactWrite command) {
            FileParseArtifact artifact = new FileParseArtifact(
                    ++sequence,
                    command.tenantId(),
                    command.sourceAppId(),
                    command.requestId(),
                    command.inputItemId(),
                    command.stageReceiptId(),
                    command.artifactRole(),
                    command.fileCode(),
                    command.contentType(),
                    command.sizeBytes(),
                    command.checksumSha256(),
                    command.pageIndex(),
                    command.pageLabel(),
                    command.width(),
                    command.height(),
                    command.groupable(),
                    command.restricted(),
                    command.safeSummary(),
                    command.producedByType(),
                    command.producedById(),
                    command.producedByRef(),
                    NOW
            );
            artifacts.add(artifact);
            return artifact;
        }

        @Override
        public FileParseArtifactRelation addArtifactRelation(FileParseArtifactRelationWrite command) {
            FileParseArtifactRelation relation = new FileParseArtifactRelation(
                    ++sequence,
                    command.tenantId(),
                    command.sourceAppId(),
                    command.requestId(),
                    command.parentArtifactId(),
                    command.childArtifactId(),
                    command.relationType(),
                    command.relationOrder(),
                    command.createdByType(),
                    command.createdById(),
                    command.createdByRef(),
                    NOW
            );
            relations.add(relation);
            return relation;
        }

        @Override
        public FileParseCandidateItem addCandidateItem(FileParseCandidateItemWrite command) {
            throw new AssertionError("not used");
        }

        @Override
        public FileParseIssue addIssue(FileParseIssueWrite command) {
            FileParseIssue issue = new FileParseIssue(
                    ++sequence,
                    command.tenantId(),
                    command.sourceAppId(),
                    command.requestId(),
                    command.stageReceiptId(),
                    command.groupId(),
                    command.candidateItemId(),
                    command.artifactId(),
                    command.issueCode(),
                    command.severity(),
                    command.severity() == FileParseIssueSeverity.BLOCKING,
                    command.retryable(),
                    command.safeMessage(),
                    command.privateDetailRef(),
                    command.actorType(),
                    command.actorId(),
                    command.actorRef(),
                    NOW
            );
            issues.add(issue);
            return issue;
        }

        @Override
        public FileParseGroup upsertGroup(FileParseGroupWrite command) {
            FileParseGroup group = new FileParseGroup(
                    ++sequence,
                    command.tenantId(),
                    command.sourceAppId(),
                    command.requestId(),
                    command.groupCode(),
                    command.groupType(),
                    command.groupOrder(),
                    command.state(),
                    command.confidence(),
                    command.safeSummary(),
                    0L,
                    command.actorType(),
                    command.actorId(),
                    command.actorRef(),
                    NOW,
                    command.actorType(),
                    command.actorId(),
                    command.actorRef(),
                    NOW
            );
            groups.add(group);
            return group;
        }

        @Override
        public void replaceGroupItems(FileParseGroupItemsWrite command) {
            for (FileParseGroupItemsWrite.Item item : command.items()) {
                groupItems.add(new FileParseGroupItem(
                        ++sequence,
                        command.tenantId(),
                        command.sourceAppId(),
                        command.requestId(),
                        command.groupId(),
                        item.artifactId(),
                        item.itemOrder(),
                        item.roleInGroup(),
                        command.actorType(),
                        command.actorId(),
                        command.actorRef(),
                        NOW
                ));
            }
        }

        @Override
        public FileParseCheckpoint openCheckpoint(FileParseCheckpointWrite command) {
            FileParseCheckpoint checkpoint = new FileParseCheckpoint(
                    ++sequence,
                    command.tenantId(),
                    command.sourceAppId(),
                    command.requestId(),
                    command.asyncJobId(),
                    command.stageCode(),
                    command.stageOrder(),
                    command.stageAttempt(),
                    command.checkpointType(),
                    io.saasforge.fileparsing.core.workspace.FileParseCheckpointState.OPEN,
                    command.checkpointPayload(),
                    command.safeSummary(),
                    0L,
                    command.deadlineAt(),
                    command.actorType(),
                    command.actorId(),
                    command.actorRef(),
                    NOW,
                    null,
                    null,
                    null,
                    null
            );
            checkpoints.add(checkpoint);
            return checkpoint;
        }
    }
}
