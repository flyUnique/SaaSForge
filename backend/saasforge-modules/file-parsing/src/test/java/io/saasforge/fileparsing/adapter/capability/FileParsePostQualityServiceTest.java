package io.saasforge.fileparsing.adapter.capability;

import io.saasforge.fileparsing.core.transform.FileParseProjectionTransformRegistry;
import io.saasforge.fileparsing.application.flow.FileParseUnitExecutionService;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.flow.FileParseRepairSource;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.profile.FileParseProfileDefinition;
import io.saasforge.fileparsing.core.profile.FileParseProfileVersion;
import io.saasforge.fileparsing.core.quality.FileParseQualityAssessment;
import io.saasforge.fileparsing.core.stage.FileParseExecutionTarget;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorDescriptor;
import io.saasforge.fileparsing.core.stage.FileParseProcessorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FileParseWorkspaceWriter;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseDocumentProfilePort;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import io.saasforge.fileparsing.port.FileParseStageProcessor;
import io.saasforge.fileparsing.port.StoredFileParseArtifact;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParsePostQualityServiceTest {
    @Test void ordinaryQualityAssessmentDoesNotReduceExistingRoutedUnitCapacity() {
        when(profile.stageConfig()).thenReturn(List.of());
        var roots = java.util.stream.IntStream.range(0, 513).mapToObj(index -> root("p" + index, "1.25")).toList();
        when(units.findByRequest(any())).thenReturn(roots);
        var result = service.prepare(context, input -> {
            assertThat(input.selected()).hasSize(513);
            return List.of(new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted()));
        });
        assertThat(result.payload()).containsAllEntriesOf(context.safeInputs());
        verify(execution, never()).execute(any(), any());
    }

    private final JsonMapper mapper = new JsonMapper();
    private final FileParseExecutionUnitRepository units = mock(FileParseExecutionUnitRepository.class);
    private final FileParseUnitExecutionService execution = mock(FileParseUnitExecutionService.class);
    private final FileParseProfileVersion profile = mock(FileParseProfileVersion.class);
    private final FileParseProcessorRegistry registry = mock(FileParseProcessorRegistry.class);
    private final FileParseArtifactPort artifacts = mock(FileParseArtifactPort.class);
    private final FileParseWorkspaceWriter writer = mock(FileParseWorkspaceWriter.class);
    private final List<FileParseUnitPlan> calls = new ArrayList<>();
    private FileParseProcessorContext context;
    private FileParsePostQualityService service;

    @BeforeEach void setup() {
        var scope = new FileParseExecutionScope(7L, 11L, 9L);
        when(profile.appId()).thenReturn(11L); when(profile.profileVersionId()).thenReturn(31L);
        when(profile.businessHandlerCode()).thenReturn("business");
        when(profile.contentHash()).thenReturn("a".repeat(64));
        when(profile.stageConfig()).thenReturn(List.of(
                stage(FileParseStageCode.ROUTE, "document.route", "1", Map.of()),
                stage(FileParseStageCode.EXTRACT, "document.routed-extract", "1", Map.of()),
                stage(FileParseStageCode.CLEAN, "builtin.clean", "1", Map.of("rules", Map.of("version", "1", "trim", true))),
                stage(FileParseStageCode.MAP, "builtin.map", "1", Map.of("rules", Map.of("version", "1", "fields", List.of(
                        Map.of("id", "amount", "source", "/value", "target", "/amount", "type", "decimal", "factor", "100", "repairOnInvalid", true))))),
                stage(FileParseStageCode.AGGREGATE, "builtin.aggregate", "1", Map.of("rules", Map.of("version", "1", "collectAt", "/items", "arrayPolicy", "APPEND"))),
                stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of("repair", Map.of("rounds", List.of(
                        Map.of("code", "ocr-recheck", "processorCode", "ocr", "processorVersion", "1", "parameters", Map.of())))))));
        when(units.findByRequest(scope)).thenReturn(List.of(root("p1", "I.25"), root("p2", "2.50")));
        var request = mock(FileParseRequestSnapshot.class);
        when(request.tenantId()).thenReturn(7L); when(request.sourceAppId()).thenReturn(11L); when(request.requestId()).thenReturn(9L);
        when(request.profileVersionId()).thenReturn(31L); when(request.versionNo()).thenReturn(2L);
        var workspace = mock(FileParseStageWorkspaceView.class); when(workspace.request()).thenReturn(request);
        var source = mock(FileParseArtifact.class);
        when(source.artifactId()).thenReturn(101L); when(source.tenantId()).thenReturn(7L); when(source.sourceAppId()).thenReturn(11L);
        when(source.requestId()).thenReturn(9L);
        when(workspace.artifacts()).thenReturn(List.of(source));
        var groupItem = mock(io.saasforge.fileparsing.core.workspace.FileParseGroupItem.class);
        when(groupItem.groupId()).thenReturn(21L); when(groupItem.artifactId()).thenReturn(101L);
        when(workspace.groupItems()).thenReturn(List.of(groupItem));
        when(writer.addArtifact(any())).thenAnswer(invocation -> {
            var result = mock(FileParseArtifact.class); when(result.artifactId()).thenReturn(801L); return result;
        });
        when(artifacts.storeArtifact(any())).thenReturn(new StoredFileParseArtifact("quality-evidence", "quality.json", "application/json", 10, "a".repeat(64)));
        context = new FileParseProcessorContext(7L, 11L, 9L, FileParseStageCode.BUSINESS_MATCH,
                Map.of("normalizedCandidateGroups", List.of(Map.of("groupId", "21", "candidate", Map.of("fake", true)))),
                Map.of(), workspace, writer, 41L);
        FileParseDocumentProfilePort profiles = (ignored, group, root) -> profile;
        var delegate = mock(FileParseStageProcessor.class);
        when(delegate.stageCode()).thenReturn(FileParseStageCode.EXTRACT);
        when(delegate.descriptor()).thenReturn(FileParseProcessorDescriptor.builder("ocr", "1", FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).build());
        when(registry.require("ocr", "1", FileParseExecutionTarget.IN_PROCESS)).thenReturn(delegate);
        when(execution.execute(any(), any())).thenAnswer(invocation -> {
            List<FileParseUnitPlan> plans = invocation.getArgument(1);
            calls.addAll(plans);
            return new io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Complete(plans.stream().map(plan -> succeeded(plan, "1.25", 802L)).toList());
        });
        service = new FileParsePostQualityService(units, execution, profiles, () -> registry, artifacts, mapper);
    }

    @Test void postQualityRepairUsesPreparedImageAndRecoveryReusesBothDurableResults() {
        var f = new io.saasforge.fileparsing.core.quality.QualityStrategyFixture(true);
        var sourceContext = f.context(11L, List.of(io.saasforge.fileparsing.core.quality.QualityStrategyFixture.strategy(
                "only", "ocr", Map.of("minimumFieldCount", 1))));
        var original = root("p1", "I.25");
        var durable = new MemoryUnits(List.of(original));
        var stages = new ArrayList<>(profile.stageConfig());
        stages.removeIf(value -> value.stageCode() == FileParseStageCode.BUSINESS_MATCH);
        var recipe = Map.of("code", "repair-image", "version", "1", "steps", List.of(Map.of("operation",
                mapper.convertValue(io.saasforge.fileparsing.adapter.preprocess.LocalImagePreprocessOperation.descriptor(), Map.class),
                "parameters", Map.of("maxWidth", 10, "maxHeight", 10))));
        stages.add(stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of("repair", Map.of("rounds", List.of(
                Map.of("code", "ocr-recheck", "processorCode", "ocr", "processorVersion", "1", "parameters", Map.of(), "inputRecipe", recipe))))));
        when(profile.stageConfig()).thenReturn(stages);
        var request = context.requireWorkspace().request();
        var workspace = new io.saasforge.fileparsing.application.pipeline.FileParseStageWorkspace(request, List.of(),
                sourceContext.requireWorkspace().artifacts(), sourceContext.requireWorkspace().groups(), sourceContext.requireWorkspace().groupItems(),
                List.of(), List.of(), Optional.empty());
        var actualContext = new FileParseProcessorContext(7L, 11L, 9L, FileParseStageCode.BUSINESS_MATCH, Map.of(), Map.of(), workspace, writer, 41L);
        var providerCalls = new java.util.concurrent.atomic.AtomicInteger();
        var actualExecution = new FileParseUnitExecutionService(durable, (plan, ignored) -> {
            providerCalls.incrementAndGet();
            assertThat(plan.artifactIds()).doesNotContain(101L);
            assertThat(f.planner.inputs(plan, actualContext)).singleElement().satisfies(image -> assertThat(image.width()).isEqualTo(10));
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(io.saasforge.fileparsing.core.stage.FileParseProcessorResult.success(Map.of("extractedCandidate", Map.of("value", "1.25"), "qualityScore", 100)));
        }, mapper, java.time.Clock.systemUTC());
        var actual = new FileParsePostQualityService(() -> durable, () -> actualExecution, (scope, group, root) -> profile,
                () -> registry, () -> artifacts, mapper, FileParseProjectionTransformRegistry.builtins(mapper), f.planner);
        var result = actual.prepare(actualContext, input -> List.of(new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted())));
        assertThat(mapper.valueToTree(result.payload()).at("/normalizedCandidateGroups/0/candidate/items/0/amount").decimalValue()).isEqualByComparingTo("125");
        actual.prepare(actualContext, input -> List.of(new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted())));
        assertThat(providerCalls).hasValue(1); assertThat(f.imageCalls).hasValue(1);
        assertThat(durable.findByRequest(original.scope()).getFirst()).isEqualTo(original);
    }

    @Test void runtimePayloadWrappersPreserveTrustedSetsAndFreezeNestedCandidateMaps() {
        Set<String> allowed = Set.of("application/pdf", "image/png");
        Map<String, Object> nested = new LinkedHashMap<>(Map.of("value", "original"));
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("allowedContentTypes", allowed);
        payload.put("candidate", nested);
        var assessment = org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> new FileParsePostQualityService.AssessmentInput(payload, Map.of(), List.of()));
        var prepared = org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> new FileParsePostQualityService.Prepared(payload, List.of()));
        nested.put("value", "changed");
        payload.put("newField", true);
        for (var copy : List.of(assessment.payload(), prepared.payload())) {
            assertThat(copy.get("allowedContentTypes")).isSameAs(allowed);
            assertThat(copy).doesNotContainKey("newField");
            assertThat(((Map<?, ?>) copy.get("candidate")).get("value")).isEqualTo("original");
            assertThatThrownBy(() -> copy.put("changed", true)).isInstanceOf(UnsupportedOperationException.class);
            @SuppressWarnings("unchecked") var candidate = (Map<String, Object>) copy.get("candidate");
            assertThatThrownBy(() -> candidate.put("value", "forged")).isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Test void typedMappingFindingRepairsOnlyItsRootThenReplaysPureStagesWithoutDoubleConversion() {
        var assessments = new AtomicInteger();
        var result = service.prepare(context, input -> {
            assessments.incrementAndGet();
            return List.of(new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted()));
        });
        assertThat(calls).singleElement().satisfies(plan -> {
            assertThat(plan.kind()).isEqualTo(FileParseUnitKind.REPAIR);
            assertThat(plan.parentUnitCode()).isEqualTo("p1");
            assertThat(plan.repairSource().parentResultDigest()).isEqualTo(root("p1", "I.25").resultDigest());
        });
        var output = mapper.valueToTree(result.payload());
        assertThat(output.at("/normalizedCandidateGroups/0/candidate/items/0/amount").decimalValue()).isEqualByComparingTo("125");
        assertThat(output.at("/normalizedCandidateGroups/0/candidate/items/1/amount").decimalValue()).isEqualByComparingTo("250");
        assertThat(output.path("_fileParsePendingQuality").isEmpty()).isTrue();
        assertThat(output.at("/_fileParseQualityProof/decision").asText()).isEqualTo("ACCEPT");
        assertThat(output.path("_fileParseQualityHistory")).allSatisfy(entry -> {
            assertThat(entry.path("evidenceArtifactId").asText()).isEqualTo("801");
            assertThat(entry.path("decisionDigest").asText()).hasSize(64);
            assertThat(entry.has("pending")).isFalse();
            assertThat(entry.has("selected")).isFalse();
        });
        assertThat(assessments).hasValue(2);
        assertThat(root("p1", "I.25").result().at("/extractedCandidate/value").asText()).isEqualTo("I.25");
    }

    @Test void explicitRejectionAndForeignRootCannotInvokeRepair() {
        for (var assessment : List.of(new FileParseQualityAssessment(FileParseQualityAssessment.Decision.REJECT, List.of()),
                new FileParseQualityAssessment(FileParseQualityAssessment.Decision.REPAIR_REQUIRED,
                        List.of(new FileParseQualityAssessment.Repair("another-group", "INCONSISTENT"))))) {
            var failure = assertThatThrownBy(() -> service.prepare(context, input -> List.of(new FileParsePostQualityService.GroupDecision(21L, assessment))));
            if (assessment.decision() == FileParseQualityAssessment.Decision.REJECT) {
                failure.isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_POST_QUALITY_REJECTED");
            } else failure.isInstanceOf(IllegalArgumentException.class).hasMessageContaining("another group's root");
        }
        verify(execution, never()).execute(any(), any());
    }

    @Test void exhaustedRepairCannotPublishAProofOrAFalseSuccess() {
        doAnswer(invocation -> {
            List<FileParseUnitPlan> plans = invocation.getArgument(1);
            return new io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Complete(plans.stream().map(plan -> succeeded(plan, "still-invalid", 802L)).toList());
        }).when(execution).execute(any(), any());
        assertThatThrownBy(() -> service.prepare(context, input -> List.of(
                new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted()))))
                .isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_POST_QUALITY_EXHAUSTED");
    }

    @Test void aFrozenFlowRepairPropagatesPendingBeforeAnyNewQualityAssessment() {
        var stages = new ArrayList<>(profile.stageConfig());
        stages.removeIf(value -> value.stageCode() == FileParseStageCode.BUSINESS_MATCH);
        stages.add(stage(FileParseStageCode.BUSINESS_MATCH,"business-handler.match","2",Map.of("repair",Map.of("rounds",List.of(
                Map.of("code","flow-round","processorCode","flow.extract","processorVersion","1","parameters",Map.of()))))));
        when(profile.stageConfig()).thenReturn(stages);
        var delegate = mock(FileParseStageProcessor.class);
        when(delegate.stageCode()).thenReturn(FileParseStageCode.EXTRACT);
        when(delegate.descriptor()).thenReturn(FileParseProcessorDescriptor.builder("flow.extract","1",FileParseStageCode.EXTRACT)
                .supportedTargets(Set.of(FileParseExecutionTarget.IN_PROCESS)).build());
        when(registry.require("flow.extract","1",FileParseExecutionTarget.IN_PROCESS)).thenReturn(delegate);
        var root = root("p1","I.25");
        var round = new io.saasforge.fileparsing.core.quality.PostQualityConfiguration.Round("flow-round","flow.extract","1",Map.of());
        var plan = io.saasforge.fileparsing.application.preprocess.FileParseExpectedChildPlanner.originalRepair(root,round,mapper);
        var ref = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,11L),9001L);
        var next = Instant.parse("2026-10-30T00:00:02Z");
        var proof = new io.saasforge.fileparsing.core.flow.FileParseUnitFlowSupervision(ref,2,1,1,4001L,1,next.plusSeconds(600),"a".repeat(64),"b".repeat(64));
        var waiting = new FileParseUnitSnapshot(2001L,root.scope(),plan,FileParseUnitSnapshot.State.WAITING_NODES,2,1,null,null,null,List.of(),null,false,1,null,next,proof);
        when(units.findAttempts(root.scope(),root.plan().unitCode())).thenReturn(List.of(waiting));
        org.mockito.Mockito.doReturn(new io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Pending(List.of(),List.of(waiting),next)).when(execution).execute(any(),any());
        var assessed = new AtomicInteger();
        assertThatThrownBy(() -> service.prepare(context,input -> {
            assessed.incrementAndGet(); return List.of();
        })).isInstanceOfSatisfying(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending.class,
                pending -> assertThat(pending.flows()).containsExactly(ref));
        assertThat(assessed).hasValue(0);
    }

    @Test void transportExceptionPropagatesInsteadOfSelectingAnotherRound() {
        var failure = new FileParseStageExecutionException("OCR_TIMEOUT", true);
        doThrow(failure).when(execution).execute(any(), any());
        assertThatThrownBy(() -> service.prepare(context, input -> List.of(
                new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted())))).isSameAs(failure);
    }

    @Test void assessmentStillRunsForCurrentUnitlessInputsAndRepairWithoutRootsIsExplicitlyRejected() {
        when(units.findByRequest(any())).thenReturn(List.of());
        var assessments = new AtomicInteger();
        assertThatThrownBy(() -> service.prepare(context, input -> {
            assessments.incrementAndGet();
            return List.of(new FileParsePostQualityService.GroupDecision(null, new FileParseQualityAssessment(
                    FileParseQualityAssessment.Decision.REPAIR_REQUIRED,
                    List.of(new FileParseQualityAssessment.Repair("p1", "INCONSISTENT")))));
        })).isInstanceOf(RuntimeException.class);
        assertThat(assessments).hasValue(1);
        verify(execution, never()).execute(any(), any());
    }

    @Test void frozenRoundsRecoverBeforeChangedAssessmentAndReuseSucceededProviderCalls() {
        twoRounds();
        var durable = new MemoryUnits(List.of(root("p1", "1.25"), root("p2", "2.50")));
        List<String> providerCalls = new ArrayList<>();
        var failed = new java.util.concurrent.atomic.AtomicBoolean();
        var actualExecution = new FileParseUnitExecutionService(durable, (plan, ignored) -> {
            String round = plan.parameters().get("round").toString();
            providerCalls.add(round + ":" + plan.parentUnitCode());
            if (round.equals("1") && !failed.getAndSet(true)) throw new FileParseStageExecutionException("OCR_TIMEOUT", true);
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(io.saasforge.fileparsing.core.stage.FileParseProcessorResult.success(
                    Map.of("extractedCandidate", Map.of("value", plan.parentUnitCode().equals("p1") ? "1.25" : "2.50")))
                    .withCreatedArtifactIds(List.of(plan.parentUnitCode().equals("p1") ? 802L : 803L)));
        }, mapper, Clock.fixed(Instant.parse("2026-10-26T10:00:00Z"), ZoneOffset.UTC));
        FileParseDocumentProfilePort profiles = (ignored, group, root) -> profile;
        var actualService = new FileParsePostQualityService(durable, actualExecution, profiles, () -> registry, artifacts, mapper);
        var firstAssessments = new AtomicInteger();
        assertThatThrownBy(() -> actualService.prepare(context, input -> List.of(decision(
                firstAssessments.getAndIncrement() == 0 ? "p1" : "p2", "ORIGINAL_REASON"))))
                .isInstanceOf(FileParseStageExecutionException.class).hasMessage("OCR_TIMEOUT");
        assertThat(providerCalls).containsExactly("0:p1", "1:p2");
        assertThat(durable.findAttempts(new FileParseExecutionScope(7L, 11L, 9L), "p2")).singleElement()
                .satisfies(child -> { assertThat(child.state()).isEqualTo(FileParseUnitSnapshot.State.FAILED); assertThat(child.attempt()).isEqualTo(1); });
        var retryAssessments = new AtomicInteger();
        var prepared = org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> actualService.prepare(context, input -> {
            retryAssessments.incrementAndGet();
            return List.of(input.selected().get("p1").plan().kind() == FileParseUnitKind.ROOT
                    ? decision("p2", "CHANGED_REASON") : new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted()));
        }));
        assertThat(providerCalls).containsExactly("0:p1", "1:p2", "1:p2");
        assertThat(retryAssessments).hasValue(1);
        assertThat(mapper.valueToTree(prepared.payload()).at("/_fileParseQualityProof/decision").asText()).isEqualTo("ACCEPT");
        var repaired = durable.findAttempts(new FileParseExecutionScope(7L, 11L, 9L), "p2");
        assertThat(repaired).singleElement().satisfies(child -> {
            assertThat(child.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED);
            assertThat(child.attempt()).isEqualTo(2);
            assertThat(child.plan().parameters()).containsEntry("round", "1");
        });
        actualService.prepare(context, input -> {
            assertThat(input.selected().values()).allSatisfy(child -> assertThat(child.plan().kind()).isEqualTo(FileParseUnitKind.REPAIR));
            return List.of(new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted()));
        });
        assertThat(providerCalls).containsExactly("0:p1", "1:p2", "1:p2");
        var captor = org.mockito.ArgumentCaptor.forClass(io.saasforge.fileparsing.port.StoreFileParseArtifactCommand.class);
        verify(artifacts, org.mockito.Mockito.atLeastOnce()).storeArtifact(captor.capture());
        assertThat(captor.getAllValues()).anySatisfy(command -> assertThat(mapper.readTree(command.bytes())
                .at("/quality/decisions/0/assessment/repairs/0/reasonCode").asText()).isEqualTo("ORIGINAL_REASON"));
    }

    @Test void gapsAndIncompleteEarlierRoundsRejectWithoutReassessment() {
        twoRounds();
        var first = repair(root("p1", "I.25"), 0);
        var second = repair(root("p2", "2.50"), 1);
        var incomplete = new FileParseUnitSnapshot(102L, new FileParseExecutionScope(7L, 11L, 9L), first,
                FileParseUnitSnapshot.State.FAILED, 2, 1, null, null, null, List.of(), "OCR_TIMEOUT", true, 1, null);
        for (var attempts : List.of(List.of(succeeded(second, "2.50", 803L)), List.of(incomplete, succeeded(second, "2.50", 803L)))) {
            when(units.findAttempts(any(), any())).thenAnswer(invocation -> attempts.stream()
                    .filter(child -> child.plan().parentUnitCode().equals(invocation.getArgument(1))).toList());
            var assessments = new AtomicInteger();
            assertThatThrownBy(() -> service.prepare(context, input -> {
                assessments.incrementAndGet(); return List.of(new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted()));
            })).isInstanceOf(IllegalArgumentException.class);
            assertThat(assessments).hasValue(0);
        }
    }

    @Test void persistedRepairMustMatchExactFrozenRoundSourceAndResult() {
        twoRounds();
        var expected = repair(root("p1", "I.25"), 0);
        var changedDelegate = new FileParseUnitPlan(expected.unitCode(), expected.groupId(), expected.artifactIds(), expected.profileVersionId(),
                expected.businessHandlerCode(), "another", "1", expected.parameters(), expected.inputDigest(), expected.parentUnitCode(),
                expected.kind(), expected.repairSource());
        var good = succeeded(expected, "1.25", 802L);
        var badDigest = new FileParseUnitSnapshot(good.unitId(), good.scope(), good.plan(), good.state(), good.generation(), good.attempt(), null,
                mapper.createObjectNode(), good.resultDigest(), good.createdArtifactIds(), null, false, 1, null);
        var changedSource = new FileParseUnitPlan(expected.unitCode(), expected.groupId(), expected.artifactIds(), expected.profileVersionId(),
                expected.businessHandlerCode(), expected.processorCode(), expected.processorVersion(), expected.parameters(), expected.inputDigest(),
                expected.parentUnitCode(), expected.kind(), new FileParseRepairSource(1, 2, expected.repairSource().parentResultDigest()));
        var wrongScope = new FileParseUnitSnapshot(good.unitId(), new FileParseExecutionScope(7L, 12L, 9L), good.plan(), good.state(),
                good.generation(), good.attempt(), null, good.result(), good.resultDigest(), good.createdArtifactIds(), null, false, 1, null);
        var wrongParentAttempt = new FileParseUnitSnapshot(good.unitId(), good.scope(), good.plan(), good.state(), good.generation(),
                good.attempt(), null, good.result(), good.resultDigest(), good.createdArtifactIds(), null, false, 2, null);
        for (var child : List.of(succeeded(changedDelegate, "1.25", 802L), badDigest, succeeded(changedSource, "1.25", 802L), wrongScope, wrongParentAttempt)) {
            when(units.findAttempts(any(), any())).thenAnswer(invocation -> "p1".equals(invocation.getArgument(1)) ? List.of(child) : List.of());
            var assessments = new AtomicInteger();
            assertThatThrownBy(() -> service.prepare(context, input -> {
                assessments.incrementAndGet(); return List.of(new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted()));
            })).isInstanceOf(IllegalArgumentException.class);
            assertThat(assessments).hasValue(0);
        }
    }

    @Test void successfulFrozenRoundConsumesItsPolicyBeforeAnyNewAssessmentSelection() {
        twoRounds();
        var original = root("p1", "I.25");
        var prior = succeeded(repair(original, 0), "1.25", 802L);
        when(units.findAttempts(any(), any())).thenAnswer(invocation -> "p1".equals(invocation.getArgument(1)) ? List.of(prior) : List.of());
        service.prepare(context, input -> List.of(input.selected().get("p2").plan().kind() == FileParseUnitKind.ROOT
                ? decision("p2", "NEW_FINDING") : new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted())));
        assertThat(calls).singleElement().satisfies(plan -> {
            assertThat(plan.parentUnitCode()).isEqualTo("p2");
            assertThat(plan.parameters()).containsEntry("round", "1");
        });
    }

    @Test void cancelledAndPermanentFrozenFailuresCannotReassessOrCallAProvider() {
        twoRounds();
        for (var state : List.of(FileParseUnitSnapshot.State.CANCELLED, FileParseUnitSnapshot.State.FAILED)) {
            var durable = new MemoryUnits(List.of(root("p1", "I.25"), root("p2", "2.50")));
            var plan = repair(root("p1", "I.25"), 0);
            durable.values.put(plan.unitCode(), new FileParseUnitSnapshot(102L, new FileParseExecutionScope(7L, 11L, 9L), plan,
                    state, 2, 1, null, null, null, List.of(), "PERMANENT", false, 1, null));
            var providerCalls = new AtomicInteger();
            var actualExecution = new FileParseUnitExecutionService(durable, (ignoredPlan, ignoredContext) -> {
                providerCalls.incrementAndGet(); return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(io.saasforge.fileparsing.core.stage.FileParseProcessorResult.success(Map.of()));
            }, mapper, Clock.fixed(Instant.parse("2026-10-26T10:00:00Z"), ZoneOffset.UTC));
            FileParseDocumentProfilePort profiles = (ignored, group, root) -> profile;
            var actualService = new FileParsePostQualityService(durable, actualExecution, profiles, () -> registry, artifacts, mapper);
            var assessments = new AtomicInteger();
            assertThatThrownBy(() -> actualService.prepare(context, input -> {
                assessments.incrementAndGet(); return List.of(new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted()));
            })).isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_UNIT_NOT_RETRYABLE");
            assertThat(assessments).hasValue(0);
            assertThat(providerCalls).hasValue(0);
        }
    }

    @Test void originalStrategyAttemptsAreNeverRestoredAsPostQualityRepairs() {
        var plan = new FileParseUnitPlan("strategy-p1", 21L, List.of(101L), 31L, "business", "ocr", "1", Map.of(), "input-digest", "p1",
                FileParseUnitKind.STRATEGY, null);
        var result = mapper.valueToTree(Map.of("extractedCandidate", Map.of("value", "1.25")));
        var strategy = new FileParseUnitSnapshot(102L, new FileParseExecutionScope(7L, 11L, 9L), plan, FileParseUnitSnapshot.State.SUCCEEDED,
                1, 1, null, result, CanonicalJson.sha256Hex(result), List.of(802L), null, false, 1, null);
        when(units.findAttempts(any(), any())).thenAnswer(invocation -> "p1".equals(invocation.getArgument(1)) ? List.of(strategy) : List.of());
        service.prepare(context, input -> List.of(new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted())));
        assertThat(calls).singleElement().satisfies(child -> assertThat(child.kind()).isEqualTo(FileParseUnitKind.REPAIR));
    }

    @Test void canonicalJsonbNumericParametersRetainTheSameFrozenPlanIdentity() {
        twoRounds();
        var stages = new ArrayList<>(profile.stageConfig());
        stages.removeIf(value -> value.stageCode() == FileParseStageCode.BUSINESS_MATCH);
        stages.add(stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of("repair", Map.of("rounds", List.of(
                Map.of("code", "round-0", "processorCode", "ocr", "processorVersion", "1", "parameters",
                        Map.of("threshold", new java.math.BigDecimal("1.00"))))))));
        when(profile.stageConfig()).thenReturn(stages);
        var expected = repair(root("p1", "I.25"), 0);
        var persisted = new FileParseUnitPlan(expected.unitCode(), expected.groupId(), expected.artifactIds(), expected.profileVersionId(),
                expected.businessHandlerCode(), expected.processorCode(), expected.processorVersion(), Map.of("threshold", 1),
                expected.inputDigest(), expected.parentUnitCode(), expected.kind(), expected.repairSource());
        var prior = succeeded(persisted, "1.25", 802L);
        when(units.findAttempts(any(), any())).thenAnswer(invocation -> "p1".equals(invocation.getArgument(1)) ? List.of(prior) : List.of());
        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> service.prepare(context, input -> List.of(
                new FileParsePostQualityService.GroupDecision(21L, FileParseQualityAssessment.accepted()))));
        verify(execution, never()).execute(any(), any());
    }

    private FileParsePostQualityService.GroupDecision decision(String root, String reason) {
        return new FileParsePostQualityService.GroupDecision(21L, new FileParseQualityAssessment(FileParseQualityAssessment.Decision.REPAIR_REQUIRED,
                List.of(new FileParseQualityAssessment.Repair(root, reason))));
    }

    private void twoRounds() {
        var stages = new ArrayList<>(profile.stageConfig());
        stages.removeIf(value -> value.stageCode() == FileParseStageCode.BUSINESS_MATCH);
        stages.add(stage(FileParseStageCode.BUSINESS_MATCH, "business-handler.match", "2", Map.of("repair", Map.of("rounds", List.of(
                Map.of("code", "round-0", "processorCode", "ocr", "processorVersion", "1", "parameters", Map.of("round", "0")),
                Map.of("code", "round-1", "processorCode", "ocr", "processorVersion", "1", "parameters", Map.of("round", "1")))))));
        when(profile.stageConfig()).thenReturn(stages);
    }

    private FileParseUnitPlan repair(FileParseUnitSnapshot root, int round) {
        String code = "repair-" + CanonicalJson.sha256Hex(mapper.valueToTree(List.of(root.plan().unitCode(), "round-" + round,
                root.generation(), root.attempt(), root.resultDigest())));
        return new FileParseUnitPlan(code, root.plan().groupId(), root.plan().artifactIds(), root.plan().profileVersionId(), root.plan().businessHandlerCode(),
                "ocr", "1", Map.of("round", Integer.toString(round)), root.plan().inputDigest(), root.plan().unitCode(), FileParseUnitKind.REPAIR,
                new FileParseRepairSource(root.generation(), root.attempt(), root.resultDigest()));
    }

    /** Real UnitExecutionService uses this deterministic in-memory port; provider calls and retries are not mocked. */
    private static final class MemoryUnits implements FileParseExecutionUnitRepository {
        private final Map<String, FileParseUnitSnapshot> values = new LinkedHashMap<>();
        private long sequence = 1000;
        MemoryUnits(List<FileParseUnitSnapshot> roots) { roots.forEach(root -> values.put(root.plan().unitCode(), root)); }
        @Override public synchronized List<FileParseUnitSnapshot> freezeBatch(FileParseExecutionScope scope,
                List<FileParseUnitPlan> plans, long generation, Instant now) {
            if (plans == null || plans.isEmpty() || plans.size() > MAXIMUM_FREEZE_BATCH_SIZE
                    || plans.stream().anyMatch(java.util.Objects::isNull)
                    || plans.stream().map(FileParseUnitPlan::unitCode).distinct().count() != plans.size()) {
                throw new IllegalArgumentException("invalid unit batch");
            }
            var before = new LinkedHashMap<>(values);
            try {
                return List.copyOf(plans).stream().map(plan -> freeze(scope, plan, generation, now)).toList();
            } catch (RuntimeException failure) {
                values.clear();
                values.putAll(before);
                throw failure;
            }
        }
        @Override public FileParseUnitSnapshot freeze(FileParseExecutionScope scope, FileParseUnitPlan plan, long generation, Instant now) {
            var existing = values.get(plan.unitCode());
            if (existing != null) {
                if (!existing.plan().equals(plan) || !scope.equals(existing.scope())) throw new IllegalArgumentException("changed frozen plan");
                return existing;
            }
            var pending = new FileParseUnitSnapshot(++sequence, scope, plan, FileParseUnitSnapshot.State.PENDING, generation,
                    0, null, null, null, List.of(), null, false, null, null);
            values.put(plan.unitCode(), pending);
            return pending;
        }
        @Override public java.util.Optional<FileParseUnitSnapshot> findById(FileParseExecutionScope scope,Long unitId) {
            return values.values().stream().filter(unit->unit.scope().equals(scope) && unit.unitId().equals(unitId)).findFirst();
        }
        @Override public List<FileParseUnitSnapshot> findByRequest(FileParseExecutionScope scope) {
            return values.values().stream().filter(value -> value.scope().equals(scope) && value.plan().kind() == FileParseUnitKind.ROOT).toList();
        }
        @Override public List<FileParseUnitSnapshot> findAttempts(FileParseExecutionScope scope, String parent) {
            return values.values().stream().filter(value -> value.scope().equals(scope) && parent.equals(value.plan().parentUnitCode())).toList();
        }
        @Override public Optional<FileParseUnitSnapshot> claim(FileParseExecutionScope scope, String code, long generation, Instant now, Instant leaseUntil) {
            var before = values.get(code);
            if (before == null || !before.scope().equals(scope) || before.state() == FileParseUnitSnapshot.State.SUCCEEDED
                    || before.state() == FileParseUnitSnapshot.State.CANCELLED || before.state() == FileParseUnitSnapshot.State.FAILED && !before.retryable()) return Optional.empty();
            var running = new FileParseUnitSnapshot(before.unitId(), scope, before.plan(), FileParseUnitSnapshot.State.RUNNING,
                    generation, before.attempt() + 1, leaseUntil, null, null, List.of(), null, false, before.plan().repairSource().parentAttempt(), null);
            values.put(code, running);
            return Optional.of(running);
        }
        @Override public boolean complete(FileParseUnitSnapshot lease, tools.jackson.databind.JsonNode result, String digest, List<Long> artifacts, Instant now) {
            var completed = new FileParseUnitSnapshot(lease.unitId(), lease.scope(), lease.plan(), FileParseUnitSnapshot.State.SUCCEEDED,
                    lease.generation(), lease.attempt(), null, result, digest, artifacts, null, false, lease.parentAttempt(), null);
            values.put(lease.plan().unitCode(), completed);
            return true;
        }
        @Override public boolean fail(FileParseUnitSnapshot lease, io.saasforge.fileparsing.core.flow.FileParseUnitFailure failure, Instant now) {
            String code = failure.errorCode();
            boolean retryable = failure.retryable();
            values.put(lease.plan().unitCode(), new FileParseUnitSnapshot(lease.unitId(), lease.scope(), lease.plan(), FileParseUnitSnapshot.State.FAILED,
                    lease.generation(), lease.attempt(), null, null, null, List.of(), code, retryable, lease.parentAttempt(), failure.evidence() == null ? null : failure));
            return true;
        }
    }

    private FileParseProfileDefinition.StageDefinition stage(FileParseStageCode code, String processor, String version, Map<String, Object> params) {
        var stage = new FileParseProfileDefinition.StageDefinition(code, processor, version, "local-only-v1", 1, false, params);
        return FileParseProjectionTransformRegistry.STAGES.contains(code) && processor.startsWith("builtin.")
                ? FileParseProjectionTransformRegistry.builtins(mapper).freeze(stage) : stage;
    }
    private FileParseUnitSnapshot root(String code, String value) {
        var plan = new FileParseUnitPlan(code, 21L, List.of(101L), 31L, "business", "ocr", "1", Map.of(), "input-digest", null,
                FileParseUnitKind.ROOT, null);
        return succeeded(plan, value, 800L);
    }
    private FileParseUnitSnapshot succeeded(FileParseUnitPlan plan, String value, Long artifact) {
        var result = mapper.valueToTree(Map.of("extractedCandidate", Map.of("value", value), "qualityScore", 100));
        return new FileParseUnitSnapshot(101L, new FileParseExecutionScope(7L, 11L, 9L), plan,
                FileParseUnitSnapshot.State.SUCCEEDED, 1, 1, null, result, CanonicalJson.sha256Hex(result), List.of(artifact), null, false,
                plan.kind() == FileParseUnitKind.REPAIR ? plan.repairSource().parentAttempt() : null, null);
    }
}
