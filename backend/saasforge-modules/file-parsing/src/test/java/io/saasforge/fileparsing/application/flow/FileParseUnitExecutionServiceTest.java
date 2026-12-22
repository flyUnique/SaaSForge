package io.saasforge.fileparsing.application.flow;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.time.Duration;
import java.time.ZoneId;
import io.saasforge.fileparsing.port.FileParseUnitExecutor;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.application.scheduling.FileParseResourceWait;
import io.saasforge.fileparsing.core.flow.FileParseUnitKind;
import io.saasforge.fileparsing.core.crypto.CanonicalJson;
import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import io.saasforge.fileparsing.core.flow.FileParseUnitPlan;
import io.saasforge.fileparsing.core.flow.FileParseUnitSnapshot;
import io.saasforge.fileparsing.core.stage.FileParseProcessorContext;
import io.saasforge.fileparsing.core.stage.FileParseProcessorResult;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.core.stage.FileParseStorageProof;
import io.saasforge.fileparsing.port.FileParseExecutionUnitRepository;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class FileParseUnitExecutionServiceTest {
    private final JsonMapper mapper = new JsonMapper();
    private final Instant now = Instant.parse("2026-10-23T00:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void pendingFlowIsSuspendedWithoutFailureAndResumesTheSameUnitAttempt(boolean resourceWaitOnResume) {
        var repository = mock(FileParseExecutionUnitRepository.class);
        var ordinary = plan("page-1",101L);
        var plan = new FileParseUnitPlan(ordinary.unitCode(),ordinary.groupId(),ordinary.artifactIds(),ordinary.profileVersionId(),ordinary.businessHandlerCode(),"flow.extract","1",Map.of(),ordinary.inputDigest(),null,FileParseUnitKind.ROOT,null);
        var scope = new FileParseExecutionScope(7L,11L,9L);
        var lease = new FileParseUnitSnapshot(9L,scope,plan,FileParseUnitSnapshot.State.RUNNING,2,1,now.plusSeconds(600),null,null,List.of(),null,false);
        var ref = new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef(
                new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,11L),19L);
        var proof = new io.saasforge.fileparsing.core.flow.FileParseUnitFlowSupervision(ref,2,1,1,4001L,1,now.plusSeconds(600),"a".repeat(64),"b".repeat(64));
        var waiting = new FileParseUnitSnapshot(9L,scope,plan,FileParseUnitSnapshot.State.WAITING_NODES,2,1,null,null,null,List.of(),null,false,null,null,now.plusSeconds(2),proof);
        when(repository.freezeBatch(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(List.of(lease)).thenReturn(List.of(waiting));
        when(repository.claim(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(Optional.of(lease));
        when(repository.suspendForFlow(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.eq(ref))).thenReturn(new FileParseExecutionUnitRepository.UnitSupervision(waiting));
        var resumed = new FileParseUnitSnapshot(9L,scope,plan,FileParseUnitSnapshot.State.RUNNING,2,1,now.plusSeconds(600),null,null,List.of(),null,false,null,null,null,proof);
        when(repository.resumeFlow(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(resumed);
        when(repository.complete(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any())).thenReturn(true);
        var baseContext = context(11L);
        var flowContext = new FileParseProcessorContext(7L,11L,9L,FileParseStageCode.EXTRACT,Map.of("asyncJobId","4001","stageAttempt",3),Map.of(),baseContext.workspace(),null,41L);
        var calls = new AtomicInteger();
        var service = new FileParseUnitExecutionService(repository,(unit,ctx) -> {
            int call = calls.incrementAndGet();
            if (call == 1) return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Pending(ref,now.plusSeconds(2),"NODES");
            if (call == 2 && resourceWaitOnResume) throw new FileParseResourceWait(now.plusSeconds(5));
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("text","accepted")));
        },mapper,clock);
        assertThat(service.execute(flowContext,List.of(plan)))
                .isInstanceOfSatisfying(io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Pending.class,
                        pending -> assertThat(pending.waiting()).containsExactly(waiting));
        if (resourceWaitOnResume) assertThat(service.execute(flowContext,List.of(plan)))
                .isInstanceOfSatisfying(io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Pending.class,
                        pending -> assertThat(pending.nextRunAt()).isEqualTo(now.plusSeconds(5)));
        assertThat(service.execute(flowContext,List.of(plan)))
                .isInstanceOfSatisfying(io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Complete.class,
                        complete -> assertThat(complete.units()).singleElement().satisfies(unit -> assertThat(unit.attempt()).isEqualTo(1)));
        org.mockito.Mockito.verify(repository,org.mockito.Mockito.times(1)).claim(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyLong(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.verify(repository,org.mockito.Mockito.never()).fail(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any());
    }

    @Test void retainsThePreparedStageOnlyForTheSameJobAndClaimedUnit() {
        var base = context(11L);
        var proof = new FileParseStorageProof(7L, 11L, 9L, 2, 4001L, 3, now,
                new FileParseStorageProof.PreparedStage(41L, 2));
        var prepared = new FileParseProcessorContext(base.tenantId(), base.sourceAppId(), base.requestId(),
                base.stageCode(), base.safeInputs(), base.safeParameters(), base.workspace(), null, base.stageReceiptId(), proof);
        var service = new FileParseUnitExecutionService(new MemoryUnits(), (plan, current) -> {
            assertThat(current.storageProof()).isNotNull();
            assertThat(current.storageProof().jobId()).isEqualTo(proof.jobId());
            assertThat(current.storageProof().stage()).isEqualTo(proof.stage());
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(
                    FileParseProcessorResult.success(Map.of("text", "accepted")));
        }, mapper, clock);
        service.execute(prepared, List.of(plan("page-1", 101L)));
    }

    @Test void concurrentWaitsConvergeToLatestSiblingAndNormalizeAfterSlowSibling() {
        var time = new AtomicReference<>(now);
        Clock advancing = new Clock() {
            public ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(ZoneId zone) { return this; }
            public Instant instant() { return time.get(); }
        };
        var service = new FileParseUnitExecutionService(new MemoryUnits(), (plan, ctx) -> {
            throw new FileParseResourceWait(
                    now.plusSeconds(plan.unitCode().equals("short") ? 2 : 60));
        }, mapper, advancing, 2);
        assertThatThrownBy(() -> service.execute(context(11L), List.of(plan("short",101L),plan("long",102L))))
                .isInstanceOfSatisfying(FileParseResourceWait.class,
                        wait -> assertThat(wait.nextRunAt()).isEqualTo(now.plusSeconds(60)));
        var shortPersisted = new CountDownLatch(1);
        var repository = new MemoryUnits() {
            @Override public boolean defer(FileParseUnitSnapshot lease, Instant next, Instant at) {
                boolean saved = super.defer(lease,next,at); shortPersisted.countDown(); return saved;
            }
        };
        var slow = new FileParseUnitExecutionService(repository, (plan, ctx) -> {
            if (plan.unitCode().equals("short")) throw new FileParseResourceWait(now.plusSeconds(2));
            try { assertThat(shortPersisted.await(2,TimeUnit.SECONDS)).isTrue(); }
            catch (InterruptedException failure) { throw new IllegalStateException(failure); }
            time.set(now.plusSeconds(10)); return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("text","slow success")));
        }, mapper, advancing, 2);
        assertThatThrownBy(() -> slow.execute(context(11L),List.of(plan("short",101L),plan("slow",102L))))
                .isInstanceOfSatisfying(FileParseResourceWait.class,
                        wait -> assertThat(wait.nextRunAt()).isEqualTo(now.plusSeconds(11)));
    }

    @Test void alreadyElapsedWaitIsPersistedWithFutureBackoffInsteadOfRejectedAsFailure() {
        var repository = new MemoryUnits();
        var service = new FileParseUnitExecutionService(repository,(plan,ctx) -> {
            throw new FileParseResourceWait(now.minusSeconds(2));
        },mapper,clock);
        assertThatThrownBy(() -> service.execute(context(11L),List.of(plan("past",101L))))
                .isInstanceOfSatisfying(FileParseResourceWait.class,
                        wait -> assertThat(wait.nextRunAt()).isEqualTo(now.plusSeconds(1)));
    }

    @Test void resourceWaitNeverBecomesContentOrUnitFailureAndCompletedSiblingIsReused() {
        var repository = new MemoryUnits();
        var calls = new ArrayList<String>();
        FileParseUnitExecutor executor = (plan, context) -> {
            calls.add(plan.unitCode());
            if (plan.unitCode().equals("page-2") && calls.size() == 2) {
                throw new FileParseResourceWait(now.plusSeconds(2));
            }
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("text", plan.unitCode())));
        };
        var service = new FileParseUnitExecutionService(repository, executor, mapper, clock);
        var plans = List.of(plan("page-1", 101L), plan("page-2", 102L));
        assertThatThrownBy(() -> service.execute(context(11L), plans))
                .isInstanceOf(FileParseResourceWait.class);
        assertThat(repository.values.values()).noneMatch(unit -> unit.state() == FileParseUnitSnapshot.State.FAILED);
        assertThat(repository.values.values()).anyMatch(unit -> unit.state().name().equals("WAITING_RESOURCE"));
        assertThatThrownBy(() -> service.execute(context(11L), plans))
                .isInstanceOf(FileParseResourceWait.class);
        new FileParseUnitExecutionService(repository, executor, mapper, Clock.offset(clock, Duration.ofSeconds(2)))
                .execute(context(11L), plans);
        assertThat(calls).containsExactly("page-1", "page-2", "page-2");
    }

    @Test void concurrentTrueFailureTakesPrecedenceOverResourceWaitAfterBatchConverges() {
        var repository = new MemoryUnits();
        var service = new FileParseUnitExecutionService(repository, (plan, context) -> {
            if (plan.unitCode().equals("page-1")) {
                throw new FileParseResourceWait(now.plusSeconds(2));
            }
            throw new FileParseStageExecutionException("OCR_REAL_FAILURE", false);
        }, mapper, clock, 2);
        assertThatThrownBy(() -> service.execute(context(11L), List.of(plan("page-1",101L),plan("page-2",102L))))
                .isInstanceOf(FileParseStageExecutionException.class).hasMessage("OCR_REAL_FAILURE");
        assertThat(repository.values.values()).noneMatch(unit -> unit.state() == FileParseUnitSnapshot.State.RUNNING);
    }

    @Test void batchFreezeIsAMandatoryRepositoryContract() {
        assertThat(java.util.Arrays.stream(FileParseExecutionUnitRepository.class.getDeclaredMethods())
                .filter(method -> method.getName().equals("freezeBatch")).toList())
                .singleElement().satisfies(method -> {
                    assertThat(method.isDefault()).isFalse();
                    assertThat(java.lang.reflect.Modifier.isAbstract(method.getModifiers())).isTrue();
                });
    }

    @Test void failedSecondPageReusesCompletedFirstPageAndRetainsOrderedResults() {
        var repository = new MemoryUnits();
        var calls = new ArrayList<String>();
        var service = new FileParseUnitExecutionService(repository, (plan, context) -> {
            calls.add(plan.unitCode());
            if (plan.unitCode().equals("page-2") && calls.size() == 2) {
                throw new FileParseStageExecutionException("OCR_TIMEOUT", true);
            }
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("text", plan.unitCode())));
        }, mapper, clock);
        var plans = List.of(plan("page-1", 101L), plan("page-2", 102L));
        assertThatThrownBy(() -> service.execute(context(11L), plans)).isInstanceOf(FileParseStageExecutionException.class);
        var results = io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(service.execute(context(11L), plans));
        assertThat(calls).containsExactly("page-1", "page-2", "page-2");
        assertThat(results).extracting(unit -> unit.result().path("text").asText()).containsExactly("page-1", "page-2");
        assertThat(results).allSatisfy(unit -> assertThat(unit.resultDigest()).isEqualTo(CanonicalJson.sha256Hex(unit.result())));
    }

    @Test void differentAppsNeverShareUnitResultsAndChangedConfigurationIsRejected() {
        var repository = new MemoryUnits();
        var calls = new ArrayList<Long>();
        var service = new FileParseUnitExecutionService(repository, (plan, context) -> {
            calls.add(context.sourceAppId());
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("app", context.sourceAppId().toString())));
        }, mapper, clock);
        service.execute(context(11L), List.of(plan("page-1", 101L)));
        assertThat(io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(service.execute(context(12L), List.of(plan("page-1", 101L))))).singleElement()
                .satisfies(unit -> assertThat(unit.result().path("app").asText()).isEqualTo("12"));
        assertThat(calls).containsExactly(11L, 12L);
        assertThatThrownBy(() -> service.execute(context(11L), List.of(plan("page-1", 999L))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("plan changed");
    }

    @Test void staleCompletionCannotBecomeAReusableSuccess() {
        var repository = new MemoryUnits();
        repository.rejectCompletion = true;
        var service = new FileParseUnitExecutionService(repository,
                (plan, context) -> new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("text", "late"))), mapper, clock);
        assertThatThrownBy(() -> service.execute(context(11L), List.of(plan("page-1", 101L))))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("stale");
        assertThat(repository.values.values()).noneSatisfy(unit -> assertThat(unit.state()).isEqualTo(FileParseUnitSnapshot.State.SUCCEEDED));
    }

    @Test void runsUnitsWithBoundedConcurrencyAndReturnsPlanOrder() {
        var repository = new MemoryUnits();
        var active = new AtomicInteger();
        var maximum = new AtomicInteger();
        var started = new CountDownLatch(2);
        var service = new FileParseUnitExecutionService(repository, (plan, context) -> {
            int running = active.incrementAndGet(); maximum.accumulateAndGet(running, Math::max);
            started.countDown();
            try { started.await(500, TimeUnit.MILLISECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IllegalStateException(interrupted); }
            finally { active.decrementAndGet(); }
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("text", plan.unitCode())));
        }, mapper, clock, 2);
        var results = io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(service.execute(context(11L), List.of(plan("p1", 101L), plan("p2", 102L), plan("p3", 103L))));
        assertThat(maximum.get()).isEqualTo(2);
        assertThat(results).extracting(unit -> unit.plan().unitCode()).containsExactly("p1", "p2", "p3");
    }

    @Test void legacySuccessfulAiUnitReusesItsDurableResultWithoutRequestingNewMediaAdmission() {
        var repository=new MemoryUnits();
        var aiPlan=new FileParseUnitPlan("legacy-ai",21L,List.of(101L),31L,"business","document.ai.multimodal","1",Map.of(),"legacy-plan",null,FileParseUnitKind.ROOT,null);
        new FileParseUnitExecutionService(repository,(plan,ctx) -> new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of("text","old-success"))),mapper,clock)
                .execute(context(11L),List.of(aiPlan));
        var guarded=new FileParseUnitExecutionService(repository,(plan,ctx) -> {
            throw new FileParseStageExecutionException("MEDIA_IDENTITY_RECONCILIATION_REQUIRED",false);
        },mapper,clock);
        assertThat(io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(guarded.execute(context(11L),List.of(aiPlan))).getFirst().result().path("text").asText()).isEqualTo("old-success");
    }

    @Test void successfulUnitRetainsValidationIssuesAcrossReuse() {
        var issue = new io.saasforge.fileparsing.core.workspace.FileParseIssue(99L, 7L, 11L, 9L, 41L,
                21L, null, 101L, "OCR_WARNING", io.saasforge.fileparsing.core.workspace.FileParseIssueSeverity.WARNING,
                false, false, "check source", null, "SYSTEM", null, "file-parse-request:9", now);
        var service = new FileParseUnitExecutionService(new MemoryUnits(), (plan, context) -> new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(new FileParseProcessorResult(
                io.saasforge.fileparsing.core.stage.FileParseStageOutcome.SUCCEEDED, Map.of("text", "recognized"), List.of(issue))), mapper, clock);
        service.execute(context(11L), List.of(plan("p1", 101L)));
        var reused = io.saasforge.fileparsing.application.flow.FileParseUnitBatches.requireComplete(service.execute(context(11L), List.of(plan("p1", 101L)))).getFirst();
        assertThat(reused.result().at("/_fileParseUnitIssues/0/issueId").asText()).isEqualTo("99");
    }

    @Test void aLargeNativeFrontierSharesOneParentTickAndNeverClaimsUnstartedRoots() {
        var time=new AtomicReference<>(now);
        Clock advancing=new Clock() {
            public ZoneId getZone() {return ZoneOffset.UTC;}
            public Clock withZone(ZoneId zone) {return this;}
            public Instant instant() {return time.get();}
        };
        var repository=new MemoryUnits();var calls=new AtomicInteger();var stops=new ArrayList<Instant>();
        var plans=java.util.stream.IntStream.range(0,128).mapToObj(index->new FileParseUnitPlan("root-"+index,21L,List.of(101L+(long)index),31L,"business","flow.extract","1",Map.of("flow",Map.of()),"a".repeat(64),null,FileParseUnitKind.ROOT,null)).toList();
        var service=new FileParseUnitExecutionService(repository,(plan,ctx)->{
            int call=calls.incrementAndGet();stops.add(Instant.parse((String)ctx.safeInputs().get("_fileParseFlowTickDeadline")));
            var owner=new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.UnitOwner(new io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowScope(7L,11L),9L,
                    Long.valueOf((String)ctx.safeInputs().get("_fileParseUnitId")),Long.valueOf((String)ctx.safeInputs().get("_fileParseUnitId")),io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowOwner.Purpose.INITIAL_EXTRACT,null,null,FileParseStageCode.EXTRACT);
            var proof=new io.saasforge.fileparsing.core.toolflow.proof.FileParseFlowProof(1,owner,800L+call,"a".repeat(64),"b".repeat(64),"c".repeat(64),List.of(),List.of(),List.of());
            time.updateAndGet(value->value.plusSeconds(1));
            return new io.saasforge.fileparsing.core.flow.FileParseUnitExecutionResult.Complete(FileParseProcessorResult.success(Map.of(io.saasforge.fileparsing.application.pipeline.FileParseStageProofPayloads.FLOW_PROOF,proof)));
        },mapper,advancing,8);
        var first=service.execute(context(11L),plans);
        assertThat(first).isInstanceOfSatisfying(io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Frontier.class,frontier->{
            assertThat(frontier.completed()).hasSize(2);assertThat(frontier.unstarted()).hasSize(126);
            assertThat(frontier.unstarted()).allSatisfy(unit->{assertThat(unit.state()).isEqualTo(FileParseUnitSnapshot.State.PENDING);assertThat(unit.attempt()).isZero();});
            assertThat(frontier.flows()).extracting(io.saasforge.fileparsing.core.toolflow.runtime.FileParseFlowRunRef::runId).containsExactly(801L,802L);
        });
        assertThat(calls).hasValue(2);assertThat(stops).containsOnly(now.plusSeconds(2));
        assertThatThrownBy(()->FileParseUnitBatches.requireComplete(first)).isInstanceOfSatisfying(io.saasforge.fileparsing.application.toolflow.runtime.FileParseFlowPending.class,
                pending->{assertThat(pending.reason()).isEqualTo("UNIT_FLOW_FRONTIER");assertThat(pending.flows()).hasSize(2);});
        io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult result=first;
        for(int tick=1;tick<64;tick++)result=service.execute(context(11L),plans);
        assertThat(result).isInstanceOfSatisfying(io.saasforge.fileparsing.core.flow.FileParseUnitBatchResult.Complete.class,complete->{
            assertThat(complete.units()).hasSize(128);assertThat(complete.units()).allSatisfy(unit->assertThat(unit.attempt()).isEqualTo(1));
        });
        assertThat(calls).hasValue(128);
    }

    private FileParseUnitPlan plan(String code, Long artifact) {
        return new FileParseUnitPlan(code, 21L, List.of(artifact), 31L, "business", "ocr", "1",
                Map.of("ocrProviderCode", "volcengine"), "sha256-" + artifact, null, FileParseUnitKind.ROOT, null);
    }
    private FileParseProcessorContext context(Long app) {
        var request = mock(FileParseRequestSnapshot.class);
        when(request.versionNo()).thenReturn(2L);
        var workspace = mock(FileParseStageWorkspaceView.class);
        when(workspace.request()).thenReturn(request);
        return new FileParseProcessorContext(7L, app, 9L, FileParseStageCode.EXTRACT, Map.of(), Map.of(), workspace, null, 41L);
    }

    private static class MemoryUnits implements FileParseExecutionUnitRepository {
        final Map<String, FileParseUnitSnapshot> values = new ConcurrentHashMap<>();
        boolean rejectCompletion;
        private String key(FileParseExecutionScope scope, String code) { return scope + ":" + code; }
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
            var existing = values.get(key(scope, plan.unitCode()));
            if (existing != null && !existing.plan().equals(plan)) throw new IllegalStateException("plan changed");
            if (existing != null) return existing;
            var unit = new FileParseUnitSnapshot((long) values.size() + 1, scope, plan, FileParseUnitSnapshot.State.PENDING,
                    generation, 0, null, null, null, List.of(), null, true);
            values.put(key(scope, plan.unitCode()), unit); return unit;
        }
        @Override public java.util.Optional<FileParseUnitSnapshot> findById(FileParseExecutionScope scope,Long unitId) {
            return values.values().stream().filter(unit->unit.scope().equals(scope) && unit.unitId().equals(unitId)).findFirst();
        }
        @Override public List<FileParseUnitSnapshot> findByRequest(FileParseExecutionScope scope) {
            return values.values().stream().filter(unit -> unit.scope().equals(scope)).toList();
        }
        @Override public Optional<FileParseUnitSnapshot> claim(FileParseExecutionScope scope, String code, long generation, Instant now, Instant until) {
            var old = values.get(key(scope, code));
            if (old == null || old.state() == FileParseUnitSnapshot.State.SUCCEEDED) return Optional.empty();
            if (old.state() == FileParseUnitSnapshot.State.WAITING_RESOURCE && old.nextRunAt().isAfter(now))
                throw new FileParseResourceWait(old.nextRunAt());
            var claimed = new FileParseUnitSnapshot(old.unitId(), scope, old.plan(), FileParseUnitSnapshot.State.RUNNING,
                    generation, old.attempt() + 1, until, null, null, List.of(), null, true);
            values.put(key(scope, code), claimed); return Optional.of(claimed);
        }
        @Override public boolean complete(FileParseUnitSnapshot lease, JsonNode result, String digest, List<Long> artifacts, Instant now) {
            if (rejectCompletion) return false;
            values.put(key(lease.scope(), lease.plan().unitCode()), new FileParseUnitSnapshot(lease.unitId(), lease.scope(), lease.plan(),
                    FileParseUnitSnapshot.State.SUCCEEDED, lease.generation(), lease.attempt(), null, result, digest, artifacts, null, false));
            return true;
        }
        @Override public boolean defer(FileParseUnitSnapshot lease, Instant nextRunAt, Instant now) {
            if (!nextRunAt.isAfter(now)) throw new IllegalArgumentException("resource wait requires a future retry");
            values.put(key(lease.scope(), lease.plan().unitCode()), new FileParseUnitSnapshot(lease.unitId(), lease.scope(), lease.plan(),
                    FileParseUnitSnapshot.State.WAITING_RESOURCE, lease.generation(), lease.attempt(), null, null, null, List.of(), null, false,
                    lease.parentAttempt(), null, nextRunAt));
            return true;
        }
        @Override public boolean fail(FileParseUnitSnapshot lease, io.saasforge.fileparsing.core.flow.FileParseUnitFailure failure, Instant now) {
            String error = failure.errorCode();
            boolean retryable = failure.retryable();
            values.put(key(lease.scope(), lease.plan().unitCode()), new FileParseUnitSnapshot(lease.unitId(), lease.scope(), lease.plan(),
                    FileParseUnitSnapshot.State.FAILED, lease.generation(), lease.attempt(), null, null, null, List.of(), error, retryable));
            return true;
        }
    }
}
